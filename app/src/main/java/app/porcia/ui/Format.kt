package app.porcia.ui

import app.porcia.domain.food.Spread
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

val RU: Locale = Locale.forLanguageTag("ru-RU")

private val symbols = DecimalFormatSymbols(RU).apply {
    groupingSeparator = ' '
    decimalSeparator = ','
}
private val intFmt = DecimalFormat("#,##0", symbols)
private val oneFmt = DecimalFormat("#,##0.#", symbols)

fun fmtInt(v: Number): String = intFmt.format(v.toDouble().roundToInt())
fun fmt1(v: Double): String = oneFmt.format(v)
fun fmtKcal(v: Number): String = "${fmtInt(v)} ккал"

/** Число с разбросом ([Spread]): примерное — с «≈» и без ложной точности («≈ 320»), точное — как есть. */
fun fmtApprox(v: Double, spread: Double): String =
    if (Spread.isApprox(spread)) "≈\u202F${fmtInt(Spread.round(v))}" else fmtInt(v)
fun fmtKg(v: Double): String = "${fmt1(v)} кг"
fun fmtSigned(v: Double, unit: String): String {
    val sign = when {
        v > 0.05 -> "+"
        v < -0.05 -> "−"
        else -> ""
    }
    return "$sign${fmt1(abs(v))} $unit"
}

private val dayMonth = DateTimeFormatter.ofPattern("d MMMM", RU)
private val dayMonthShort = DateTimeFormatter.ofPattern("d MMM", RU)
private val full = DateTimeFormatter.ofPattern("d MMMM yyyy", RU)

/** Час, с которого начинается новый день дневника: ужин в 00:30 — ещё вчерашний. */
const val DAY_START_HOUR = 4

/** «Сегодня» дневника: до 04:00 — ещё вчерашняя дата. */
fun diaryToday(now: LocalDateTime = LocalDateTime.now()): LocalDate =
    if (now.hour < DAY_START_HOUR) now.toLocalDate().minusDays(1) else now.toLocalDate()

/** С 00:00 до 04:00: календарный день сменился, а день дневника — ещё нет. */
fun isAfterMidnight(now: LocalTime = LocalTime.now()): Boolean = now.hour < DAY_START_HOUR

fun fmtDay(date: LocalDate, today: LocalDate = diaryToday()): String = when (date) {
    today -> "Сегодня"
    today.minusDays(1) -> "Вчера"
    today.plusDays(1) -> "Завтра"
    else -> date.format(dayMonth)
}

fun fmtDate(date: LocalDate): String =
    if (date.year == diaryToday().year) date.format(dayMonth) else date.format(full)

fun fmtShortDate(date: LocalDate): String = date.format(dayMonthShort).trimEnd('.')

/** Разбор числа, введённого с запятой или точкой. */
fun parseNumber(s: String): Double? = s.trim().replace(',', '.').replace(" ", "").toDoubleOrNull()

/** Склонение: plural(5, "неделя", "недели", "недель"). */
fun plural(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10
    val m100 = n % 100
    return when {
        m10 == 1 && m100 != 11 -> one
        m10 in 2..4 && m100 !in 12..14 -> few
        else -> many
    }
}
