package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import app.porcia.R
import app.porcia.domain.Sex
import app.porcia.domain.body.BodyKeypoints
import app.porcia.domain.body.BodyPhotoMath
import app.porcia.domain.body.PhotoMeasure
import app.porcia.domain.body.Pt
import app.porcia.domain.body.Silhouette
import app.porcia.domain.body.Span
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/** Результат по одному фото: замер (или что не так) и картинка с разметкой, если удалось измерить. */
data class BodyPhotoAnalysis(val measure: PhotoMeasure, val overlay: Bitmap?)

/**
 * Замер тела на телефоне: MediaPipe Pose Landmarker находит 33 точки позы и маску силуэта,
 * дальше геометрия в [BodyPhotoMath]. Фото никуда не отправляется.
 */
class BodyAnalyzer(private val context: Context) {

    private val lock = Mutex()
    private var landmarker: PoseLandmarker? = null
    private val labelFont: Typeface? by lazy {
        runCatching { ResourcesCompat.getFont(context, R.font.golos_semibold) }.getOrNull()
    }

    private fun create(): PoseLandmarker = PoseLandmarker.createFromOptions(
        context,
        PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
            .setRunningMode(RunningMode.IMAGE)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setOutputSegmentationMasks(true)
            .build(),
    )

    /**
     * Замер по фото. Если модель не запустилась или упала, пробуем ещё раз с новой моделью и снимком
     * поменьше; не вышло и так — [VisionException] с технической причиной, чтобы её можно было прислать.
     */
    suspend fun analyze(bitmap: Bitmap, heightCm: Double, sex: Sex): BodyPhotoAnalysis = withContext(Dispatchers.Default) {
        lock.withLock {
            try {
                detect(bitmap, heightCm, sex)
            } catch (first: Throwable) {
                Log.w(TAG, "Замер не удался, пробуем ещё раз", first)
                closeQuietly()
                try {
                    detect(shrink(bitmap, RETRY_SIDE), heightCm, sex)
                } catch (second: Throwable) {
                    Log.e(TAG, "Замер не удался и со второй попытки", second)
                    closeQuietly()
                    throw VisionException("Не удалось запустить замер на этом телефоне.\nПричина: ${reason(second)}", second)
                }
            }
        }
    }

    private fun detect(source: Bitmap, heightCm: Double, sex: Sex): BodyPhotoAnalysis {
        // MediaPipe принимает только обычный ARGB_8888 в памяти процесса.
        val bitmap = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
        val model = landmarker ?: create().also { landmarker = it }
        val result = model.detect(BitmapImageBuilder(alignWidth(bitmap)).build())
        val pose = result.landmarks().firstOrNull()
            ?: return BodyPhotoAnalysis(PhotoMeasure.Problem(NO_PERSON), null)
        val maskImage = result.segmentationMasks().orElse(null)?.firstOrNull()
            ?: return BodyPhotoAnalysis(PhotoMeasure.Problem(NO_PERSON), null)

        val w = maskImage.width
        val h = maskImage.height
        val buffer = ByteBufferExtractor.extract(maskImage).order(ByteOrder.nativeOrder())
        buffer.rewind()
        val probabilities = FloatArray(w * h)
        buffer.asFloatBuffer().get(probabilities)
        val mask = Silhouette.fromProbabilities(w, h, probabilities)

        val points = pose.map { lm -> Pt(lm.x() * w, lm.y() * h, lm.visibility().orElse(1f)) }
        val measure = BodyPhotoMath.measure(mask, BodyKeypoints.fromPose(points), heightCm, sex)
        val overlay = (measure as? PhotoMeasure.Ok)?.let { BodyOverlay.draw(bitmap, mask, it, labelFont) }
        return BodyPhotoAnalysis(measure, overlay)
    }

