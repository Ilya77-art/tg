package app.porcia.domain.food

/** Категория для Nutri-Score: у напитков, жиров и сыров — свои таблицы. */
enum class NutriKind { FOOD, CHEESE, RED_MEAT, FAT, BEVERAGE, WATER }

/** Пищевая ценность на 100 г (напитки — на 100 мл). null — нет данных, считаем как 0. */
data class NutriInput(
    val kcal: Double,
    val sugars: Double?,
    val satFat: Double?,
    val fat: Double?,
    val salt: Double?,
    val fiber: Double?,
    val protein: Double?,
    val fruitsVeg: Double?,
    val sweeteners: Boolean = false,
)

data class NutriResult(
    val kind: NutriKind,
    val score: Int,
    val grade: Char,
    val negative: Int,
    val positive: Int,
    /** Баллы по составляющим: энергия, сахара, насыщенные жиры, соль, подсластители; белок, клетчатка, овощи. */
    val parts: Map<String, Int>,
)

/**
 * Nutri-Score в редакции 2023 года (Santé publique France и научный комитет стран Nutri-Score).
 * Плохое — энергия, сахара, насыщенные жиры, соль (у напитков ещё подсластители) — даёт баллы,
 * хорошее — белок, клетчатка, фрукты-овощи-бобовые-орехи — отнимает. Чем меньше итог, тем лучше: A…E.
 */
object NutriScore {

    private val FOOD_ENERGY = doubleArrayOf(335.0, 670.0, 1005.0, 1340.0, 1675.0, 2010.0, 2345.0, 2680.0, 3015.0, 3350.0)
    private val FOOD_SUGARS = doubleArrayOf(3.4, 6.8, 10.0, 14.0, 17.0, 20.0, 24.0, 27.0, 31.0, 34.0, 37.0, 41.0, 44.0, 48.0, 51.0)
    private val SAT_FAT = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0)
    private val SALT = DoubleArray(20) { 0.2 * (it + 1) }
    private val FOOD_PROTEIN = doubleArrayOf(2.4, 4.8, 7.2, 9.6, 12.0, 14.0, 17.0)
    private val FIBER = doubleArrayOf(3.0, 4.1, 5.2, 6.3, 7.4)

    private val FAT_SAT_ENERGY = DoubleArray(10) { 120.0 * (it + 1) }
    private val FAT_SAT_RATIO = doubleArrayOf(10.0, 16.0, 22.0, 28.0, 34.0, 40.0, 46.0, 52.0, 58.0, 64.0)

    private val DRINK_ENERGY = doubleArrayOf(30.0, 90.0, 150.0, 210.0, 240.0, 270.0, 300.0, 330.0, 360.0, 390.0)
    private val DRINK_SUGARS = doubleArrayOf(0.5, 2.0, 3.5, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0)
    private val DRINK_PROTEIN = doubleArrayOf(1.2, 1.5, 1.8, 2.1, 2.4, 2.7, 3.0)

    /** Сколько порогов значение превышает (строго больше). */
    private fun above(v: Double?, t: DoubleArray): Int = v?.let { x -> t.count { x > it } } ?: 0

    /** Порог «не меньше»: доля насыщенных жиров ≥ 64% — 10 баллов. */
    private fun atLeast(v: Double, t: DoubleArray): Int = t.count { v >= it }

    fun compute(n: NutriInput, kind: NutriKind): NutriResult {
        if (kind == NutriKind.WATER) return NutriResult(kind, 0, 'A', 0, 0, emptyMap())
        val kj = n.kcal * 4.184
        val parts = LinkedHashMap<String, Int>()
        when (kind) {
            NutriKind.BEVERAGE -> {
                parts["energy"] = above(kj, DRINK_ENERGY)
                parts["sugars"] = above(n.sugars, DRINK_SUGARS)
                parts["satFat"] = above(n.satFat, SAT_FAT)
                parts["salt"] = above(n.salt, SALT)
                parts["sweeteners"] = if (n.sweeteners) 4 else 0
            }
            NutriKind.FAT -> {
                parts["energy"] = above((n.satFat ?: 0.0) * 37.0, FAT_SAT_ENERGY)
                parts["sugars"] = above(n.sugars, FOOD_SUGARS)
                val fat = n.fat ?: 0.0
                parts["satFat"] = if (fat > 0 && n.satFat != null) atLeast(n.satFat / fat * 100, FAT_SAT_RATIO) else 0
                parts["salt"] = above(n.salt, SALT)
            }
            else -> {
                parts["energy"] = above(kj, FOOD_ENERGY)
                parts["sugars"] = above(n.sugars, FOOD_SUGARS)
                parts["satFat"] = above(n.satFat, SAT_FAT)
                parts["salt"] = above(n.salt, SALT)
            }
        }
        val negative = parts.values.sum()

        val fv = n.fruitsVeg ?: 0.0
        val beverage = kind == NutriKind.BEVERAGE
        parts["fruitsVeg"] = when {
            beverage -> when {
                fv > 80 -> 6
                fv > 60 -> 4
                fv > 40 -> 2
                else -> 0
            }
            fv > 80 -> 5
            fv > 60 -> 2
            fv > 40 -> 1
            else -> 0
        }
        parts["fiber"] = above(n.fiber, FIBER)
        var protein = above(n.protein, if (beverage) DRINK_PROTEIN else FOOD_PROTEIN)
        if (kind == NutriKind.RED_MEAT) protein = protein.coerceAtMost(2)
        // Белок не «отмывает» очень вредный продукт; исключение — сыр.
        val proteinLimit = if (kind == NutriKind.FAT) 7 else 11
        if (!beverage && kind != NutriKind.CHEESE && negative >= proteinLimit) protein = 0
        parts["protein"] = protein
        val positive = parts.getValue("fruitsVeg") + parts.getValue("fiber") + protein
        val score = negative - positive
        return NutriResult(kind, score, grade(score, kind), negative, positive, parts)
    }

    fun grade(score: Int, kind: NutriKind): Char = when (kind) {
        NutriKind.WATER -> 'A'
        NutriKind.BEVERAGE -> when {
            score <= 2 -> 'B'
            score <= 6 -> 'C'
            score <= 9 -> 'D'
            else -> 'E'
        }
        NutriKind.FAT -> when {
            score <= -6 -> 'A'
            score <= 2 -> 'B'
            score <= 10 -> 'C'
            score <= 18 -> 'D'
            else -> 'E'
        }
        else -> when {
            score <= 0 -> 'A'
            score <= 2 -> 'B'
            score <= 10 -> 'C'
            score <= 18 -> 'D'
            else -> 'E'
        }
    }
}
