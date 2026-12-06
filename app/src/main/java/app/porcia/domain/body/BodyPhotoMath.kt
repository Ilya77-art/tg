package app.porcia.domain.body

import app.porcia.domain.BodyFatCalculator
import app.porcia.domain.Sex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Силуэт человека: true — пиксель тела (маска сегментации модели позы). */
class Silhouette(val width: Int, val height: Int, private val bits: BooleanArray) {
    init {
        require(bits.size == width * height)
    }

    operator fun get(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height && bits[y * width + x]

    /** Непрерывный участок силуэта в строке [y], содержащий точку [cx]; null — точка вне силуэта. */
    fun runAt(y: Int, cx: Int): IntRange? {
        if (!this[cx, y]) return null
        var l = cx
        while (this[l - 1, y]) l--
        var r = cx
        while (this[r + 1, y]) r++
        return l..r
    }

    companion object {
        fun fromProbabilities(width: Int, height: Int, p: FloatArray, threshold: Float = 0.5f) =
            Silhouette(width, height, BooleanArray(width * height) { p[it] > threshold })
    }
}

/** Точка в пикселях и уверенность модели, что она видна. */
data class Pt(val x: Float, val y: Float, val visibility: Float = 1f) {
    val visible get() = visibility >= 0.5f
}

/** Нужные точки из 33 точек позы MediaPipe. */
data class BodyKeypoints(
    val nose: Pt,
    val mouthLeft: Pt,
    val mouthRight: Pt,
    val leftShoulder: Pt,
    val rightShoulder: Pt,
    val leftWrist: Pt,
    val rightWrist: Pt,
    val leftHip: Pt,
    val rightHip: Pt,
    val leftHeel: Pt,
    val rightHeel: Pt,
    val leftFoot: Pt,
    val rightFoot: Pt,
) {
    companion object {
        /** [all] — 33 точки MediaPipe Pose в пикселях. */
        fun fromPose(all: List<Pt>): BodyKeypoints {
            require(all.size >= 33)
            return BodyKeypoints(
                nose = all[0], mouthLeft = all[9], mouthRight = all[10],
                leftShoulder = all[11], rightShoulder = all[12], leftWrist = all[15], rightWrist = all[16],
                leftHip = all[23], rightHip = all[24], leftHeel = all[29], rightHeel = all[30],
                leftFoot = all[31], rightFoot = all[32],
            )
        }
    }
}

/** Горизонтальный отрезок силуэта на уровне [y]: от [x0] до [x1] включительно. */
data class Span(val y: Int, val x0: Int, val x1: Int) {
    val width: Int get() = x1 - x0 + 1
}

enum class PhotoView { FRONT, SIDE }

sealed interface PhotoMeasure {
    /** Всё измерено: ширина (анфас) или глубина (профиль) тела на уровнях шеи, талии и бёдер. */
    data class Ok(
        val view: PhotoView,
        val pxPerCm: Double,
        val topY: Int,
        val bottomY: Int,
        val neck: Span?,
        val waist: Span,
        val hip: Span?,
    ) : PhotoMeasure

    /** Фото не подходит — [message] объясняет, как переснять. */
    data class Problem(val message: String) : PhotoMeasure
}

/** Итог по фото: обхваты (см) и процент жира. */
data class PhotoBodyEstimate(
    val neckCm: Double?,
    val waistCm: Double,
    val hipCm: Double?,
    val rfmPercent: Double,
    val navyPercent: Double?,
    val usedSide: Boolean,
) {
    /** Среднее формул RFM (рост и талия) и ВМС (шея, талия, бёдра), если обхват шеи правдоподобен. */
    val percent: Double get() = navyPercent?.let { (it + rfmPercent) / 2 } ?: rfmPercent

    /** Погрешность: без фото в профиль глубину тела приходится брать из типичных пропорций. */
    val errorPercent: Double get() = if (usedSide) 3.5 else 5.0
}

/**
 * Замер тела по фото: силуэт + точки позы → масштаб по росту → ширина тела на уровнях шеи, талии, бёдер.
 * Анфас даёт ширину, профиль — глубину; обхват считается как периметр эллипса.
 * Если профиля нет, глубина берётся из типичного соотношения глубины и ширины.
 */
object BodyPhotoMath {

