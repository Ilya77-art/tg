package app.porcia.domain.food

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Насколько примерны цифры записи — доля ± от калорий. Цифры с этикетки и свои — точные, блюдо
 * по среднему рецепту — ±15%, общая категория («Суп») — ±30%, фото — ещё и порция на глаз.
 * Число с заметным разбросом показывается с «≈» и округляется: «≈ 320 ккал», а не «317 ккал».
 */
object Spread {
    const val EXACT = 0.0
    const val DISH = 0.15
    const val GENERIC = 0.3

    /** Порция на глаз по фото — около ±20% даже у знакомого блюда. */
    private const val PORTION = 0.2

    /** С какого разброса число помечается «≈». */
    const val MARK = 0.1

    /** Справочник: большая база (USDA, BLS) — измерения, подобранные блюда — средние рецепты. */
    fun of(food: CatalogFood): Double = when {
        food.isGeneric -> GENERIC
        food.fromDatabase -> EXACT
        else -> DISH
    }

    /** По фото: не знаем точно ни рецепт, ни порцию — разбросы складываются как независимые. */
    fun photo(food: CatalogFood): Double = combine(of(food), PORTION)

    /** По медиане похожих продуктов: половина межквартильного размаха, в пределах 10–40%. */
    fun ofGuess(iqrToMedian: Double): Double = (iqrToMedian / 2).coerceIn(0.1, 0.4)

    fun combine(a: Double, b: Double): Double = sqrt(a * a + b * b)

    fun isApprox(spread: Double): Boolean = spread >= MARK

    /** Примерное число без ложной точности: до 100 — шагом 5, дальше — шагом 10. */
    fun round(value: Double): Int {
        val step = if (value < 100) 5 else 10
        return (value / step).roundToInt() * step
    }

    /**
     * Сколько на самом деле, вероятно, съедено: сумма ± корень из суммы квадратов разбросов —
     * ошибки разных блюд не складываются целиком, где-то больше, где-то меньше.
     * null — разброс меньше [minKcal], и диапазон показывать незачем.
     */
    fun range(items: List<Pair<Double, Double>>, minKcal: Double = 25.0): IntRange? {
        val sum = items.sumOf { it.first }
        val sigma = sqrt(items.sumOf { (k, s) -> (k * s) * (k * s) })
        if (sigma < minKcal) return null
        val lo = round((sum - sigma).coerceAtLeast(0.0))
        val hi = round(sum + sigma)
        return lo..hi
    }

    /** Относительный разброс суммы: для заголовка приёма «≈ 410 ккал». */
    fun ofSum(items: List<Pair<Double, Double>>): Double {
        val sum = items.sumOf { it.first }
        if (sum <= 0) return 0.0
        return sqrt(items.sumOf { (k, s) -> (k * s) * (k * s) }) / sum
    }
}
