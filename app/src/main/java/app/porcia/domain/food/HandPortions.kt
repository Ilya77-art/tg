package app.porcia.domain.food

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Порция без весов — меркой собственной руки (метод «ладони»): в гостях, в кафе, в дороге.
 *
 * Рука — мерка объёма: ладонь (размером и толщиной с ладонь) ≈ 105 мл, кулак ≈ 240 мл (стакан),
 * горсть (ладонь лодочкой) ≈ 120 мл, большой палец ≈ 15 мл (столовая ложка). Граммы = объём ×
 * насыпная плотность продукта: кулак варёного риса весит вдвое больше кулака салатных листьев.
 * Рука растёт с ростом человека: объём — примерно как куб роста относительно 170 см.
 *
 * Это оценка: точнее весов она не станет, но лучше, чем «на глаз» без мерки.
 */
object HandPortions {

    enum class Hand(val title: String, val ml: Double, val hint: String) {
        PALM("Ладонь", 105.0, "кусок размером и толщиной с ладонь, без пальцев"),
        FIST("Кулак", 240.0, "объём сжатого кулака"),
        CUPPED("Горсть", 120.0, "сколько помещается в ладонь лодочкой"),
        THUMB("Большой палец", 15.0, "с большой палец целиком"),
    }

    /** Мерка руки для роста [heightCm]: 1 — рука человека ростом 170 см. */
    fun scale(heightCm: Double?): Double {
        val h = heightCm?.takeIf { it in 120.0..230.0 } ?: 170.0
        return (h / 170.0).pow(3).coerceIn(0.7, 1.4)
    }

    /** Сколько граммов в одной мерке [hand] этого продукта; округлено до 5 г (до 1 г, если меньше 20). */
    fun grams(hand: Hand, density: Double, scale: Double = 1.0): Double {
        val g = hand.ml * density * scale
        return if (g < 20) g.roundToInt().coerceAtLeast(1).toDouble() else ((g / 5).roundToInt() * 5).toDouble()
    }

    /** Какие мерки подходят продукту — в порядке естественности, с граммами. */
    fun suggest(name: String, kcal100: Double, protein100: Double, fat100: Double, carbs100: Double, scale: Double = 1.0): List<Pair<Hand, Double>> {
        val kind = kind(name, kcal100, protein100, fat100, carbs100)
        return kind.hands.map { it to grams(it, kind.density, scale) }
    }

    /** Тип продукта по названию и составу: от него — плотность и какой рукой его удобно мерить. */
    enum class Kind(val density: Double, val hands: List<Hand>) {
        FAT(0.93, listOf(Hand.THUMB)),
        NUTS(0.5, listOf(Hand.CUPPED, Hand.THUMB)),
        SWEETS(0.6, listOf(Hand.THUMB, Hand.CUPPED)),
        BREAD(0.35, listOf(Hand.PALM, Hand.FIST)),
        CHEESE(1.05, listOf(Hand.THUMB, Hand.PALM)),
        PROTEIN(1.05, listOf(Hand.PALM, Hand.FIST)),
        LEAFY(0.25, listOf(Hand.FIST, Hand.CUPPED)),
        PRODUCE(0.6, listOf(Hand.FIST, Hand.CUPPED)),
        BERRIES(0.6, listOf(Hand.CUPPED, Hand.FIST)),
        COOKED(0.8, listOf(Hand.FIST, Hand.CUPPED)),
        LIQUID(1.0, listOf(Hand.FIST)),
        FLAKES(0.3, listOf(Hand.FIST, Hand.CUPPED)),
        DRY(0.55, listOf(Hand.CUPPED, Hand.FIST)),
        OTHER(0.85, listOf(Hand.FIST, Hand.PALM, Hand.CUPPED)),
    }

    fun kind(name: String, kcal100: Double, protein100: Double, fat100: Double, carbs100: Double): Kind {
        val n = name.lowercase()
        fun has(vararg words: String) = words.any { it in n }
        return when {
            fat100 >= 60 || has("масло растительное", "оливковое масло", "подсолнечное масло", "сливочное масло", "майонез") -> Kind.FAT
            has("орех", "миндал", "кешью", "фисташ", "фундук", "арахис", "семечк", "семена", "кунжут") -> Kind.NUTS
            has("сыр") && !has("сырник", "творожн", "сырок") && protein100 >= 15 && fat100 >= 15 -> Kind.CHEESE
            has("шоколад", "конфет", "печень", "вафл", "мармелад", "зефир", "пастил") -> Kind.SWEETS
            has("хлеб", "батон", "булк", "лаваш", "багет", "лепёшк", "лепешк") -> Kind.BREAD
            has("суп", "борщ", "щи", "бульон", "сок", "молоко", "кефир", "ряженк", "напит", "компот", "морс", "чай", "кофе", "смузи", "окрошк", "уха", "солянк") -> Kind.LIQUID
            has("салат лист", "листья салата", "шпинат", "руккол", "айсберг", "романо", "щавел", "зелень") -> Kind.LEAFY
            has("ягод", "клубник", "черник", "малин", "голубик", "смородин", "вишн", "черешн", "брусник", "клюкв", "виноград") -> Kind.BERRIES
            has("хлопь", "мюсли", "гранол", "чипс", "попкорн", "воздушн") -> Kind.FLAKES
            protein100 >= 15 && carbs100 < 10 -> Kind.PROTEIN
            kcal100 < 70 && fat100 < 3 && carbs100 < 15 -> Kind.PRODUCE
            kcal100 >= 330 && fat100 < 30 -> Kind.DRY
            carbs100 in 12.0..40.0 && kcal100 in 70.0..230.0 -> Kind.COOKED
            else -> Kind.OTHER
        }
    }
}
