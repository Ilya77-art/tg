package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FoodCatalogTest {

    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    /** Описания блюд для фото (tools/vision/photo_prompts.tsv): id → описания. */
    private val prompts: Map<String, List<String>> = File("../tools/vision/photo_prompts.tsv").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.substringBefore('\t') to line.substringAfter('\t').split('|').map { it.trim() } }

    @Test
    fun `every dish can be found on a photo`() {
        val unknown = prompts.keys.filter { catalog[it] == null && !it.startsWith("_") }
        assertTrue("Нет в справочнике: $unknown", unknown.isEmpty())
        // Блюда (не продукты) — все с описаниями; без описаний только то, что на фото не отличить.
        val dishes = catalog.foods.filter { !it.id.startsWith("p_") }.map { it.id }
        assertTrue("Без описаний: ${dishes - prompts.keys}", (dishes - prompts.keys).isEmpty())
        prompts.values.flatten().forEach { assertTrue(it.isNotBlank()) }
    }

    @Test
    fun `text vectors are rebuilt after every prompt change`() {
        val index = FoodTextIndex.read(File("src/main/assets/models/food_text.bin").readBytes())
        // Строк столько же, сколько описаний, в том же порядке: иначе забыли запустить build_embeddings.py.
        assertEquals(prompts.flatMap { (id, d) -> d.map { id } }, index.rowIds)
        assertTrue(index.scale > 50f && index.bias < 0f)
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

    @Test
    fun `portions round to friendly numbers`() {
        assertEquals(55.0, roundPortion(53.0), 0.0)
        assertEquals(180.0, roundPortion(176.0), 0.0)
        assertEquals(5.0, roundPortion(1.0), 0.0)
    }
}
