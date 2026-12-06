package app.porcia.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sign
import kotlin.math.sqrt

/** День из дневника: суммы за день и число записей. */
data class DayIntake(
    val date: LocalDate,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val entries: Int,
)

/**
 * Расход энергии по фактическим данным: среднее потребление минус энергия, ушедшая
 * в изменение веса. Формулы ошибаются на ±10–15% у конкретного человека, а это — ваши цифры.
 */
data class RealExpenditure(
    val kcal: Int,
    /** Расход по формуле без уточнения — с ним и сравниваем. */
    val formulaKcal: Int,
    val avgIntake: Int,
    val kgPerWeek: Double,
    val days: Int,
    val loggedDays: Int,
) {
    /** Поправка к формуле; ограничена, чтобы неполные записи не увели норму слишком далеко. */
    val calibration: Double get() = (kcal.toDouble() / formulaKcal).coerceIn(Forecast.MIN_CALIBRATION, Forecast.MAX_CALIBRATION)
}

/** Прогноз по текущему темпу: дата и разброс, который даёт неточность самого темпа. */
data class TrendForecast(
    val kgPerWeek: Double,
    /** Вес на сегодня по линии тренда — без случайных колебаний последнего взвешивания. */
    val currentKg: Double,
    val date: LocalDate?,
    val earliest: LocalDate?,
    val latest: LocalDate?,
)

data class Milestone(val title: String, val weightKg: Double, val date: LocalDate?, val reached: Boolean)

/** Прогноз при питании по норме: вес по неделям, вехи и состав тела у цели. */
data class WeightProjection(
    val points: List<DatedValue>,
    val goalDate: LocalDate?,
    val milestones: List<Milestone>,
    val bodyFatAtGoal: Double?,
) {
    fun weightAt(date: LocalDate): Double? {
        val first = points.firstOrNull() ?: return null
        if (!date.isAfter(first.date)) return first.value
        val next = points.indexOfFirst { !it.date.isBefore(date) }
        if (next < 0) return points.last().value
        val a = points[next - 1]
        val b = points[next]
        val t = ChronoUnit.DAYS.between(a.date, date).toDouble() / ChronoUnit.DAYS.between(a.date, b.date)
        return a.value + (b.value - a.value) * t
    }
}

/** Прямая по точкам: значение в день [origin] и наклон в сутки с его стандартной ошибкой. */
data class LineFit(val origin: LocalDate, val intercept: Double, val slopePerDay: Double, val slopeError: Double?, val n: Int) {
    fun at(date: LocalDate): Double = intercept + slopePerDay * ChronoUnit.DAYS.between(origin, date)
}

object Forecast {
    const val MIN_CALIBRATION = 0.8
    const val MAX_CALIBRATION = 1.25

    /** Константа Форбса (кг): какая доля изменения веса приходится на жир, зависит от запаса жира. */
    private const val FORBES_C = 10.4

