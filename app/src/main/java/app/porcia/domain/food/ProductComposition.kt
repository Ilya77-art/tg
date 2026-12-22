package app.porcia.domain.food

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Состав продукта и всё, что о нём известно сверх пищевой ценности: из Open Food Facts
 * или введённое человеком. Хранится в продукте строкой JSON ([encode]).
 *
 * Метки — как в Open Food Facts («en:milk», «en:palm-oil»): они одинаковы на любом языке.
 */
@Serializable
data class ProductComposition(
    /** Текст состава с упаковки (русский, если есть). */
    val ingredients: String? = null,
    /** Коды добавок («e250»). */
    val additives: List<String> = emptyList(),
    /** Группа обработки NOVA, 1–4. */
    val nova: Int? = null,
    /** Что сделало продукт ультраобработанным (NOVA 4): метки добавок и ингредиентов. */
    val novaMarkers: List<String> = emptyList(),
    val nutriScore: String? = null,
    val nutriScoreValue: Int? = null,
    val allergens: List<String> = emptyList(),
    val traces: List<String> = emptyList(),
    /** «en:palm-oil», «en:vegan», «en:non-vegetarian»… */
    val analysis: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val ingredientTags: List<String> = emptyList(),
    /** Доля фруктов, овощей, бобовых и орехов, %. */
    val fruitsVeg: Double? = null,
    val transFat: Double? = null,
    val labels: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = ingredients.isNullOrBlank() && additives.isEmpty() && nova == null && nutriScore == null &&
            allergens.isEmpty() && traces.isEmpty() && categories.isEmpty() && ingredientTags.isEmpty()

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }

        fun decode(s: String?): ProductComposition? =
            s?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }

        /** Аллергены ЕС (14 групп) по-русски. */
        fun allergenTitle(tag: String): String = when (tag.removePrefix("en:")) {
            "gluten" -> "Глютен"
            "milk" -> "Молоко"
            "eggs" -> "Яйца"
            "nuts" -> "Орехи"
            "peanuts" -> "Арахис"
            "soybeans" -> "Соя"
            "sesame-seeds" -> "Кунжут"
            "mustard" -> "Горчица"
            "celery" -> "Сельдерей"
            "fish" -> "Рыба"
            "crustaceans" -> "Ракообразные"
            "molluscs" -> "Моллюски"
            "lupin" -> "Люпин"
            "sulphur-dioxide-and-sulphites" -> "Сульфиты"
            else -> tag.removePrefix("en:").removePrefix("ru:").replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
    }
}
