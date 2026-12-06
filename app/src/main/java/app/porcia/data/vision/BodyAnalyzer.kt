package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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

    suspend fun analyze(bitmap: Bitmap, heightCm: Double, sex: Sex): BodyPhotoAnalysis = withContext(Dispatchers.Default) {
        lock.withLock {
            try {
                val model = landmarker ?: create().also { landmarker = it }
                val result = model.detect(BitmapImageBuilder(bitmap).build())
                val pose = result.landmarks().firstOrNull()
                    ?: return@withLock BodyPhotoAnalysis(PhotoMeasure.Problem(NO_PERSON), null)
                val maskImage = result.segmentationMasks().orElse(null)?.firstOrNull()
                    ?: return@withLock BodyPhotoAnalysis(PhotoMeasure.Problem(NO_PERSON), null)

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
                BodyPhotoAnalysis(measure, overlay)
            } catch (e: Throwable) {
                throw VisionException("Не удалось запустить замер на этом телефоне.", e)
            }
        }
    }

    fun close() {
        landmarker?.close()
        landmarker = null
    }

    companion object {
        const val MODEL = "models/pose_landmarker_full.task"
        private const val NO_PERSON = "Человек на фото не найден. Нужен снимок в полный рост на ровном фоне."
    }
}

/** Разметка замера поверх фото: подсвеченный силуэт, границы роста и линии шеи, талии, бёдер. */
object BodyOverlay {
    private const val SILHOUETTE = 0x55005B8A // синий цвета данных, 33%
    private const val GUIDE = 0xCCFFFFFF.toInt()
    private const val MEASURE = 0xFFA5472B.toInt() // терракота
    private const val HALO = 0xFFFFFFFF.toInt()

    /** [font] — шрифт подписей; без него берётся системный полужирный. */
    fun draw(photo: Bitmap, mask: Silhouette, m: PhotoMeasure.Ok, font: Typeface? = null): Bitmap {
        val out = photo.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val sx = out.width.toFloat() / mask.width
        val sy = out.height.toFloat() / mask.height

        val tint = IntArray(mask.width * mask.height) { i ->
            if (mask[i % mask.width, i / mask.width]) SILHOUETTE else 0
        }
        val tintBitmap = Bitmap.createBitmap(tint, mask.width, mask.height, Bitmap.Config.ARGB_8888)
        canvas.drawBitmap(tintBitmap, null, RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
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
            val tw = text.measureText(name)
            var lx = x1 + unit * 5
            if (lx + tw + pad * 2 > out.width) lx = x0 - unit * 5 - tw - pad * 2
            val top = y - text.textSize / 2 - pad
            canvas.drawRoundRect(lx, top, lx + tw + pad * 2, top + text.textSize + pad * 2, unit * 5, unit * 5, label)
            canvas.drawText(name, lx + pad, top + pad + text.textSize * 0.82f, text)
        }
        span(m.neck, "шея")
        span(m.waist, "талия")
        span(m.hip, "бёдра")
        return out
    }
}
