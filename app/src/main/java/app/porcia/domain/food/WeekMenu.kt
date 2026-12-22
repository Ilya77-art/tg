package app.porcia.domain.food

import app.porcia.data.db.PantryItem
import app.porcia.data.db.PlannedFood
import java.time.LocalDate

fun monday(day: Long): Long = day - LocalDate.ofEpochDay(day).dayOfWeek.value + 1

data class Grocery(val key: String, val name: String, val grams: Double, val packages: Int, val dishes: List<String>)

private fun canonical(name: String) = name.lowercase().replace('ё', 'е').trim().replace(Regex("\\s+"), " ")
private fun canonicalId(ref: String) = ref.removePrefix("custom:catalog:").let {
    if (ref.startsWith("custom:catalog:")) "catalog:$it" else ref
}

/** Для рецепта берём долю от выхода готового блюда. Количество упаковок не переводим в граммы. */
fun groceries(menu: List<PlannedFood>, pantry: List<PantryItem> = emptyList()): List<Grocery> {
    data class Need(val ref: String?, val name: String, val grams: Double, val dish: String?)
    val needs = menu.flatMap { p ->
        val recipe = Recipe.decode(p.recipe)?.takeIf { !it.isEmpty && it.yieldGrams > 0 }
        if (recipe == null) listOf(Need(p.productId, p.name, p.grams, null))
        else recipe.ingredients.filter { it.grams > 0 }.map {
            Need(it.ref, it.name, it.grams * p.grams / recipe.yieldGrams, p.name)
        }
    }
    return needs.groupBy { canonical(it.name) }.map { (key, items) ->
        val refs = items.mapNotNull { it.ref?.let(::canonicalId) }.toSet()
        val packages = pantry.filter { canonicalId(it.product.id) in refs || canonical(it.product.name) == key }
            .sumOf { it.count }
        Grocery("menu:$key", items.first().name, items.sumOf { it.grams }, packages, items.mapNotNull { it.dish }.distinct())
    }.sortedBy { it.key }
}
