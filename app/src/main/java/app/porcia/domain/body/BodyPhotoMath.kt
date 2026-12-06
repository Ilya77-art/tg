package app.porcia.domain.body

import app.porcia.domain.BodyFatCalculator
import app.porcia.domain.Sex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Силуэт человека: true — пиксель тела (маска сегментации модели позы).
 * [probability] — исходная уверенность модели; по её провалам видно, где рука касается корпуса.
 */
class Silhouette(
    val width: Int,
    val height: Int,
    private val bits: BooleanArray,
    private val probability: FloatArray? = null,
) {
    init {
        require(bits.size == width * height)
        require(probability == null || probability.size == width * height)
    }

    operator fun get(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height && bits[y * width + x]

    /** Уверенность, что пиксель — тело: 0…1; без карты уверенности — 1 или 0 по маске. */
    fun confidence(x: Int, y: Int): Float = when {
        x !in 0 until width || y !in 0 until height -> 0f
        probability != null -> probability[y * width + x]
        else -> if (bits[y * width + x]) 1f else 0f
    }

    /** Непрерывный участок силуэта в строке [y], содержащий точку [cx]; null — точка вне силуэта. */
    fun runAt(y: Int, cx: Int): IntRange? {
        if (!this[cx, y]) return null
        var l = cx
        while (this[l - 1, y]) l--
        var r = cx
        while (this[r + 1, y]) r++
        return l..r
    }

    /**
     * Как [runAt], но если точка чуть мимо силуэта — например, кончик носа в профиль, — берёт
     * ближайший участок той же строки не дальше [radius] пикселей.
     */
    fun runNear(y: Int, cx: Int, radius: Int): IntRange? {
        for (d in 0..radius) {
            runAt(y, cx - d)?.let { return it }
            runAt(y, cx + d)?.let { return it }
        }
        return null
    }

    /** Все непрерывные участки силуэта в строке [y], слева направо. */
    fun runsIn(y: Int): List<IntRange> {
        if (y !in 0 until height) return emptyList()
        val out = ArrayList<IntRange>()
        var x = 0
        while (x < width) {
            if (bits[y * width + x]) {
                val start = x
                while (x + 1 < width && bits[y * width + x + 1]) x++
                out += start..x
            }
            x++
        }
        return out
    }

    companion object {
        fun fromProbabilities(width: Int, height: Int, p: FloatArray, threshold: Float = 0.5f) =
            Silhouette(width, height, BooleanArray(width * height) { p[it] > threshold }, p)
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
    // Уши, локти и кисти уточняют замер; без них (видимость 0) он тоже работает.
    val leftEar: Pt = MISSING,
    val rightEar: Pt = MISSING,
    val leftElbow: Pt = MISSING,
    val rightElbow: Pt = MISSING,
    val leftPinky: Pt = MISSING,
    val rightPinky: Pt = MISSING,
    val leftIndex: Pt = MISSING,
    val rightIndex: Pt = MISSING,
) {
    companion object {
        private val MISSING = Pt(0f, 0f, 0f)

        /** [all] — 33 точки MediaPipe Pose в пикселях. */
        fun fromPose(all: List<Pt>): BodyKeypoints {
            require(all.size >= 33)
            return BodyKeypoints(
                nose = all[0], mouthLeft = all[9], mouthRight = all[10],
                leftShoulder = all[11], rightShoulder = all[12], leftWrist = all[15], rightWrist = all[16],
                leftHip = all[23], rightHip = all[24], leftHeel = all[29], rightHeel = all[30],
                leftFoot = all[31], rightFoot = all[32],
                leftEar = all[7], rightEar = all[8], leftElbow = all[13], rightElbow = all[14],
                leftPinky = all[17], rightPinky = all[18], leftIndex = all[19], rightIndex = all[20],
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
        /** Срезы силуэта по всей высоте, см — для 3D-модели. */
        val profile: List<ProfileRow> = emptyList(),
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
        // В профиль кончик носа модель часто ставит на пару пикселей за краем маски — тогда
        // берём силуэт рядом с ним, а если и там пусто — от середины ушей.
        val shoulderY = (kp.leftShoulder.y + kp.rightShoulder.y) / 2
        val headRadius = max(3, ((shoulderY - kp.nose.y) * 0.2f).roundToInt())
        fun headRun(p: Pt): Pair<Int, IntRange>? {
            val y = p.y.roundToInt().coerceIn(0, mask.height - 1)
            val x = p.x.roundToInt().coerceIn(0, mask.width - 1)
            return mask.runNear(y, x, headRadius)?.let { y to it }
        }
        val ears = listOf(kp.leftEar, kp.rightEar).filter { it.visible }
        val earsMid = if (ears.isEmpty()) null else Pt(ears.map { it.x }.average().toFloat(), ears.map { it.y }.average().toFloat())
        var (top, run) = headRun(kp.nose) ?: earsMid?.let { headRun(it) }
            ?: return PhotoMeasure.Problem("Не удалось выделить силуэт. Нужен ровный фон и хороший свет.")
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

        /** Середина корпуса в строке [y]: на линии от середины бёдер к середине плеч. */
        fun centerX(y: Double): Double = hipX + (shoulderX - hipX) * ((hipY - y) / torso)

        // Анфас опущенные руки часто касаются боков, и маска сливает их с корпусом: тогда
        // руку по её оси (точки позы) и толщине вырезаем из ширины талии и бёдер.
        val arms = if (view == PhotoView.FRONT) {
            listOfNotNull(
                Arm.of(kp.leftShoulder, kp.leftElbow, kp.leftWrist, kp.leftIndex, kp.leftPinky, mask, ::centerX, heightPx),
                Arm.of(kp.rightShoulder, kp.rightElbow, kp.rightWrist, kp.rightIndex, kp.rightPinky, mask, ::centerX, heightPx),
            )
        } else {
            emptyList()
        }

        /**
         * Строка на доле [t] корпуса от бёдер (0) к плечам (1); отрицательные — ниже тазобедренных суставов.
         * Если рука слилась с корпусом, граница — провал уверенности модели между ними; без провала
         * (кисть легла на бедро) — по оси и толщине руки, и такой отрезок помечен как приблизительный.
         */
        fun spanAt(t: Double): Cut? {
            val y = (hipY - t * torso).roundToInt()
            val cx = centerX(y.toDouble()).roundToInt()
            val run = mask.runAt(y, cx) ?: return null
            var x0 = run.first
            var x1 = run.last
            var guessed = false
            for (arm in arms) {
                val ax = arm.xAt(y.toDouble()) ?: continue
                val reach = (arm.halfWidth * 3).roundToInt()
                // Участок доходит до оси руки — значит, в этой строке рука слилась с корпусом.
                if (ax < cx && x0 <= ax) {
                    val from = ceil(ax).toInt()
                    val valley = (from..min(cx - 1, from + reach)).minByOrNull { mask.confidence(it, y) }
                    x0 = if (valley != null && mask.confidence(valley, y) < VALLEY) {
                        max(x0, valley)
                    } else {
                        guessed = true
                        // Внешний край руки — край участка; кисть бывает тоньше предплечья.
                        max(x0, ceil(ax + (ax - x0).coerceIn(arm.halfWidth * 0.5, arm.halfWidth)).toInt())
                    }
                }
                if (ax > cx && x1 >= ax) {
                    val from = floor(ax).toInt()
                    val valley = (max(cx + 1, from - reach)..from).minByOrNull { mask.confidence(it, y) }
                    x1 = if (valley != null && mask.confidence(valley, y) < VALLEY) {
                        min(x1, valley)
                    } else {
                        guessed = true
                        min(x1, floor(ax - (x1 - ax).coerceIn(arm.halfWidth * 0.5, arm.halfWidth)).toInt())
                    }
                }
            }
            return if (cx in x0..x1) Cut(Span(y, x0, x1), guessed) else null
        }

        /** Сглаживание: медиана ширины в соседних строках убирает зубцы края маски. */
        fun smoothed(t: Double): Cut? {
            val d = 0.01
            val cuts = listOf(t - d, t, t + d).mapNotNull { spanAt(it) }
            if (cuts.isEmpty()) return null
            return cuts.sortedBy { it.span.width }[cuts.size / 2]
        }

        fun band(from: Double, to: Double, steps: Int = 30): List<Cut> =
            (0..steps).mapNotNull { smoothed(from + (to - from) * it / steps) }

        val waist = when {
            sex == Sex.FEMALE && view == PhotoView.FRONT -> band(0.15, 0.45).minByOrNull { it.span.width }
            else -> smoothed(0.27) // уровень пупка
        }?.span ?: return PhotoMeasure.Problem("Не удалось найти талию. Встаньте прямо на однотонном фоне.")

        if (view == PhotoView.FRONT) {
            val wristsInside = listOf(kp.leftWrist, kp.rightWrist).any { w ->
                w.visible && abs(w.y - waist.y) < torso * 0.25 && w.x >= waist.x0 && w.x <= waist.x1
            }
            if (wristsInside || waist.width > heightPx * 0.30) {
                return PhotoMeasure.Problem("Руки сливаются с корпусом. Отведите их в стороны на 20–30 см.")
            }
        }

        // Бёдра — самая широкая строка у тазобедренных суставов. Строки, где граница с кистью
        // угадана по точкам позы, берём, только если надёжных почти нет.
        val hipCuts = band(-0.12, 0.08)
        val trusted = hipCuts.filter { !it.guessed }
        val hip = (if (trusted.size * 4 >= hipCuts.size) trusted else hipCuts).maxByOrNull { it.span.width }?.span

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

        val pxPerCm = heightPx / heightCm
        // В профиль «вперёд» — туда, куда смотрит нос относительно ушей.
        val forward = if (view == PhotoView.SIDE && earsMid != null && kp.nose.x < earsMid.x) -1.0 else 1.0
        val legZone = max((hip ?: waist).width / 2.0, heightPx * 0.06) * 1.4
        val profile = (0 until PROFILE_ROWS).map { i ->
            val t = (i + 0.5) / PROFILE_ROWS
            val y = (top + t * heightPx).roundToInt().coerceIn(0, mask.height - 1)
            val axis = if (y <= hipY) centerX(y.toDouble()) else hipX.toDouble()
            val runs: List<IntRange> = when {
                y >= shoulderY && y <= hipY -> listOfNotNull(spanAt((hipY - y) / torso.toDouble())?.span?.let { it.x0..it.x1 })
                y < shoulderY -> listOfNotNull(mask.runNear(y, axis.roundToInt(), headRadius * 2))
                else -> mask.runsIn(y)
                    .filter { abs((it.first + it.last) / 2.0 - axis) < legZone && it.last - it.first >= 2 }
                    .sortedByDescending { it.last - it.first }
                    .take(if (view == PhotoView.FRONT) 2 else 1)
                    .sortedBy { it.first }
            }
            ProfileRow(
                t,
                runs.map { r -> ((r.first + r.last) / 2.0 - axis) / pxPerCm * forward to (r.last - r.first + 1) / pxPerCm },
            )
        }

        return PhotoMeasure.Ok(view, pxPerCm, top, bottom, neck, waist, hip, profile)
    }

    /** Сколько срезов по высоте тела хранит 3D-модель. */
    const val PROFILE_ROWS = 72

    /** Уверенность модели ниже этой — провал между рукой и корпусом. */
    private const val VALLEY = 0.9f

    /** Отрезок корпуса; [guessed] — граница с рукой угадана по точкам позы, а не видна на маске. */
    private class Cut(val span: Span, val guessed: Boolean)

    /** Рука на снимке анфас: ось плечо → локоть → запястье → кончики пальцев и половина толщины, пиксели. */
    private class Arm(private val line: List<Pt>, val halfWidth: Double) {
        /** Ось руки в строке [y]; null — рука до этой строки не достаёт или идёт горизонтально. */
        fun xAt(y: Double): Double? {
            for (i in 0 until line.size - 1) {
                val a = line[i]
                val b = line[i + 1]
                if (abs(b.y - a.y) < 1f || y < min(a.y, b.y) || y > max(a.y, b.y)) continue
                return a.x + (b.x - a.x) * (y - a.y) / (b.y - a.y)
            }
            return null
        }

        companion object {
            fun of(
                shoulder: Pt, elbow: Pt, wrist: Pt, index: Pt, pinky: Pt,
                mask: Silhouette, centerX: (Double) -> Double, heightPx: Int,
            ): Arm? {
                if (!elbow.visible || !wrist.visible) return null
                val hand = listOf(index, pinky).filter { it.visible }
                val line = buildList {
                    add(shoulder)
                    add(elbow)
                    add(wrist)
                    if (hand.isNotEmpty()) {
                        // Точки кисти — костяшки; пальцы примерно той же длины, что и ладонь.
                        val k = Pt(hand.map { it.x }.average().toFloat(), hand.map { it.y }.average().toFloat())
                        add(k)
                        add(Pt(2 * k.x - wrist.x, 2 * k.y - wrist.y))
                    } else {
                        add(Pt(wrist.x + (wrist.x - elbow.x) * 0.45f, wrist.y + (wrist.y - elbow.y) * 0.45f))
                    }
                }
                // Толщина — по нижней части предплечья в строках, где оно отделено от корпуса.
                val widths = (0..20).mapNotNull { i ->
                    val t = 0.3 + 0.7 * i / 20
                    val y = elbow.y + (wrist.y - elbow.y) * t
                    val x = elbow.x + (wrist.x - elbow.x) * t
                    val run = mask.runAt(y.roundToInt(), x.roundToInt()) ?: return@mapNotNull null
                    if (centerX(y.toDouble()).roundToInt() in run) null else run.last - run.first + 1
                }.sorted()
                val width = widths.getOrNull(widths.size / 4)?.toDouble() ?: (heightPx * 0.035)
                return Arm(line, width / 2)
            }
        }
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
