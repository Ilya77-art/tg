package app.porcia.domain.food

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToInt

/**
 * Рецепт со страницы сайта. Почти все кулинарные сайты кладут в страницу разметку schema.org Recipe
 * (для поисковиков): название, число порций и строки ингредиентов. Её и читаем; нет её —
 * пробуем микроразметку `itemprop="recipeIngredient"`.
 */
object RecipePage {

    data class Page(val title: String?, val servings: Int?, val ingredients: List<String>)

    /** Строка ингредиента: что, сколько граммов (null — «по вкусу» или не понять) и как было написано. */
    data class Line(val text: String, val name: String, val grams: Double?, val pieces: Double? = null, val optional: Boolean = false)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(html: String): Page? = fromJsonLd(html) ?: fromMicrodata(html)

    private fun fromJsonLd(html: String): Page? {
        for (m in LD_JSON.findAll(html)) {
            val text = m.groupValues[1].trim().removePrefix("<!--").removeSuffix("-->").trim()
            val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: continue
            val recipe = findRecipe(root) ?: continue
            val ingredients = (recipe["recipeIngredient"] ?: recipe["ingredients"]).strings().map(::clean).filter { it.isNotBlank() }
            if (ingredients.isEmpty()) continue
            return Page(recipe["name"].strings().firstOrNull()?.let(::clean), servings(recipe["recipeYield"]), ingredients)
        }
        return null
    }

    private fun findRecipe(e: JsonElement): JsonObject? = when (e) {
        is JsonObject -> {
            val type = e["@type"].strings()
            if (type.any { it.equals("Recipe", ignoreCase = true) }) {
                e
            } else {
                (e["@graph"] ?: e["mainEntity"])?.let(::findRecipe)
                    ?: e.values.firstNotNullOfOrNull { v -> if (v is JsonObject || v is JsonArray) findRecipe(v) else null }
            }
        }
        is JsonArray -> e.firstNotNullOfOrNull(::findRecipe)
        else -> null
    }

    private fun JsonElement?.strings(): List<String> = when (this) {
        null -> emptyList()
        is JsonPrimitive -> listOfNotNull(contentOrNull)
        is JsonArray -> flatMap { it.strings() }
        is JsonObject -> (this["text"] ?: this["name"]).strings()
    }

    private fun servings(e: JsonElement?): Int? =
        e.strings().firstNotNullOfOrNull { s -> Regex("\\d+").find(s)?.value?.toIntOrNull() }?.takeIf { it in 1..Recipe.MAX_PORTIONS }

    private fun fromMicrodata(html: String): Page? {
        val items = MICRO_INGREDIENT.findAll(html).map { clean(stripTags(it.groupValues[2])) }.filter { it.isNotBlank() }.toList()
        if (items.isEmpty()) return null
        val title = OG_TITLE.find(html)?.groupValues?.get(1)?.let(::clean) ?: TITLE.find(html)?.groupValues?.get(1)?.let { clean(stripTags(it)) }
        return Page(title, null, items)
    }

