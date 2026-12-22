package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import app.porcia.domain.food.FoodCandidate
import app.porcia.domain.food.FoodCatalog
import app.porcia.domain.food.FoodRanking
import app.porcia.domain.food.FoodTextIndex
import app.porcia.domain.food.PhotoMemory
import app.porcia.domain.food.RememberedPhoto
import app.porcia.domain.food.RegionEvidence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

open class VisionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Модель распознавания ещё не скачана (см. [FoodModelStore]). */
class ModelMissingException : VisionException("Модель распознавания еды ещё не скачана.")

/**
 * Итог распознавания.
 *
 * [candidates] — что на фото, лучшее первым. [extras] — что ещё видно в частях кадра (второе блюдо,
 * хлеб, салат сбоку); считается вторым проходом, см. [FoodRecognizer.lookCloser].
 * [choiceKey] и [embedding] нужны, чтобы запомнить выбор человека; [notFood] — еды на снимке не видно.
 */
class FoodRecognition(
    val candidates: List<FoodCandidate>,
    val extras: List<FoodCandidate> = emptyList(),
    val choiceKey: String? = null,
    val embedding: FloatArray? = null,
    val notFood: Boolean = false,
    /** Считала видеокарта (true), процессор (false) или неизвестно (null, например в тестах). */
    val gpu: Boolean? = null,
    val checkedParts: Boolean = false,
) {
    val confident: Boolean get() = !notFood && candidates.firstOrNull()?.food?.isGeneric == false &&
        FoodRanking.isConfident(candidates)

    fun withExtras(extras: List<FoodCandidate>) = FoodRecognition(candidates, extras, choiceKey, embedding, notFood, gpu)
}

/**
 * Распознавание еды на телефоне моделью «картинка — текст» SigLIP 2 (Google, Apache 2.0).
 *
 * - Снимок переводится в вектор и сравнивается с описаниями ≈390 блюд справочника ([FoodTextIndex]).
 *   Модель не учили на наших блюдах: она сравнивает фото с текстом, поэтому новое блюдо — это новая
 *   строка описания, а не переобучение. (Зеркальная копия кадра на проверке точности не прибавила,
 *   а время удваивала — её не считаем.)
 * - Личное: похожие прошлые фото ([memory]) и прошлые исправления ([choices]).
 * - Второй проход ([lookCloser]) — пять частей кадра: ищем второе блюдо на тарелке.
 *
 * Модель весит 306 МБ: она не входит в APK, а скачивается один раз ([FoodModelStore]). Грузится
 * несколько секунд, поэтому её поднимают заранее ([warmUp]), а через несколько минут без фото
 * отпускают, чтобы не держать память. Пока модели нет — [ModelMissingException].
 */