    fun fit(points: List<DatedValue>): LineFit? {
        if (points.size < 2) return null
        val origin = points.minOf { it.date }
        val xs = points.map { ChronoUnit.DAYS.between(origin, it.date).toDouble() }
        val ys = points.map { it.value }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx).pow(2) }
        if (sxx == 0.0) return null
        val slope = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx
        val intercept = my - slope * mx
        val error = if (points.size >= 3) {
            val ssr = xs.indices.sumOf { (ys[it] - (intercept + slope * xs[it])).pow(2) }
            sqrt(ssr / (points.size - 2) / sxx)
        } else {
            null
        }
        return LineFit(origin, intercept, slope, error, points.size)
    }

    /**
     * Реальный расход за последние [windowDays] дней. Нужны записи еды хотя бы в 10 днях и в 70% дней
     * периода (сегодняшний день ещё не закончен и не считается) и 4+ взвешивания на отрезке от 10 дней.
     * null — данных мало или они противоречивы (скорее всего, записано не всё).
     * [notBefore] отсекает первые недели после смены питания: тогда уходит вода и гликоген,
     * и вес падает быстрее, чем жир, — расход вышел бы завышенным.
     */
    fun realExpenditure(
        today: LocalDate,
        weights: List<DatedValue>,
        intake: List<DayIntake>,
        formulaTdee: Int,
        windowDays: Long = 28,
        notBefore: LocalDate? = null,
    ): RealExpenditure? {
        val from = maxOf(today.minusDays(windowDays), notBefore ?: LocalDate.MIN)
        val w = weights.filter { !it.date.isBefore(from) && !it.date.isAfter(today) }.sortedBy { it.date }
        if (w.size < 4 || ChronoUnit.DAYS.between(w.first().date, w.last().date) < 10) return null
        val start = maxOf(from, w.first().date)
        val days = ChronoUnit.DAYS.between(start, today).toInt()
        val logged = intake.filter { it.kcal > 0 && !it.date.isBefore(start) && it.date.isBefore(today) }
        if (logged.size < 10 || logged.size < days * 0.7) return null
        val avg = logged.sumOf { it.kcal } / logged.size
        if (avg < 800) return null
        val fit = fit(w) ?: return null
        val tdee = avg - fit.slopePerDay * KCAL_PER_KG_FAT
        if (tdee < formulaTdee * 0.6 || tdee > formulaTdee * 1.6) return null
        return RealExpenditure(
            kcal = (tdee / 10).roundToLong().toInt() * 10,
            formulaKcal = formulaTdee,
            avgIntake = avg.roundToLong().toInt(),
            kgPerWeek = fit.slopePerDay * 7,
            days = days,
            loggedDays = logged.size,
        )
    }

    /**
     * Прогноз по текущему темпу (линейная регрессия за последние [windowDays] дней). Разброс дат —
     * темп ± его стандартная ошибка: чем больше взвешиваний и чем ровнее они, тем он уже.
     */
    fun trend(weights: List<DatedValue>, targetKg: Double, today: LocalDate, windowDays: Long = 28): TrendForecast? {
        val last = weights.maxOfOrNull { it.date } ?: return null
        val recent = weights.filter { ChronoUnit.DAYS.between(it.date, last) < windowDays }
        if (recent.size < 3 || ChronoUnit.DAYS.between(recent.minOf { it.date }, last) < 7) return null
        val fit = fit(recent) ?: return null
        val current = fit.at(today)
        val rate = fit.slopePerDay

        fun dateFor(r: Double): LocalDate? {
            val remaining = targetKg - current
            if (abs(remaining) < 0.3) return today
            if (r == 0.0 || remaining * r <= 0) return null
            val days = remaining / r
            if (days > 3 * 365) return null
            return today.plusDays(days.roundToLong())
        }

        val se = fit.slopeError
        val faster = se?.let { rate + sign(rate) * it }
        val slower = se?.let { rate - sign(rate) * it }
        return TrendForecast(
            kgPerWeek = rate * 7,
            currentKg = current,
            date = dateFor(rate),
            earliest = faster?.let { dateFor(it) },
            latest = slower?.let { dateFor(it) },
        )
    }

    /**
     * Прогноз при питании по норме приложения. Норма пересчитывается каждую неделю по новому весу,
     * как и в приложении, — поэтому учтены и снижение расхода, и пределы дефицита (25% и минимум калорий).
     * Состав тела меняется по кривой Форбса: чем меньше жира, тем большая доля потерь — не жир.
     */
    fun planProjection(
        profile: UserProfile,
        currentKg: Double,
        startWeightKg: Double,
        today: LocalDate,
        horizonWeeks: Int = 104,
    ): WeightProjection {
        val target = profile.targetWeightKg
        val goal = NutritionCalculator.goalType(currentKg, target)
        var w = currentKg
        var fat = profile.bodyFatPercent?.let { currentKg * it / 100 }
        var date = today
        val points = mutableListOf(DatedValue(today, w))
        var goalDate: LocalDate? = if (goal == GoalType.MAINTAIN) today else null

        fun moveFat(dw: Double) {
            fat = fat?.let { f -> (f + dw * f / (f + FORBES_C)).coerceAtLeast(w * 0.03) }
        }

        if (goal != GoalType.MAINTAIN) {
            var lastChange = 0.0
            for (week in 1..horizonWeeks) {
                val p = NutritionCalculator.plan(profile.copy(weightKg = w, bodyFatPercent = fat?.let { it / w * 100 }), date)
                if (p.goal == GoalType.MAINTAIN) {
                    // В полукилограмме от цели норма уже на поддержание — последний отрезок проходим прежним темпом.
                    val days = if (lastChange != 0.0) ((target - w) / lastChange * 7).roundToLong().coerceAtLeast(0) else 0
                    moveFat(target - w)
                    w = target
                    goalDate = date.plusDays(days)
                    if (days > 0) points += DatedValue(goalDate, w)
                    break
                }
                val change = -p.dailyDelta * 7.0 / KCAL_PER_KG_FAT
                lastChange = change
                if (abs(change) < 0.01) break // дефицита нет — к цели не движемся
                val next = w + change
                if ((goal == GoalType.LOSE && next <= target) || (goal == GoalType.GAIN && next >= target)) {
                    val days = ((target - w) / change * 7).roundToLong()
                    moveFat(target - w)
                    w = target
                    goalDate = date.plusDays(days)
                    points += DatedValue(goalDate, w)
                    break
                }
                moveFat(change)
                w = next
                date = date.plusWeeks(1)
                points += DatedValue(date, w)
            }
        }

        return WeightProjection(
            points = points,
            goalDate = goalDate,
            milestones = milestones(profile, goal, currentKg, startWeightKg, points, goalDate),
            bodyFatAtGoal = if (goalDate != null) fat?.let { it / w * 100 } else null,
        )
    }

    private fun milestones(
        profile: UserProfile,
        goal: GoalType,
        currentKg: Double,
        startWeightKg: Double,
        points: List<DatedValue>,
        goalDate: LocalDate?,
    ): List<Milestone> {
        val target = profile.targetWeightKg
        val list = mutableListOf<Milestone>()
        if (goal == GoalType.LOSE || (goal == GoalType.MAINTAIN && startWeightKg > target + 1)) {
            val h2 = (profile.heightCm / 100).pow(2)
            val start = maxOf(startWeightKg, currentKg)
            fun add(title: String, kg: Double) {
                if (kg <= target + 0.3 || kg >= start) return
                list += Milestone(title, kg, crossing(points, kg), reached = currentKg <= kg)
            }
            add("−5% от начального веса", start * 0.95)
            add("−10% от начального веса", start * 0.90)
            // ИМТ показывается с одним знаком: «ниже 25» — это 24,9, то есть вес меньше 24,95 × рост².
            listOf(40.0, 35.0, 30.0, 25.0).forEach { add("ИМТ ниже ${it.toInt()}", (it - 0.05) * h2 - 0.01) }
        }
        if (goal != GoalType.MAINTAIN || startWeightKg > target + 1) {
            list += Milestone("Цель", target, goalDate, reached = goal == GoalType.MAINTAIN)
        }
        return list.sortedByDescending { if (goal == GoalType.GAIN) -it.weightKg else it.weightKg }
    }

    /** Когда прогноз пересекает [kg] сверху вниз. */
    private fun crossing(points: List<DatedValue>, kg: Double): LocalDate? {
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            if (a.value > kg && b.value <= kg) {
                val t = (a.value - kg) / (a.value - b.value)
                return a.date.plusDays((ChronoUnit.DAYS.between(a.date, b.date) * t).roundToLong())
            }
        }
        return null
    }
}