    /**
     * Сколько и чего: «Мука пшеничная — 200 г», «2 ст. л. сахара», «Яйцо — 3 шт.», «соль по вкусу».
     * Ложки и стаканы переводим в граммы по средней мерке; штуки — потом, по порции найденного продукта.
     */
    fun line(text: String): Line {
        val t = clean(text)
        val optional = OPTIONAL.containsMatchIn(t.lowercase())
        // Число у процента или внутри другого числа («3,2%») — не количество; с единицей — надёжнее голого числа.
        val found = AMOUNT.findAll(t).filter { c ->
            val after = t.substring(c.range.last + 1).trimStart()
            val before = t.substring(0, c.range.first)
            c.value.isNotBlank() && !after.startsWith("%") && !before.endsWith(",") && !before.endsWith(".") && after.firstOrNull()?.isDigit() != true
        }.toList()
        val m = found.firstOrNull { it.groupValues[2].isNotBlank() } ?: found.firstOrNull()
        var grams: Double? = null
        var pieces: Double? = null
        var name = t
        if (m != null) {
            val value = number(m.groupValues[1])
            val unit = m.groupValues[2].lowercase().replace(" ", "").replace(".", "")
            if (value != null) {
                val perUnit = unitGrams(unit)
                when {
                    perUnit != null -> grams = value * perUnit
                    unit.isEmpty() || unit.startsWith("шт") || unit.startsWith("штук") -> pieces = value
                }
            }
            name = t.removeRange(m.range)
        }
        name = OPTIONAL.replace(name, " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("[—–:;]|\\s-\\s"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim(' ', ',', '.', '-')
        return Line(t, name.ifBlank { t }, grams?.let(::round), pieces, optional && grams == null && pieces == null)
    }

    /** Граммы ингредиента: штуки — по порции найденного продукта (яйцо ≈ 55 г), «по вкусу» — 0. */
    fun gramsFor(line: Line, food: CatalogFood?): Double = when {
        line.grams != null -> line.grams
        line.pieces != null -> round(line.pieces * (food?.portionGrams?.takeIf { it > 0 } ?: 100.0))
        line.optional -> 0.0
        else -> food?.portionGrams ?: 0.0
    }

    private fun round(g: Double) = if (g < 20) (g * 2).roundToInt() / 2.0 else ((g / 5).roundToInt() * 5.0)

    private fun number(s: String): Double? {
        val v = s.trim()
        FRACTIONS[v]?.let { return it }
        // «1 ½», «1-2» (берём среднее), «1/2», «1,5».
        Regex("^(\\d+)\\s*([½¼¾⅓⅔])$").find(v)?.let { return it.groupValues[1].toDouble() + FRACTIONS.getValue(it.groupValues[2]) }
        Regex("^(\\d+(?:[.,]\\d+)?)\\s*[-–]\\s*(\\d+(?:[.,]\\d+)?)$").find(v)?.let {
            return (it.groupValues[1].replace(',', '.').toDouble() + it.groupValues[2].replace(',', '.').toDouble()) / 2
        }
        Regex("^(\\d+)\\s*/\\s*(\\d+)$").find(v)?.let {
            val d = it.groupValues[2].toDouble()
            return if (d > 0) it.groupValues[1].toDouble() / d else null
        }
        return v.replace(',', '.').toDoubleOrNull()
    }

    private fun unitGrams(unit: String): Double? = when {
        unit.isEmpty() -> null
        unit == "г" || unit == "гр" || unit.startsWith("грамм") || unit == "g" -> 1.0
        unit == "кг" || unit.startsWith("килограмм") || unit == "kg" -> 1000.0
        unit == "мл" || unit.startsWith("миллилитр") || unit == "ml" -> 1.0
        unit == "л" || unit.startsWith("литр") || unit == "l" -> 1000.0
        unit.startsWith("стл") || unit.startsWith("столов") || unit.startsWith("стлож") || unit == "tbsp" -> 15.0
        unit.startsWith("чл") || unit.startsWith("чайн") || unit.startsWith("члож") || unit == "tsp" -> 5.0
        unit.startsWith("десерт") -> 10.0
        unit.startsWith("стакан") || unit == "cup" -> 200.0
        unit.startsWith("щепот") -> 1.0
        unit.startsWith("зубч") -> 5.0
        unit.startsWith("пучок") || unit.startsWith("пучк") -> 30.0
        unit.startsWith("банк") -> 400.0
        unit.startsWith("пачк") || unit.startsWith("упаков") -> 200.0
        else -> null
    }

    /** HTML-сущности, теги и лишние пробелы. */
    fun clean(s: String): String = stripTags(s)
        .replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&frac12;", "½").replace("&frac14;", "¼").replace("&frac34;", "¾")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        .replace('\u00A0', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun stripTags(s: String) = s.replace(Regex("<[^>]+>"), " ")

    private val FRACTIONS = mapOf("½" to 0.5, "¼" to 0.25, "¾" to 0.75, "⅓" to 1.0 / 3, "⅔" to 2.0 / 3)

    private val AMOUNT = Regex(
        "(\\d+\\s*[½¼¾⅓⅔]|\\d+(?:[.,]\\d+)?\\s*[-–]\\s*\\d+(?:[.,]\\d+)?|\\d+\\s*/\\s*\\d+|\\d+(?:[.,]\\d+)?|[½¼¾⅓⅔])\\s*" +
            "(ст\\.?\\s*л\\.?|ч\\.?\\s*л\\.?|столов\\p{L}*\\s+лож\\p{L}*|чайн\\p{L}*\\s+лож\\p{L}*|десертн\\p{L}*\\s+лож\\p{L}*|" +
            "граммов|грамма|грамм|гр\\.?|г\\.?|кг\\.?|мл\\.?|л\\.?|литр\\p{L}*|шт\\.?|штук\\p{L}*|стакан\\p{L}*|щепот\\p{L}*|" +
            "зубч\\p{L}*|пуч\\p{L}*|банк\\p{L}*|пачк\\p{L}*|упаковк\\p{L}*|tbsp|tsp|cups?|g|kg|ml|l)?(?![\\p{L}])",
        RegexOption.IGNORE_CASE,
    )

    private val OPTIONAL = Regex("по вкусу|для подачи|для украшения|по желанию|для смазывания|на кончике ножа|опционально")

    private val LD_JSON = Regex("<script[^>]*type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val MICRO_INGREDIENT = Regex("<(li|span|div|p|td)[^>]*itemprop\\s*=\\s*[\"'](?:recipeIngredient|ingredients)[\"'][^>]*>(.*?)</\\1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val OG_TITLE = Regex("<meta[^>]*property\\s*=\\s*[\"']og:title[\"'][^>]*content\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
}