    /** Типичное отношение глубины к ширине (поперечные срезы тела). */
    private const val NECK_DEPTH_RATIO = 1.0
    private const val WAIST_DEPTH_RATIO_MALE = 0.78
    private const val WAIST_DEPTH_RATIO_FEMALE = 0.72
    private const val HIP_DEPTH_RATIO = 0.72

    /** [checkStance] = false только для тестов геометрии на снимках не из приложения. */
    fun measure(mask: Silhouette, kp: BodyKeypoints, heightCm: Double, sex: Sex, checkStance: Boolean = true): PhotoMeasure {
        val core = listOf(kp.nose, kp.leftShoulder, kp.rightShoulder, kp.leftHip, kp.rightHip)
        if (core.any { !it.visible }) {
            return PhotoMeasure.Problem("Не видно тело целиком. Встаньте в полный рост, лицом или боком к камере.")
        }
        val feet = listOf(kp.leftHeel, kp.rightHeel, kp.leftFoot, kp.rightFoot).filter { it.visible && it.y < mask.height }
        if (feet.isEmpty()) return PhotoMeasure.Problem("Не видно ступней. Нужен снимок в полный рост — от макушки до пяток.")

        // Макушка: поднимаемся от носа по силуэту головы. Голова бывает наклонена, поэтому
        // в каждой строке ищем силуэт над отрезком предыдущей строки, а не строго над носом.
        val noseX = kp.nose.x.roundToInt().coerceIn(0, mask.width - 1)
        var top = kp.nose.y.roundToInt().coerceIn(0, mask.height - 1)
        var run = mask.runAt(top, noseX) ?: return PhotoMeasure.Problem("Не удалось выделить силуэт. Нужен ровный фон и хороший свет.")
        while (top > 0) {
            val x = run.firstOrNull { mask[it, top - 1] } ?: break
            run = mask.runAt(top - 1, x) ?: break
            top--
        }
        if (top <= 1) return PhotoMeasure.Problem("Голова не помещается в кадр. Отойдите чуть дальше.")
        val bottom = feet.maxOf { it.y }.roundToInt()
        val heightPx = bottom - top
        if (heightPx < mask.height * 0.35) return PhotoMeasure.Problem("Вы слишком далеко. Встаньте так, чтобы занимать почти весь кадр по высоте.")
        // Широкий шаг или выпад занижает рост в кадре, а значит и масштаб.
        if (checkStance && feet.size >= 2 && feet.maxOf { it.x } - feet.minOf { it.x } > heightPx * 0.4) {
            return PhotoMeasure.Problem("Встаньте прямо: стопы на ширине плеч, без широкого шага.")
        }

        val shoulderY = (kp.leftShoulder.y + kp.rightShoulder.y) / 2
        val shoulderX = (kp.leftShoulder.x + kp.rightShoulder.x) / 2
        val hipY = (kp.leftHip.y + kp.rightHip.y) / 2
        val hipX = (kp.leftHip.x + kp.rightHip.x) / 2
        val torso = hipY - shoulderY
        if (torso < heightPx * 0.15) return PhotoMeasure.Problem("Не получилось найти корпус. Встаньте прямо, руки отведите от тела.")

        val shoulderSpread = abs(kp.leftShoulder.x - kp.rightShoulder.x) / heightPx
        val view = when {
            shoulderSpread >= 0.12 -> PhotoView.FRONT
            shoulderSpread <= 0.08 -> PhotoView.SIDE
            else -> return PhotoMeasure.Problem("Повернитесь ровно лицом к камере или ровно боком.")
        }

        /** Строка на доле [t] корпуса от бёдер (0) к плечам (1); отрицательные — ниже тазобедренных суставов. */
        fun spanAt(t: Double): Span? {
            val y = (hipY - t * torso).roundToInt()
            val cx = (hipX + (shoulderX - hipX) * t).roundToInt()
            return mask.runAt(y, cx)?.let { Span(y, it.first, it.last) }
        }

        /** Сглаживание: медиана ширины в соседних строках убирает зубцы края маски. */
        fun smoothed(t: Double): Span? {
            val d = 0.01
            val spans = listOf(t - d, t, t + d).mapNotNull { spanAt(it) }
            if (spans.isEmpty()) return null
            return spans.sortedBy { it.width }[spans.size / 2]
        }

        fun band(from: Double, to: Double, steps: Int = 30): List<Span> =
            (0..steps).mapNotNull { smoothed(from + (to - from) * it / steps) }

        val waist = when {
            sex == Sex.FEMALE && view == PhotoView.FRONT -> band(0.15, 0.45).minByOrNull { it.width }
            else -> smoothed(0.27) // уровень пупка
        } ?: return PhotoMeasure.Problem("Не удалось найти талию. Встаньте прямо на однотонном фоне.")

        if (view == PhotoView.FRONT) {
            val wristsInside = listOf(kp.leftWrist, kp.rightWrist).any { w ->
                w.visible && abs(w.y - waist.y) < torso * 0.25 && w.x >= waist.x0 && w.x <= waist.x1
            }
            if (wristsInside || waist.width > heightPx * 0.30) {
                return PhotoMeasure.Problem("Руки сливаются с корпусом. Отведите их в стороны на 20–30 см.")
            }
        }

        val hip = band(-0.12, 0.08).maxByOrNull { it.width }

        val mouthY = (kp.mouthLeft.y + kp.mouthRight.y) / 2
        val mouthX = (kp.mouthLeft.x + kp.mouthRight.x) / 2
        val neck = if (kp.mouthLeft.visible || kp.mouthRight.visible) {
            (0..20).mapNotNull { i ->
                val f = 0.35 + 0.5 * i / 20
                val y = (mouthY + (shoulderY - mouthY) * f).roundToInt()
                val cx = (mouthX + (shoulderX - mouthX) * f).roundToInt()
                mask.runAt(y, cx)?.let { Span(y, it.first, it.last) }
            }.minByOrNull { it.width }
        } else {
            null
        }

        return PhotoMeasure.Ok(view, heightPx / heightCm, top, bottom, neck, waist, hip)
    }

