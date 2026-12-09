package app.porcia.domain.food

/**
 * Свой рецепт: из чего сварено, сколько весит готовое блюдо и на сколько порций делится.
 *
 * При варке вода уходит (жаркое, запеканка) или впитывается (гречка, макароны), поэтому калорийность
 * 100 г готового блюда считается от его веса после готовки, а не от суммы сырых продуктов. Не взвесили —
 * берётся сумма ингредиентов (так честнее, чем гадать, и об этом говорится в интерфейсе).
 */
data class Recipe(
    val ingredients: List<Ingredient>,
    /** Вес готового блюда, г; null — не взвешивали. */
    val cookedGrams: Double? = null,
    val portions: Int = 1,
) {
    data class Ingredient(
        val name: String,
        val grams: Double,
        val kcal100: Double,
        val protein100: Double,
        val fat100: Double,
        val carbs100: Double,
        /** Откуда взят: id блюда справочника или своего продукта — чтобы при правке найти его снова. */
        val ref: String? = null,
    ) {
        val kcal: Double get() = kcal100 * grams / 100.0
        val protein: Double get() = protein100 * grams / 100.0
        val fat: Double get() = fat100 * grams / 100.0
        val carbs: Double get() = carbs100 * grams / 100.0
    }

    val rawGrams: Double get() = ingredients.sumOf { it.grams.coerceAtLeast(0.0) }
    val kcal: Double get() = ingredients.sumOf { it.kcal }
    val protein: Double get() = ingredients.sumOf { it.protein }
    val fat: Double get() = ingredients.sumOf { it.fat }
    val carbs: Double get() = ingredients.sumOf { it.carbs }

    /** Сколько вышло готового блюда: взвешенное, а без веса — сумма ингредиентов. */
    val yieldGrams: Double get() = cookedGrams?.takeIf { it > 0 } ?: rawGrams

    val portionCount: Int get() = portions.coerceIn(1, MAX_PORTIONS)
    val portionGrams: Double get() = if (yieldGrams > 0) yieldGrams / portionCount else 0.0

    private fun per100(total: Double) = if (yieldGrams > 0) total / yieldGrams * 100.0 else 0.0
    val kcal100: Double get() = per100(kcal)
    val protein100: Double get() = per100(protein)
    val fat100: Double get() = per100(fat)
    val carbs100: Double get() = per100(carbs)

    /** Готовое заметно легче сырого — ушла вода; тяжелее — впиталась. Отношение готового к сырому. */
    val cookFactor: Double? get() = cookedGrams?.takeIf { it > 0 && rawGrams > 0 }?.let { it / rawGrams }

    val isEmpty: Boolean get() = ingredients.none { it.grams > 0 }

    /**
     * Строкой для базы: первая строка — версия, вес готового и порции; дальше по ингредиенту на строку,
     * поля через табуляцию. Табуляции и переводы строк в названиях заменяются пробелом.
     */
    fun encode(): String = buildString {
        append(VERSION).append('\t').append(cookedGrams?.let(::num) ?: "-").append('\t').append(portionCount)
        ingredients.forEach { i ->
            append('\n')
            append(clean(i.name)).append('\t')
            append(num(i.grams)).append('\t')
            append(num(i.kcal100)).append('\t')
            append(num(i.protein100)).append('\t')
            append(num(i.fat100)).append('\t')
            append(num(i.carbs100)).append('\t')
            append(i.ref?.let(::clean).orEmpty())
        }
    }

    companion object {
        const val MAX_PORTIONS = 40
        private const val VERSION = "r1"

        fun decode(text: String?): Recipe? {
            if (text.isNullOrBlank()) return null
            val lines = text.split('\n')
            val head = lines.first().split('\t')
            if (head.firstOrNull() != VERSION) return null
            val cooked = head.getOrNull(1)?.toDoubleOrNull()
            val portions = head.getOrNull(2)?.toIntOrNull() ?: 1
            val items = lines.drop(1).mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 6) return@mapNotNull null
                Ingredient(
                    name = f[0],
                    grams = f[1].toDoubleOrNull() ?: return@mapNotNull null,
                    kcal100 = f[2].toDoubleOrNull() ?: 0.0,
                    protein100 = f[3].toDoubleOrNull() ?: 0.0,
                    fat100 = f[4].toDoubleOrNull() ?: 0.0,
                    carbs100 = f[5].toDoubleOrNull() ?: 0.0,
                    ref = f.getOrNull(6)?.takeIf { it.isNotBlank() },
                )
            }
            return Recipe(items, cooked, portions)
        }

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

        private fun num(v: Double): String =
            if (v == Math.rint(v)) v.toLong().toString() else "%.2f".format(java.util.Locale.ROOT, v).trimEnd('0').trimEnd('.')
    }
}
