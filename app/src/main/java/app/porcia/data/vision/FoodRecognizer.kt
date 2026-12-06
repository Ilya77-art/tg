package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import app.porcia.domain.food.FoodCandidate
import app.porcia.domain.food.FoodCatalog
import app.porcia.domain.food.FoodRanking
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

/** Итог распознавания: кандидаты и уверенность лучшего (ниже порога — «не узнали»). */
data class FoodRecognition(val candidates: List<FoodCandidate>) {
    val confident: Boolean get() = (candidates.firstOrNull()?.score ?: 0f) >= FoodRanking.CONFIDENT_SCORE
}

/**
 * Распознавание еды на телефоне двумя моделями MediaPipe:
 * AIY food_V1 (≈2000 блюд) и EfficientNet-Lite0 (ImageNet: фрукты, овощи, напитки).
 * Каждая модель смотрит на кадр целиком и на центральную часть — тарелка часто занимает не весь снимок.
 */
class FoodRecognizer(private val context: Context, private val catalog: () -> FoodCatalog) {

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
        lock.withLock {
            try {
                val food = dishes ?: classifier(FOOD_MODEL, 10).also { dishes = it }
                val imagenet = general ?: classifier(GENERAL_MODEL, 8).also { general = it }
                val image = BitmapImageBuilder(bitmap).build()
                val scores = buildList {
                    for (roi in listOf(null, CENTER)) {
                        addAll(classify(food, image, roi, "f:"))
                        addAll(classify(imagenet, image, roi, "i:"))
                    }
                }
                // Целый кадр и центр: по каждой метке берём лучший ответ.
                val best = scores.groupBy { it.key }.map { (k, v) -> LabelScore(k, v.maxOf { it.score }) }
                FoodRecognition(FoodRanking.rank(best, catalog()))
            } catch (e: VisionException) {
                throw e
            } catch (e: Throwable) {
                throw VisionException("Не удалось запустить распознавание на этом телефоне.", e)
            }
        }
    }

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
    }
}
