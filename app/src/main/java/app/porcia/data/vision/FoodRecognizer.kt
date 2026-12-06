package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import app.porcia.domain.food.FoodCandidate
import app.porcia.domain.food.FoodCatalog
import app.porcia.domain.food.FoodRanking
import app.porcia.domain.food.FoodViews
import app.porcia.domain.food.LabelScore
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class VisionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Итог распознавания: кандидаты и уверенность лучшего (ниже порога — «не узнали»).
 * [topLabels] — самые уверенные ответы моделей: по ним запоминаем, что человек выбрал.
 */
data class FoodRecognition(val candidates: List<FoodCandidate>, val topLabels: List<String> = emptyList()) {
    val confident: Boolean get() = (candidates.firstOrNull()?.score ?: 0f) >= FoodRanking.CONFIDENT_SCORE
}

/**
 * Распознавание еды на телефоне двумя моделями MediaPipe:
 * AIY food_V1 (≈2000 блюд) и EfficientNet-Lite0 (ImageNet: фрукты, овощи, напитки).
 *
 * - Кадр целиком и его зеркальная копия (среднее двух ответов устойчивее одного).
 * - Центральная часть — тарелка часто занимает не весь снимок.
 * - Четыре перекрывающиеся четверти (только модель блюд) — чтобы заметить второе блюдо на тарелке.
 * - Личные поправки: что человек раньше выбирал при тех же ответах модели ([personal]).
 */
class FoodRecognizer(
    private val context: Context,
    private val catalog: suspend () -> FoodCatalog,
    private val personal: suspend (List<String>) -> Map<String, Map<String, Int>> = { emptyMap() },
) {

    private val lock = Mutex()
    private var dishes: ImageClassifier? = null
    private var general: ImageClassifier? = null

    private fun classifier(asset: String, maxResults: Int): ImageClassifier =
        ImageClassifier.createFromOptions(
            context,
            ImageClassifier.ImageClassifierOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(asset).build())
                .setRunningMode(RunningMode.IMAGE)
                .setMaxResults(maxResults)
                .setScoreThreshold(0.01f)
                .setDisplayNamesLocale("en")
                .build(),
        )

    suspend fun recognize(bitmap: Bitmap): FoodRecognition = withContext(Dispatchers.Default) {
        val labels = lock.withLock {
            try {
                val food = dishes ?: classifier(FOOD_MODEL, 10).also { dishes = it }
                val imagenet = general ?: classifier(GENERAL_MODEL, 8).also { general = it }
                val image = BitmapImageBuilder(bitmap).build()
                val mirrored = mirror(bitmap)
                val mirrorImage = BitmapImageBuilder(mirrored).build()
                fun both(img: MPImage, roi: RectF?) = classify(food, img, roi, "f:") + classify(imagenet, img, roi, "i:")
                val result = FoodViews.combine(
                    full = both(image, null),
                    mirrored = both(mirrorImage, null),
                    center = both(image, CENTER),
                    parts = QUADRANTS.flatMap { classify(food, image, it, "f:") },
                )
                if (mirrored !== bitmap) mirrored.recycle()
                result
            } catch (e: VisionException) {
                throw e
            } catch (e: Throwable) {
                throw VisionException("Не удалось запустить распознавание на этом телефоне.", e)
            }
        }
        val top = labels.sortedByDescending { it.score }.filter { it.score >= 0.05f }.take(3).map { it.key }
        val choices = runCatching { personal(top) }.getOrDefault(emptyMap())
        FoodRecognition(FoodRanking.rank(labels, catalog(), personal = choices), top)
    }

    private fun mirror(b: Bitmap): Bitmap = runCatching {
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { preScale(-1f, 1f) }, false)
    }.getOrDefault(b)

    private fun classify(c: ImageClassifier, image: MPImage, roi: RectF?, prefix: String): List<LabelScore> {
        val options = roi?.let { ImageProcessingOptions.builder().setRegionOfInterest(it).build() }
        val result = if (options != null) c.classify(image, options) else c.classify(image)
        return result.classificationResult().classifications().firstOrNull()?.categories().orEmpty().map { cat ->
            val name = cat.displayName().ifBlank { cat.categoryName() }
            LabelScore(prefix + name, cat.score())
        }
    }

    fun close() {
        dishes?.close(); general?.close()
        dishes = null; general = null
    }

    companion object {
        const val FOOD_MODEL = "models/aiy_food_v1.tflite"
        const val GENERAL_MODEL = "models/efficientnet_lite0.tflite"
        private val CENTER = RectF(0.15f, 0.15f, 0.85f, 0.85f)
        private val QUADRANTS = listOf(
            RectF(0f, 0f, 0.6f, 0.6f),
            RectF(0.4f, 0f, 1f, 0.6f),
            RectF(0f, 0.4f, 0.6f, 1f),
            RectF(0.4f, 0.4f, 1f, 1f),
        )
    }
}
