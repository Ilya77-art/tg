package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import app.porcia.domain.food.NanoAnswer
import app.porcia.domain.food.NanoFood
import com.google.common.util.concurrent.ListenableFuture
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.imagedescription.ImageDescriber
import com.google.mlkit.genai.imagedescription.ImageDescriberOptions
import com.google.mlkit.genai.imagedescription.ImageDescription
import com.google.mlkit.genai.imagedescription.ImageDescriptionRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

/** Готова ли встроенная модель. */
sealed interface NanoStatus {
    data object Available : NanoStatus

    /** Модель поддерживается, но ещё не скачана (AICore скачает её один раз, нужен интернет). */
    data object Downloadable : NanoStatus

    data object Downloading : NanoStatus

    data class Unavailable(val reason: String) : NanoStatus
}

/** Ход скачивания модели. [total] — размер, если система его сообщила. */
sealed interface NanoDownload {
    data class Progress(val bytes: Long, val total: Long?) : NanoDownload
    data object Done : NanoDownload
    data class Failed(val message: String) : NanoDownload
}

/** Второе мнение о фото еды. Отдельный интерфейс — чтобы в тестах подставить заготовленные ответы. */
interface FoodAssistant {
    suspend fun status(): NanoStatus
    fun download(): Flow<NanoDownload>
    suspend fun lookAt(bitmap: Bitmap): NanoAnswer
}

class NanoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Gemini Nano через ML Kit GenAI. Модель встроена в Android (сервис AICore) и работает на телефоне
 * без интернета; фото никуда не отправляется.
 *
 * На разных телефонах AICore отдаёт разные версии модели, поэтому пробуем по очереди:
 * 1. Prompt API с фото — модель сама называет блюда и граммы. Перебираем настройки (по умолчанию,
 *    полная и быстрая модель, стабильная и предварительная версия): какая-то из них может быть
 *    доступна, когда остальные нет.
 * 2. Image Description API — если Prompt API на телефоне нет или модель не принимает картинки
 *    (так бывает на телефонах с более ранней Gemini Nano, например Pixel 8): модель описывает фото
 *    по-английски, а блюда из описания находит [app.porcia.domain.food.NanoMatcher.fromCaption].
 */
class GeminiNano(private val context: Context) : FoodAssistant {
    private enum class Mode { PROMPT, CAPTION }

    private val lock = Mutex()
    private var model: GenerativeModel? = null
    private var describer: ImageDescriber? = null
    private var mode: Mode? = null

    /** Настройки Prompt API в порядке предпочтения. */
    private val configs: List<() -> GenerativeModel> = listOf(
        { Generation.getClient() },
        { client(ModelReleaseStage.STABLE, ModelPreference.FULL) },
        { client(ModelReleaseStage.STABLE, ModelPreference.FAST) },
        { client(ModelReleaseStage.PREVIEW, ModelPreference.FULL) },
        { client(ModelReleaseStage.PREVIEW, ModelPreference.FAST) },
    )

    private fun client(stage: Int, preference: Int) = Generation.getClient(
        generationConfig {
            modelConfig = modelConfig {
                releaseStage = stage
                this.preference = preference
            }
        },
    )

    override suspend fun status(): NanoStatus = withContext(Dispatchers.IO) {
        lock.withLock { pick() }
    }

