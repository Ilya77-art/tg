package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs

class FoodCatalogTest {

    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    /** Метки зашиты в сами файлы моделей (TFLite metadata — zip в конце файла). */
    private fun modelLabels(model: String, entry: String): Set<String> =
        ZipFile(File("src/main/assets/models/$model")).use { z ->
            z.getInputStream(z.getEntry(entry)).bufferedReader().readLines().map { it.trim() }.toSet()
        }

    @Test
    fun `every label exists in the model it refers to`() {
        val food = modelLabels("aiy_food_v1.tflite", "probability-labels-en.txt")
        val imagenet = modelLabels("efficientnet_lite0.tflite", "labels_without_background.txt")
        val missing = catalog.foods.flatMap { f -> f.labels.map { f.id to it } }.filter { (_, l) ->
            when {
                l.startsWith("f:") -> l.substring(2) !in food
                l.startsWith("i:") -> l.substring(2) !in imagenet
                else -> true
            }
        }
        assertTrue("Нет в моделях: $missing", missing.isEmpty())
    }

    @Test
    fun `ids are unique and values are sane`() {
        assertEquals(catalog.foods.size, catalog.foods.map { it.id }.toSet().size)
        assertTrue(catalog.foods.size > 200)
        val alcohol = setOf("wine", "beer", "p_white_wine", "p_vodka")
        for (f in catalog.foods) {
            // Продукты (p_) бывают и маленькими порциями: чеснок, масло, сахар.
            assertTrue(f.id, f.portionGrams in (if (f.id.startsWith("p_")) 5.0 else 20.0)..600.0)
            if (f.id in alcohol) continue
            val fromMacros = 4 * f.protein100 + 9 * f.fat100 + 4 * f.carbs100
            assertTrue(
                "${f.id}: ${f.kcal100} ккал, а по БЖУ ${fromMacros.toInt()}",
                abs(fromMacros - f.kcal100) <= maxOf(25.0, f.kcal100 * 0.2),
            )
        }
        catalog.foods.filter { it.isGeneric }.forEach { assertTrue(it.labels.isEmpty()) }
    }

    @Test
    fun `every generic rule points to a catalog entry`() {
        val names = listOf("Palóc soup", "Galbi-tang", "Irish stew", "Chicken curry x", "Kung Pao chicken", "Spotted dick")
        names.forEach { assertTrue(it, catalog[FoodRanking.genericFor(it)] != null) }
        assertEquals("gen_soup", FoodRanking.genericFor("Palóc soup"))
        assertEquals("gen_soup", FoodRanking.genericFor("Galbi-tang"))
        assertEquals("gen_poultry", FoodRanking.genericFor("Kung Pao chicken"))
        assertEquals("gen_dish", FoodRanking.genericFor("Tanghulu"))
        assertEquals("gen_dish", FoodRanking.genericFor("Spotted dick"))
    }

    @Test
    fun `search finds by name and synonyms`() {
        assertEquals("borscht", catalog.search("борщ").first().id)
        assertEquals("buckwheat", catalog.search("Гречка").first().id)
        assertEquals("teftely", catalog.search("фрикадельки").first().id)
        assertTrue(catalog.search("кофе").map { it.id }.containsAll(listOf("coffee", "latte")))
        // Базовые продукты для ручного ввода — без интернета.
        assertTrue(catalog.search("творог").map { it.name }.containsAll(listOf("Творог 5%", "Творог 9%", "Творог обезжиренный")))
        assertEquals("p_chicken_breast_raw", catalog.search("куриное филе").first().id)
        assertTrue(catalog.search("орехи").size >= 6)
        assertTrue(catalog.search("сухофрукты").map { it.id }.contains("p_dried_apricot"))
        assertTrue(catalog.foods.count { it.id.startsWith("p_") } >= 150)
        assertTrue(catalog.search("ёлка-палка").isEmpty())
        assertTrue(catalog.search("  ").isEmpty())
    }

    // Ниже — реальные ответы моделей на тестовые фото (проверено в MediaPipe на компьютере).

    @Test
    fun `burger photo ranks burgers first`() {
        val scores = listOf(
            LabelScore("f:Hamburger", 0.582f), LabelScore("f:Cheeseburger", 0.25f), LabelScore("f:Veggie burger", 0.07f),
            LabelScore("f:Patty", 0.02f), LabelScore("f:BLT", 0.016f),
            LabelScore("i:cheeseburger", 0.953f), LabelScore("i:mushroom", 0.012f),
        )
        val ranked = FoodRanking.rank(scores, catalog)
        assertEquals(listOf("cheeseburger", "burger"), ranked.take(2).map { it.food.id })
        assertEquals(0.652f, ranked[1].score, 0.001f) // Hamburger + Veggie burger
        assertEquals("Hamburger", ranked[1].modelLabel)
        assertTrue(ranked.none { it.food.id == "mushroom" }) // ниже порога
    }

    @Test
    fun `coffee photo trusts the general model`() {
        val scores = listOf(
            LabelScore("f:Caramel", 0.387f), LabelScore("f:Dulce de leche", 0.062f), LabelScore("f:Bisque", 0.023f),
            LabelScore("i:espresso", 0.859f), LabelScore("i:cup", 0.086f), LabelScore("i:coffee mug", 0.027f),
        )
        val ranked = FoodRanking.rank(scores, catalog)
        assertEquals("coffee", ranked.first().food.id)
        assertTrue(ranked.first().score >= FoodRanking.CONFIDENT_SCORE)
    }

    @Test
    fun `unknown dish falls back to a category and cat photo finds nothing`() {
        val soup = FoodRanking.rank(listOf(LabelScore("f:Palóc soup", 0.5f)), catalog)
        assertEquals("gen_soup", soup.single().food.id)
        assertEquals(0.35f, soup.single().score, 0.001f)
        assertEquals("Palóc soup", soup.single().modelLabel)

        val cat = FoodRanking.rank(
            listOf(
                LabelScore("f:/m/05tdq1", 0.051f), LabelScore("f:__background__", 0.04f),
                LabelScore("i:Egyptian cat", 0.277f), LabelScore("i:tabby", 0.035f),
            ),
            catalog,
        )
        assertTrue(cat.isEmpty())
    }

    @Test
    fun `portions round to friendly numbers`() {
        assertEquals(55.0, roundPortion(53.0), 0.0)
        assertEquals(180.0, roundPortion(176.0), 0.0)
        assertEquals(5.0, roundPortion(1.0), 0.0)
    }
}
