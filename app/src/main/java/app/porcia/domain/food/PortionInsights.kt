package app.porcia.domain.food

/** Дневник ещё не изменён. Итог после порции показываем только по заполненным строкам. */
data class PortionLine(val nutrient: Nutrient, val portion: Double, val day: NutrientLine?) {
    val reference get() = day?.norm?.amount?.takeIf { it > 0.0 }
    val share get() = reference?.let { portion / it }
    val limiting get() = day?.norm?.kind == NormKind.LIMIT
    val hasEntries get() = (day?.totalEntries ?: 0) > 0
    val fullDay get() = day != null && day.knownEntries == day.totalEntries
    val projected get() = if (fullDay) day!!.value + portion else null
}

fun portionLines(micros: Nutrients, grams: Double?, report: NutrientReport?, focus: Nutrient?): List<PortionLine> {
    if (grams == null || grams !in 0.1..10000.0) return emptyList()
    val values = micros.scaled(grams / 100)
    val all = values.keys.mapNotNull { n ->
        values[n]?.takeIf { it >= 0.0 && it.isFinite() }?.let { PortionLine(n,it,report?.line(n)) }
    }.sortedWith(compareByDescending<PortionLine> { it.share ?: 0.0 }
        .thenByDescending { it.portion > 0.0 }.thenBy { it.nutrient.ordinal })
    val priority = listOfNotNull(
        all.firstOrNull { it.nutrient == focus },
        all.firstOrNull { it.day?.norm?.kind == NormKind.AIM && it.portion > 0.0 },
        all.firstOrNull { it.limiting && it.portion > 0.0 },
    )
    return (priority + all).distinctBy { it.nutrient }
}