    private fun shrink(bitmap: Bitmap, side: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= side) return bitmap
        val k = side.toFloat() / longest
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * k).roundToInt(), (bitmap.height * k).roundToInt(), true)
    }

    private fun closeQuietly() {
        runCatching { landmarker?.close() }
        landmarker = null
    }

    fun close() {
        landmarker?.close()
        landmarker = null
    }

    companion object {
        const val MODEL = "models/pose_landmarker_full.task"
        private const val TAG = "Porcia/Body"
        private const val RETRY_SIDE = 1024

        /** Ширина кадра для модели кратна этому числу пикселей — см. [alignWidth]. */
        private const val ALIGN = 16

        /**
         * MediaPipe отдаёт маску силуэта, только если её строки идут в памяти без выравнивающих
         * промежутков, а это так лишь при ширине кадра, кратной 16 пикселям. Иначе — ошибка
         * «ImageFrame must store data contiguously». Снимки камеры (1200, 1600 px) проходят, а
         * обрезанные — нет. Дополняем кадр справа повтором крайнего столбца: масштаб не меняется,
         * силуэт остаётся на месте, лишние столбцы просто выходят за край фото.
         */
        fun alignWidth(bitmap: Bitmap): Bitmap {
            val aligned = (bitmap.width + ALIGN - 1) / ALIGN * ALIGN
            if (aligned == bitmap.width) return bitmap
            val out = Bitmap.createBitmap(aligned, bitmap.height, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                drawBitmap(bitmap, 0f, 0f, null)
                drawBitmap(
                    bitmap,
                    Rect(bitmap.width - 1, 0, bitmap.width, bitmap.height),
                    Rect(bitmap.width, 0, aligned, bitmap.height),
                    null,
                )
            }
            return out
        }

        /** Короткая техническая причина для экрана: класс ошибки и первая строка её текста. */
        fun reason(e: Throwable): String {
            val root = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.last()
            val text = root.message?.lineSequence()?.firstOrNull()?.trim()?.take(160)
            return root.javaClass.simpleName + if (text.isNullOrEmpty()) "" else ": $text"
        }
        private const val NO_PERSON = "Человек на фото не найден. Нужен снимок в полный рост на ровном фоне."
    }
}

/** Разметка замера поверх фото: подсвеченный силуэт, границы роста и линии шеи, талии, бёдер. */
object BodyOverlay {
    private const val SILHOUETTE = 0x55005B8A // синий цвета данных, 33%
    private const val GUIDE = 0xCCFFFFFF.toInt()
    private const val MEASURE = 0xFFA5472B.toInt() // терракота
    private const val HALO = 0xFFFFFFFF.toInt()

    /**
     * [font] — шрифт подписей; без него берётся системный полужирный. Маска может быть шире фото
     * (кадр для модели дополнен справа), поэтому масштаб один на обе оси — по высоте.
     */
    fun draw(photo: Bitmap, mask: Silhouette, m: PhotoMeasure.Ok, font: Typeface? = null): Bitmap {
        val out = photo.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val sy = out.height.toFloat() / mask.height
        val sx = sy

        val tint = IntArray(mask.width * mask.height) { i ->
            if (mask[i % mask.width, i / mask.width]) SILHOUETTE else 0
        }
        val tintBitmap = Bitmap.createBitmap(tint, mask.width, mask.height, Bitmap.Config.ARGB_8888)
        canvas.drawBitmap(tintBitmap, null, RectF(0f, 0f, mask.width * sx, out.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        tintBitmap.recycle()

        val unit = max(out.width, out.height) / 400f
        val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = GUIDE
            strokeWidth = unit * 1.2f
            pathEffect = DashPathEffect(floatArrayOf(unit * 4, unit * 3), 0f)
        }
        canvas.drawLine(0f, m.topY * sy, out.width.toFloat(), m.topY * sy, guide)
        canvas.drawLine(0f, m.bottomY * sy, out.width.toFloat(), m.bottomY * sy, guide)

        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MEASURE
            strokeWidth = unit * 3f
            strokeCap = Paint.Cap.ROUND
        }
        val halo = Paint(line).apply {
            color = HALO
            strokeWidth = unit * 5.5f
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = HALO
            textSize = unit * 15f
            typeface = font ?: Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MEASURE }

        fun span(s: Span?, name: String) {
            s ?: return
            val y = s.y * sy
            val x0 = s.x0 * sx
            val x1 = (s.x1 + 1) * sx
            canvas.drawLine(x0, y, x1, y, halo)
            canvas.drawLine(x0, y, x1, y, line)
            // Подпись справа от линии на плашке: читается на любом фоне.
            val pad = unit * 4f
            val boxW = text.measureText(name) + pad * 2
            val boxH = text.textSize + pad * 2
            var lx = x1 + unit * 5
            var top = y - boxH / 2
            if (lx + boxW > out.width) lx = x0 - unit * 5 - boxW
            if (lx < 0) {
                // С обеих сторон тесно: подпись над правым концом линии, целиком в кадре.
                lx = (x1 - boxW).coerceIn(0f, max(0f, out.width - boxW))
                top = y - boxH - unit * 6
            }
            canvas.drawRoundRect(lx, top, lx + boxW, top + boxH, unit * 5, unit * 5, label)
            canvas.drawText(name, lx + pad, top + pad + text.textSize * 0.82f, text)
        }
        span(m.neck, "шея")
        span(m.waist, "талия")
        span(m.hip, "бёдра")
        return out
    }
}
