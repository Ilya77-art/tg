package app.porcia.domain.food

import kotlin.math.roundToInt

/** Блюдо справочника: пищевая ценность на 100 г и типичная порция. */
data class CatalogFood(
    val id: String,
    val name: String,
    val kcal100: Double,
    val protein100: Double,
    val fat100: Double,
    val carbs100: Double,
    val portionGrams: Double,
    /** Классы моделей: «f:Borscht» (AIY food), «i:banana» (ImageNet). */
    val labels: List<String>,
    val keywords: String,
) {
    /** Общая категория («Суп», «Мясное блюдо»), а не конкретное блюдо. */
    val isGeneric: Boolean get() = id.startsWith(GENERIC_PREFIX)

    fun kcal(grams: Double) = kcal100 * grams / 100
    fun protein(grams: Double) = protein100 * grams / 100
    fun fat(grams: Double) = fat100 * grams / 100
    fun carbs(grams: Double) = carbs100 * grams / 100

    companion object {
        const val GENERIC_PREFIX = "gen_"
    }
}

/**
 * Справочник блюд из `assets/foods.tsv`: для распознавания по фото (метки моделей → блюдо)
 * и для поиска без интернета.
 */
class FoodCatalog(val foods: List<CatalogFood>) {

    private val byId = foods.associateBy { it.id }
    private val byLabel: Map<String, CatalogFood> = buildMap {
        foods.forEach { f -> f.labels.forEach { putIfAbsent(it, f) } }
    }

    operator fun get(id: String): CatalogFood? = byId[id]

    /** Блюдо по метке модели, например «f:Borscht» или «i:banana». */
    fun forLabel(key: String): CatalogFood? = byLabel[key]

    /**
     * Поиск по названию и синонимам: все слова запроса должны встречаться (по началу слова).
     * Конкретные блюда — выше общих категорий, совпадение в начале названия — выше остальных.
     */
    fun search(query: String, limit: Int = 30): List<CatalogFood> {
        val tokens = normalize(query).split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        return foods.asSequence()
            .map { f -> f to normalize(f.name + " " + f.keywords) }
            .filter { (_, text) -> tokens.all { t -> text.startsWith(t) || text.contains(" $t") } }
            .sortedWith(
                compareBy<Pair<CatalogFood, String>> { it.first.isGeneric }
                    .thenBy { !normalize(it.first.name).startsWith(tokens.first()) }
                    .thenBy { it.first.name.length },
            )
            .map { it.first }
            .take(limit)
            .toList()
    }

    companion object {
        fun parse(tsv: String): FoodCatalog {
            val foods = tsv.lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { line ->
                    val c = line.split('\t')
                    require(c.size >= 7) { "Мало колонок: $line" }
                    CatalogFood(
                        id = c[0].trim(),
                        name = c[1].trim(),
                        kcal100 = c[2].trim().toDouble(),
                        protein100 = c[3].trim().toDouble(),
                        fat100 = c[4].trim().toDouble(),
                        carbs100 = c[5].trim().toDouble(),
                        portionGrams = c[6].trim().toDouble(),
                        labels = c.getOrNull(7).orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() },
                        keywords = c.getOrNull(8).orEmpty().trim(),
                    )
                }
                .toList()
            return FoodCatalog(foods)
        }

        fun normalize(s: String) = s.lowercase().replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
}

/** Округление граммов порции до «человеческих» значений: 5 г до 100 г, дальше 10 г. */
fun roundPortion(grams: Double): Double {
    val step = if (grams < 100) 5.0 else 10.0
    return ((grams / step).roundToInt() * step).coerceAtLeast(step)
}