    /** Найти работающий вариант; вызывать под [lock]. */
    private suspend fun pick(): NanoStatus {
        var reason: String? = null
        // Уже выбранный вариант: просто спросить, не изменилось ли состояние.
        model?.let { m -> safeStatus { m.checkStatus() }.let { if (it != null && it != FeatureStatus.UNAVAILABLE) return status(it) } }
        describer?.let { d -> safeStatus { d.checkFeatureStatus().await() }.let { if (it != null && it != FeatureStatus.UNAVAILABLE) return status(it) } }
        closeClients()
        var best: Pair<GenerativeModel, Int>? = null
        for (make in configs) {
            val m = runCatching(make).getOrNull() ?: continue
            val s = try {
                withTimeoutOrNull(STATUS_TIMEOUT) { m.checkStatus() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GenAiException) {
                reason = describe(e)
                null
            } catch (e: Throwable) {
                null
            }
            if (s == null || s == FeatureStatus.UNAVAILABLE) {
                runCatching { m.close() }
                continue
            }
            // Готовая модель лучше той, что ещё надо скачать.
            if (best == null || (s == FeatureStatus.AVAILABLE && best.second != FeatureStatus.AVAILABLE)) {
                best?.first?.let { runCatching { it.close() } }
                best = m to s
            } else {
                runCatching { m.close() }
            }
            if (s == FeatureStatus.AVAILABLE) break
        }
        best?.let { (m, s) ->
            model = m
            mode = Mode.PROMPT
            return status(s)
        }
        return captionStatus() ?: NanoStatus.Unavailable(reason ?: UNSUPPORTED)
    }

    /** Описание фото как запасной путь. null — тоже недоступно. Вызывать под [lock]. */
    private suspend fun captionStatus(): NanoStatus? {
        val d = runCatching { ImageDescription.getClient(ImageDescriberOptions.builder(context).build()) }.getOrNull() ?: return null
        val s = safeStatus { d.checkFeatureStatus().await() }
        if (s == null || s == FeatureStatus.UNAVAILABLE) {
            runCatching { d.close() }
            return null
        }
        describer = d
        mode = Mode.CAPTION
        return status(s)
    }

    private suspend fun safeStatus(block: suspend () -> Int): Int? = try {
        withTimeoutOrNull(STATUS_TIMEOUT) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    private fun status(s: Int): NanoStatus = when (s) {
        FeatureStatus.AVAILABLE -> NanoStatus.Available
        FeatureStatus.DOWNLOADABLE -> NanoStatus.Downloadable
        FeatureStatus.DOWNLOADING -> NanoStatus.Downloading
        else -> NanoStatus.Unavailable(UNSUPPORTED)
    }

    override fun download(): Flow<NanoDownload> = flow {
        if (mode == null) status()
        when (mode) {
            Mode.PROMPT -> promptDownload().collect { emit(it) }
            Mode.CAPTION -> captionDownload().collect { emit(it) }
            null -> emit(NanoDownload.Failed(UNSUPPORTED))
        }
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(NanoDownload.Failed(if (e is GenAiException) describe(e) else "Не удалось скачать модель. Проверьте интернет и место на телефоне."))
    }.flowOn(Dispatchers.IO)

    private fun promptDownload(): Flow<NanoDownload> = flow {
        val m = model ?: return@flow emit(NanoDownload.Failed(UNSUPPORTED))
        var total: Long? = null
        m.download().collect { s ->
            when (s) {
                is DownloadStatus.DownloadStarted -> {
                    total = s.bytesToDownload.takeIf { it > 0 }
                    emit(NanoDownload.Progress(0, total))
                }
                is DownloadStatus.DownloadProgress -> emit(NanoDownload.Progress(s.totalBytesDownloaded, total))
                is DownloadStatus.DownloadFailed -> emit(NanoDownload.Failed(describe(s.e)))
                DownloadStatus.DownloadCompleted -> emit(NanoDownload.Done)
                else -> Unit
            }
        }
    }

    private fun captionDownload(): Flow<NanoDownload> = callbackFlow {
        val d = describer ?: run {
            trySend(NanoDownload.Failed(UNSUPPORTED))
            close()
            return@callbackFlow
        }
        var total: Long? = null
        val future = d.downloadFeature(object : DownloadCallback {
            override fun onDownloadStarted(bytesToDownload: Long) {
                total = bytesToDownload.takeIf { it > 0 }
                trySend(NanoDownload.Progress(0, total))
            }
            override fun onDownloadProgress(totalBytesDownloaded: Long) {
                trySend(NanoDownload.Progress(totalBytesDownloaded, total))
            }
            override fun onDownloadFailed(e: GenAiException) {
                trySend(NanoDownload.Failed(describe(e)))
                close()
            }
            override fun onDownloadCompleted() {
                trySend(NanoDownload.Done)
                close()
            }
        })
        awaitClose { if (!future.isDone) future.cancel(true) }
    }

    override suspend fun lookAt(bitmap: Bitmap): NanoAnswer = withContext(Dispatchers.IO) {
        val image = scaled(bitmap)
        try {
            lock.withLock {
                if (mode == null) pick()
                when (mode) {
                    Mode.PROMPT -> try {
                        prompt(image)
                    } catch (e: GenAiException) {
                        // Модель без зрения или без поддержки картинок — переходим на описание фото.
                        if (e.errorCode !in IMAGE_ERRORS) throw e
                        val s = captionStatus() ?: throw e
                        runCatching { model?.close() }
                        model = null
                        if (s == NanoStatus.Available) caption(image) else throw NanoException(NEEDS_CAPTION)
                    }
                    Mode.CAPTION -> caption(image)
                    null -> throw NanoException(UNSUPPORTED)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NanoException) {
            throw e
        } catch (e: GenAiException) {
            throw NanoException(describe(e), e)
        } catch (e: OutOfMemoryError) {
            throw NanoException("Не хватило памяти телефона. Закройте другие приложения и попробуйте ещё раз.", e)
        } catch (e: Throwable) {
            throw NanoException("Gemini Nano не ответила. Попробуйте ещё раз.", e)
        } finally {
            if (image !== bitmap) image.recycle()
        }
    }

    private suspend fun prompt(image: Bitmap): NanoAnswer {
        val m = model ?: throw NanoException(UNSUPPORTED)
        val request = generateContentRequest(ImagePart(image), TextPart(NanoFood.PROMPT)) {
            temperature = 0.1f
            topK = 16
            maxOutputTokens = 200
            candidateCount = 1
        }
        return NanoFood.parse(m.generateContent(request).candidates.firstOrNull()?.text.orEmpty())
    }

    private suspend fun caption(image: Bitmap): NanoAnswer {
        val d = describer ?: throw NanoException(UNSUPPORTED)
        val text = d.runInference(ImageDescriptionRequest.builder(image).build()).await().description.orEmpty().trim()
        if (text.isEmpty()) throw NanoException("Gemini Nano не ответила. Попробуйте ещё раз.")
        return NanoAnswer(emptyList(), caption = text)
    }

    private fun closeClients() {
        runCatching { model?.close() }
        runCatching { describer?.close() }
        model = null
        describer = null
        mode = null
    }

    /** Отпустить модель: AICore держит её, пока клиент открыт. */
    fun close() = closeClients()

    companion object {
        private const val STATUS_TIMEOUT = 8_000L

        /** Длинная сторона кадра для Nano: больше — дольше, а деталей блюда хватает и так. */
        private const val MAX_SIDE = 1024

        private val IMAGE_ERRORS = setOf(
            GenAiException.ErrorCode.INVALID_INPUT_IMAGE,
            GenAiException.ErrorCode.NOT_SUPPORTED,
            GenAiException.ErrorCode.REQUEST_PROCESSING_ERROR,
        )

        const val NEEDS_CAPTION = "Эта версия Gemini Nano смотрит на фото через отдельный модуль — его нужно скачать один раз. " +
            "Нажмите «Попробовать ещё раз»."

        const val UNSUPPORTED_SHORT = "Gemini Nano для приложений на этом телефоне сейчас недоступна."
        const val UNSUPPORTED = "$UNSUPPORTED_SHORT Её открывает сервис Google AICore — на Pixel 8 и новее, " +
            "Galaxy S24 и S25 и других флагманах; список телефонов и версии модели определяет Google."

        internal fun scaled(src: Bitmap): Bitmap {
            val side = max(src.width, src.height)
            if (side <= MAX_SIDE) return src
            val k = MAX_SIDE.toFloat() / side
            return Bitmap.createScaledBitmap(src, (src.width * k).roundToInt(), (src.height * k).roundToInt(), true)
        }

        /** Коды ошибок AICore — человеческим языком. */
        fun describe(e: GenAiException): String = when (e.errorCode) {
            GenAiException.ErrorCode.NOT_AVAILABLE,
            GenAiException.ErrorCode.NOT_SUPPORTED,
            GenAiException.ErrorCode.FEATURE_NOT_FOUND,
            GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
            -> UNSUPPORTED
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE ->
                "Обновите систему и приложение AICore в Google Play — после этого Gemini Nano заработает."
            GenAiException.ErrorCode.BUSY -> "Gemini Nano сейчас занята другим приложением. Попробуйте через минуту."
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
                "Система ограничила Gemini Nano, чтобы сберечь батарею. Попробуйте позже."
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "Gemini Nano работает, только пока приложение открыто на экране."
            GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE ->
                "Не хватает места для модели Gemini Nano: освободите несколько гигабайт и попробуйте снова."
            GenAiException.ErrorCode.INVALID_INPUT_IMAGE -> "Gemini Nano не смогла прочитать это фото. Попробуйте другой снимок."
            GenAiException.ErrorCode.REQUEST_TOO_LARGE -> "Фото слишком большое для Gemini Nano."
            GenAiException.ErrorCode.CANCELLED -> "Запрос к Gemini Nano прервался. Попробуйте ещё раз."
            else -> "Gemini Nano не ответила. Попробуйте ещё раз."
        }
    }
}

/** Дождаться ListenableFuture без блокировки потока. */
private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { c ->
    addListener(
        {
            try {
                c.resume(get())
            } catch (e: ExecutionException) {
                c.resumeWithException(e.cause ?: e)
            } catch (e: Throwable) {
                c.resumeWithException(e)
            }
        },
        Runnable::run,
    )
    c.invokeOnCancellation { cancel(true) }
}
