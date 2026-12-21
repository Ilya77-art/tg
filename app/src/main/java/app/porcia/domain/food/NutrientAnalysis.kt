package app.porcia.domain.food

/** Запись дневника для отчёта: день, калории и нутриенты записи (null — состав неизвестен). */
data class NutrientIntake(val epochDay: Long, val kcal: Double, val micros: String?)

/**
 * Строка отчёта. [value] — в среднем за день с записями; [coverage] — доля калорий, для которых этот
 * нутриент известен: если она мала, сумма занижена, и оценку не ставим.
 */
data class NutrientLine(
    val norm: NutrientNorm,
    val value: Double,
    val coverage: Double,
    val status: NutrientStatus,
    val knownEntries: Int = 0,
    val totalEntries: Int = 0,
    val weightedByCalories: Boolean = true,
) {
    val nutrient: Nutrient get() = norm.nutrient

    /** Доля нормы (для AIM) или предела (для LIMIT); null — нормы нет. */
    val fraction: Double? get() = norm.amount?.takeIf { it > 0 }?.let { value / it }

    val enoughData: Boolean get() = coverage >= NutrientAnalysis.MIN_COVERAGE
}

data class NutrientReport(
    val loggedDays: Int,
    val totalKcal: Double,
    val coveredKcal: Double,
    val lines: List<NutrientLine>,
) {
    /** Доля калорий, у которых известен хоть какой-то состав. */
    val coverage: Double get() = if (totalKcal > 0) coveredKcal / totalKcal else 0.0

    /** Чего не хватает: сначала самые далёкие от нормы. */
    val gaps: List<NutrientLine>
        get() = lines.filter { it.status == NutrientStatus.LOW }.sortedBy { it.fraction ?: 1.0 }

    /** Чего больше нормы или безопасного предела. */
    val excess: List<NutrientLine>
        get() = lines.filter { it.status == NutrientStatus.OVER || it.status == NutrientStatus.ABOVE_UPPER }

    fun line(n: Nutrient): NutrientLine? = lines.firstOrNull { it.nutrient == n }

    val isEmpty: Boolean get() = loggedDays == 0
}

/**
 * Сводка витаминов, минералов, жирных кислот и кофеина за период: суммы по записям, средний день
 * (только дни с записями — пустой день не должен «съедать» витамины) и сравнение с нормами.
 */
object NutrientAnalysis {
    /** Ниже этой доли калорий с известным составом оценку не ставим: сумма заведомо занижена. */
    const val MIN_COVERAGE = 0.5

    fun report(entries: List<NutrientIntake>, norms: List<NutrientNorm>): NutrientReport {
        val days = entries.map { it.epochDay }.distinct().size
        if (days == 0) return NutrientReport(0, 0.0, 0.0, norms.map { NutrientLine(it, 0.0, 0.0, NutrientStatus.NONE) })
        val totalKcal = entries.sumOf { it.kcal.coerceAtLeast(0.0) }
        val decoded = entries.map { it to Nutrients.decode(it.micros) }
        val coveredKcal = decoded.filter { !it.second.isEmpty }.sumOf { it.first.kcal.coerceAtLeast(0.0) }
        val lines = norms.map { norm ->
            val n = norm.nutrient
            var sum = 0.0
            var known = 0.0
            var count = 0
            for ((e, micros) in decoded) {
                val v = micros[n] ?: continue
                count++
                sum += v
                known += e.kcal.coerceAtLeast(0.0)
            }
            // Нулевой кофе, вода и другие некалорийные записи тоже могут содержать нутриенты.
            val byCalories = totalKcal > 0 && n.group != NutrientGroup.OTHER
            val coverage = if (byCalories) known / totalKcal else count.toDouble() / entries.size
            val value = sum / days
            // Даже по неполным данным уже может быть виден выход за верхнюю границу.
            val status = NutrientNorms.status(norm, value).takeIf {
                count > 0 && (coverage >= MIN_COVERAGE || it == NutrientStatus.OVER || it == NutrientStatus.ABOVE_UPPER)
            } ?: NutrientStatus.NONE
            NutrientLine(norm, value, coverage, status, count, entries.size, byCalories)
        }
        return NutrientReport(days, totalKcal, coveredKcal, lines)
    }
}
