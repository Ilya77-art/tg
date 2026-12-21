package app.porcia.domain.food

import kotlin.math.abs
import kotlin.math.max

/** Что лучше в строке сравнения: меньше (сахар, соль, вредность), больше (белок, клетчатка) или ни то ни другое. */
enum class Better { LESS, MORE, NEUTRAL }

/** Одна сторона сравнения: цифры на 100 г, нутриенты, оценка вредности (если есть) и порция. */
data class CompareSide(
    val name: String,
    val kcal100: Double,
    val protein100: Double,
    val fat100: Double,
    val carbs100: Double,
    val micros: Nutrients = Nutrients.EMPTY,
    /** Вредность 1–100; null — не считали (свой рецепт). */
    val harm: Int? = null,
    val servingGrams: Double? = null,
) {
    val portion: Double get() = servingGrams?.takeIf { it > 0 } ?: 100.0
}

enum class CompareMetric(val title: String, val unit: String, val better: Better, val perGrams: Boolean = true) {
    KCAL("Калории", "ккал", Better.NEUTRAL),
    PROTEIN("Белки", "г", Better.MORE),
    FAT("Жиры", "г", Better.NEUTRAL),
    SAT_FAT("в т. ч. насыщенные", "г", Better.LESS),
    CARBS("Углеводы", "г", Better.NEUTRAL),
    SUGARS("в т. ч. сахара", "г", Better.LESS),
    FIBER("Клетчатка", "г", Better.MORE),
    SALT("Соль", "г", Better.LESS),
    HARM("Балл за состав", "из 100", Better.LESS, perGrams = false),
}

/** Строка сравнения: значения двух сторон и кто выигрывает (0 — первая, 1 — вторая, null — ничья). */
data class CompareRow(val metric: CompareMetric, val a: Double, val b: Double, val winner: Int?) {
    val max: Double get() = max(a, b)
}

/** Сравнение двух продуктов: строки, короткий вывод и цена белка. */
object ProductCompare {

    /** Разница меньше этой доли — считаем, что одинаково. */
    private const val TIE = 0.08

    private fun CompareSide.value(m: CompareMetric): Double? = when (m) {
        CompareMetric.KCAL -> kcal100
        CompareMetric.PROTEIN -> protein100
        CompareMetric.FAT -> fat100
        CompareMetric.CARBS -> carbs100
        CompareMetric.SAT_FAT -> micros[Nutrient.SAT_FAT]
        CompareMetric.SUGARS -> micros[Nutrient.SUGARS]
        CompareMetric.FIBER -> micros[Nutrient.FIBER]
        CompareMetric.SALT -> micros[Nutrient.SODIUM]?.let { it * LabelParser.SALT_PER_SODIUM / 1000.0 }
        CompareMetric.HARM -> harm?.toDouble()
    }

    /**
     * Строки для показа. [perPortion] — пересчитать на порцию каждого продукта (вредность не пересчитывается).
     * Строка есть, только если цифра известна у обоих: «нет данных» против числа ничего не сравнивает.
     */
    fun rows(a: CompareSide, b: CompareSide, perPortion: Boolean = false): List<CompareRow> =
        CompareMetric.entries.mapNotNull { m ->
            val va = a.value(m) ?: return@mapNotNull null
            val vb = b.value(m) ?: return@mapNotNull null
            val fa = if (perPortion && m.perGrams) a.portion / 100.0 else 1.0
            val fb = if (perPortion && m.perGrams) b.portion / 100.0 else 1.0
            val x = va * fa
            val y = vb * fb
            CompareRow(m, x, y, winner(m, x, y))
        }

    private fun winner(m: CompareMetric, a: Double, b: Double): Int? {
        if (m.better == Better.NEUTRAL) return null
        val top = max(abs(a), abs(b))
        // Почти ноль у обоих или разница в пределах погрешности этикетки — ничья.
        val floor = if (m == CompareMetric.HARM) 3.0 else 0.3
        if (abs(a - b) < floor || top == 0.0 || abs(a - b) / top < TIE) return null
        val aWins = if (m.better == Better.LESS) a < b else a > b
        return if (aWins) 0 else 1
    }

    /** Короткий вывод на 100 г: до трёх фраз о самом заметном. */
    fun verdict(a: CompareSide, b: CompareSide): List<String> {
        val rows = rows(a, b).associateBy { it.metric }
        val out = mutableListOf<String>()
        val na = "«${a.name}»"
        val nb = "«${b.name}»"
        fun name(i: Int) = if (i == 0) na else nb

        rows[CompareMetric.HARM]?.let { r ->
            if (r.winner != null && abs(r.a - r.b) >= 10) {
                val (w, l) = if (r.winner == 0) r.a to r.b else r.b to r.a
                out += "${name(r.winner)} имеет меньший балл за состав — ${w.toInt()} против ${l.toInt()}."
            }
        }
        rows[CompareMetric.PROTEIN]?.let { r ->
            val hi = max(r.a, r.b)
            val lo = minOf(r.a, r.b)
            if (r.winner != null && hi >= 3) {
                out += if (lo >= 0.5 && hi / lo >= 1.5) {
                    "Белка больше в ${name(r.winner)} — в ${fmtTimes(hi / lo)}."
                } else {
                    "Белка больше в ${name(r.winner)}: ${fmtG(hi)} г против ${fmtG(lo)} г."
                }
            }
        }
        rows[CompareMetric.KCAL]?.let { r ->
            val diff = abs(r.a - r.b)
            if (diff >= 20 && diff / max(r.a, r.b) >= 0.15) {
                out += "${name(if (r.a < r.b) 0 else 1)} легче на ${diff.toInt()} ккал на 100 г."
            }
        }
        rows[CompareMetric.SUGARS]?.let { r ->
            if (r.winner != null && abs(r.a - r.b) >= 3) {
                val (w, l) = if (r.winner == 0) r.a to r.b else r.b to r.a
                out += "Сахара меньше в ${name(r.winner)}: ${fmtG(w)} г против ${fmtG(l)} г."
            }
        }
        rows[CompareMetric.SALT]?.let { r ->
            if (r.winner != null && abs(r.a - r.b) >= 0.5) {
                out += "Соли меньше в ${name(r.winner)}."
            }
        }
        return out.take(3).ifEmpty { listOf("По главным цифрам продукты почти одинаковые — выбирайте по вкусу и цене.") }
    }

    /**
     * Сколько стоят 100 г белка: цена упаковки [price] за [packGrams] г при [protein100] г белка на 100 г.
     * Белка меньше 1 г на 100 г — источником белка продукт не считается, null.
     */
    fun pricePer100Protein(price: Double, packGrams: Double, protein100: Double): Double? {
        if (price <= 0 || packGrams <= 0 || protein100 < 1) return null
        return price / (packGrams * protein100 / 100.0) * 100.0
    }

    /** Цена 100 г продукта. */
    fun pricePer100g(price: Double, packGrams: Double): Double? =
        if (price > 0 && packGrams > 0) price / packGrams * 100.0 else null

    private fun fmtG(v: Double): String =
        if (v >= 10) v.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, v).replace('.', ',').removeSuffix(",0")

    private fun fmtTimes(v: Double): String {
        val r = Math.round(v * 10) / 10.0
        if (r == Math.rint(r)) {
            val n = r.toInt()
            return "$n " + if (n % 10 in 2..4 && n % 100 !in 12..14) "раза" else "раз"
        }
        return r.toString().replace('.', ',') + " раза"
    }
}
