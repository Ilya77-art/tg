package app.porcia.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class DatedValue(val date: LocalDate, val value: Double)

data class WeightTrend(
    /** Скользящее среднее за 7 дней — сглаживает колебания воды. */
    val smoothed: List<DatedValue>,
    /** Скорость изменения, кг в неделю (минус — снижение). */
    val kgPerWeek: Double?,
)

object ProgressMath {

    fun movingAverage(points: List<DatedValue>, windowDays: Long = 7): List<DatedValue> {
        val sorted = points.sortedBy { it.date }
        return sorted.map { p ->
            val from = p.date.minusDays(windowDays - 1)
            val window = sorted.filter { !it.date.isBefore(from) && !it.date.isAfter(p.date) }
            DatedValue(p.date, window.sumOf { it.value } / window.size)
        }
    }

    /** Наклон линейной регрессии по последним [days] дням, кг/неделю. */
    fun slopePerWeek(points: List<DatedValue>, days: Long = 28): Double? {
        if (points.size < 2) return null
        val last = points.maxOf { it.date }
        val recent = points.filter { ChronoUnit.DAYS.between(it.date, last) < days }
        if (recent.size < 2) return null
        val first = recent.minOf { it.date }
        val xs = recent.map { ChronoUnit.DAYS.between(first, it.date).toDouble() }
        val ys = recent.map { it.value }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        if (sxx == 0.0) return null
        val sxy = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) }
        return sxy / sxx * 7.0
    }

    fun trend(points: List<DatedValue>): WeightTrend =
        WeightTrend(movingAverage(points), slopePerWeek(points))

    /** Прогноз даты достижения цели по текущей скорости. null — если движение не к цели. */
    fun forecast(current: Double, target: Double, kgPerWeek: Double?, today: LocalDate): LocalDate? {
        if (kgPerWeek == null || kgPerWeek == 0.0) return null
        val remaining = target - current
        if (remaining == 0.0) return today
        if (remaining * kgPerWeek < 0) return null
        val weeks = remaining / kgPerWeek
        if (weeks > 520) return null
        return today.plusDays((weeks * 7).toLong())
    }
}
