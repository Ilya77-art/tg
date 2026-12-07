package app.porcia.data.vision

import android.graphics.Bitmap
import app.porcia.domain.food.NanoAnswer
import app.porcia.domain.food.NanoFood
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
 * Gemini Nano через ML Kit GenAI Prompt API. Модель встроена в Android (сервис AICore) и работает
 * на телефоне без интернета; фото никуда не отправляется. Есть не на всех телефонах: на остальных
 * [status] отвечает [NanoStatus.Unavailable] с понятной причиной.
 */
class GeminiNano : FoodAssistant {
    private val lock = Mutex()
    private var model: GenerativeModel? = null

    private fun client(): GenerativeModel = model ?: Generation.getClient().also { model = it }

    override suspend fun status(): NanoStatus = withContext(Dispatchers.IO) {
        try {
            when (withTimeout(STATUS_TIMEOUT) { lock.withLock { client().checkStatus() } }) {
                FeatureStatus.AVAILABLE -> NanoStatus.Available
                FeatureStatus.DOWNLOADABLE -> NanoStatus.Downloadable
                FeatureStatus.DOWNLOADING -> NanoStatus.Downloading
                else -> NanoStatus.Unavailable(UNSUPPORTED)
            }
        } catch (e: TimeoutCancellationException) {
            NanoStatus.Unavailable("Сервис AICore не ответил. $UNSUPPORTED_SHORT")
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenAiException) {
            NanoStatus.Unavailable(describe(e))
        } catch (e: Throwable) {
            NanoStatus.Unavailable(UNSUPPORTED)
        }
    }

    override fun download(): Flow<NanoDownload> = flow {
        var total: Long? = null
        client().download().collect { s ->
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
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(NanoDownload.Failed(if (e is GenAiException) describe(e) else "Не удалось скачать модель. Проверьте интернет и место на телефоне."))
    }.flowOn(Dispatchers.IO)

    override suspend fun lookAt(bitmap: Bitmap): NanoAnswer = withContext(Dispatchers.IO) {
        val image = scaled(bitmap)
        try {
            val text = lock.withLock {
                val request = generateContentRequest(ImagePart(image), TextPart(NanoFood.PROMPT)) {
                    temperature = 0.1f
                    topK = 16
                    maxOutputTokens = 200
                    candidateCount = 1
                }
                client().generateContent(request).candidates.firstOrNull()?.text.orEmpty()
            }
            NanoFood.parse(text)
        } catch (e: CancellationException) {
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

    /** Отпустить модель: AICore держит её, пока клиент открыт. */
    fun close() {
        model?.close()
        model = null
    }

    companion object {
        private const val STATUS_TIMEOUT = 8_000L

        /** Длинная сторона кадра для Nano: больше — дольше, а деталей блюда хватает и так. */
        private const val MAX_SIDE = 1024

        const val UNSUPPORTED_SHORT = "Gemini Nano на этом телефоне недоступна."
        const val UNSUPPORTED = "$UNSUPPORTED_SHORT Она есть на телефонах с сервисом AICore: Pixel 9 и новее, " +
            "Galaxy S25 и другие флагманы последних лет."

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