    /** Периметр эллипса по ширине и глубине (формула Рамануджана). */
    fun ellipseCircumference(width: Double, depth: Double): Double {
        val a = width / 2
        val b = depth / 2
        return PI * (3 * (a + b) - sqrt((3 * a + b) * (a + 3 * b)))
    }

    /**
     * Relative Fat Mass (Woolcott & Bergman, 2018): процент жира по росту и талии,
     * сверен с денситометрией (DXA) на 12 000 взрослых.
     */
    fun rfm(sex: Sex, heightCm: Double, waistCm: Double): Double =
        (64 - 20 * heightCm / waistCm + if (sex == Sex.FEMALE) 12 else 0).coerceIn(4.0, 60.0)

    fun estimate(sex: Sex, heightCm: Double, front: PhotoMeasure.Ok, side: PhotoMeasure.Ok?): PhotoBodyEstimate? {
        if (front.view != PhotoView.FRONT) return null
        fun cm(span: Span?, scale: Double) = span?.let { it.width / scale }
        val sideScale = side?.pxPerCm

        fun circumference(width: Double?, depth: Double?, ratio: Double): Double? {
            width ?: return null
            return ellipseCircumference(width, depth ?: width * ratio)
        }

        val waistRatio = if (sex == Sex.MALE) WAIST_DEPTH_RATIO_MALE else WAIST_DEPTH_RATIO_FEMALE
        val waist = circumference(cm(front.waist, front.pxPerCm), sideScale?.let { cm(side.waist, it) }, waistRatio)
            ?.takeIf { it in 45.0..180.0 } ?: return null
        val neck = circumference(cm(front.neck, front.pxPerCm), sideScale?.let { cm(side.neck, it) }, NECK_DEPTH_RATIO)
            ?.takeIf { it in (if (sex == Sex.MALE) 30.0..52.0 else 26.0..46.0) }
        val hip = circumference(cm(front.hip, front.pxPerCm), sideScale?.let { cm(side.hip, it) }, HIP_DEPTH_RATIO)
            ?.takeIf { it in 65.0..180.0 }

        val navy = neck?.let { BodyFatCalculator.navy(sex, heightCm, it, waist, hip) }
        return PhotoBodyEstimate(
            neckCm = neck,
            waistCm = waist,
            hipCm = hip,
            rfmPercent = rfm(sex, heightCm, waist),
            navyPercent = navy,
            usedSide = side != null && side.view == PhotoView.SIDE,
        )
    }

    /** Масштаб для отладки и подписей: сколько сантиметров в отрезке. */
    fun spanCm(span: Span, pxPerCm: Double) = span.width / max(pxPerCm, 1e-6)
}