class FoodRecognizer(
    private val context: Context,
    private val model: FoodModelStore,
    private val catalog: suspend () -> FoodCatalog,
    private val choices: suspend (List<String>) -> Map<String, Map<String, Int>> = { emptyMap() },
    private val memory: suspend () -> List<RememberedPhoto> = { emptyList() },
) {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var encoder: FoodEncoder? = null
    private var index: FoodTextIndex? = null
    private var release: Job? = null

    /** Поднять модель заранее, пока человек снимает: первая загрузка занимает секунды. */
    fun warmUp() {
        if (!model.ready) return
        scope.launch { runCatching { lock.withLock { vision { ready() } } } }
    }

    suspend fun recognize(bitmap: Bitmap): FoodRecognition = withContext(Dispatchers.Default) {
        val (embedding, gpu) = lock.withLock {
            vision {
                val enc = ready().first
                enc.encode(bitmap) to enc.gpu
            }
        }
        val probabilities = index!!.probabilities(embedding)
        val food = catalog()
        val plain = FoodRanking.rank(probabilities, food)
        val key = plain.firstOrNull()?.let { FoodRanking.choiceKey(it.food.id) }
        val past = runCatching { memory() }.getOrDefault(emptyList())
        val picked = if (key != null) runCatching { choices(listOf(key)) }.getOrDefault(emptyMap()) else emptyMap()
        val similar = PhotoMemory.boosts(embedding, past)
        val ranked = FoodRanking.rank(probabilities, food, choices = picked, memory = similar)
        FoodRecognition(
            candidates = ranked,
            choiceKey = key,
            embedding = embedding,
            notFood = FoodRanking.looksLikeNotFood(probabilities) && similar.values.none { it >= .6f },
            gpu = gpu,
        )
    }

    /**
     * Второй проход: центр и четыре перекрывающиеся четверти кадра. Блюдо, уверенно узнанное в части
     * снимка и не попавшее в основной ответ, — «ещё на тарелке». Общие категории сюда не берём.
     */
    suspend fun lookCloser(bitmap: Bitmap, main: FoodRecognition): List<FoodCandidate> =
        review(bitmap, main).extras

    suspend fun review(bitmap: Bitmap, main: FoodRecognition): FoodRecognition = withContext(Dispatchers.Default) {
        if (main.notFood) return@withContext main
        val (idx, vectors) = lock.withLock {
            vision {
                val (enc, text) = ready()
                text to PARTS.map { enc.encode(bitmap, region = it) }
            }
        }
        val food = catalog()
        // Для отдельной области подходит память одиночных блюд и ручных обводок.
        // Подпись общего фото с гарниром нельзя присваивать каждому фрагменту.
        val single = runCatching { memory() }.getOrDefault(emptyList()).filter { it.foodIds.size == 1 }
        val parts = vectors.map { v ->
            val probabilities = idx.probabilities(v)
            val personal = PhotoMemory.boosts(v, single).filterValues { it >= .6f }
            if (FoodRanking.looksLikeNotFood(probabilities) && personal.isEmpty()) emptyList()
            else FoodRanking.rank(probabilities, food, memory = personal)
        }
        val evidence = RegionEvidence.collect(parts)
        val ordered = evidence.order(main.candidates)
        FoodRecognition(ordered, evidence.extraFor(ordered), main.choiceKey, main.embedding,
            main.notFood, main.gpu, checkedParts = ordered != main.candidates)
    }

    private inline fun <T> vision(block: () -> T): T = try {
        block()
    } catch (e: VisionException) {
        throw e
    } catch (e: OutOfMemoryError) {
        close()
        throw VisionException("Не хватило памяти телефона для распознавания. Закройте другие приложения и попробуйте ещё раз.", e)
    } catch (e: Throwable) {
        throw VisionException("Не удалось запустить распознавание на этом телефоне.", e)
    } finally {
        scheduleRelease()
    }

    /** Модель и описания блюд; вызывать под [lock]. */
    private fun ready(): Pair<FoodEncoder, FoodTextIndex> {
        val idx = index ?: FoodTextIndex.read(context.assets.open(TEXT_ASSET).use { it.readBytes() }).also { index = it }
        if (encoder == null && !model.ready) throw ModelMissingException()
        val enc = encoder ?: FoodEncoder.open(context, model.file).also { encoder = it }
        return enc to idx
    }

    private fun scheduleRelease() {
        release?.cancel()
        release = scope.launch {
            delay(IDLE_MILLIS)
            lock.withLock { close() }
        }
    }

    /** Отпустить модель, когда закончится текущее распознавание (система просит память). */
    fun trim() {
        scope.launch { lock.withLock { close() } }
    }

    /** Отпустить модель (память); при следующем фото она загрузится снова. Вызывать под [lock]. */
    private fun close() {
        encoder?.close()
        encoder = null
    }

    companion object {
        const val TEXT_ASSET = "models/food_text.bin"
        private const val IDLE_MILLIS = 5 * 60_000L
        private val PARTS = listOf(
            RectF(0.15f, 0.15f, 0.85f, 0.85f),
            RectF(0f, 0f, 0.6f, 0.6f),
            RectF(0.4f, 0f, 1f, 0.6f),
            RectF(0f, 0.4f, 0.6f, 1f),
            RectF(0.4f, 0.4f, 1f, 1f),
        )
    }
}
