package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Поиск прощает раскладку, опечатки, разговорные слова и понимает общие слова. */
class TolerantSearchTest {
    private val full = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())
        .plus(File("src/main/assets/fooddb.tsv").useLines { FoodCatalog.parseDatabase(it) })

    private fun top(q: String, n: Int = 5) = full.find(q, n).foods.map { it.name }

    private fun assertFinds(q: String, expected: String, n: Int = 5) {
        val got = top(q, n)
        assertTrue("«$q» → $got", got.any { it.contains(expected, ignoreCase = true) })
    }

    @Test fun layout() {
        assertEquals("гречка", KeyboardLayout.toCyrillic("uhtxrf"))
        assertEquals("хлеб", KeyboardLayout.toCyrillic("[kt,"))
        assertNull(KeyboardLayout.toCyrillic("гречка"))
        val hits = full.find("uhtxrf")
        assertEquals("гречка", hits.shownFor)
        assertTrue(hits.foods.first().name, hits.foods.first().name.contains("греч", ignoreCase = true))
        assertFinds("vjkjrj", "молоко")
    }

    @Test fun latinStillFindsEnglishNames() {
        assertTrue(full.find("chicken").shownFor == null)
    }

    @Test fun typos() {
        assertEquals(1, Typos.distance("гречька", "гречка", 2))
        assertEquals(1, Typos.distance("гречак", "гречка", 2)) // соседние буквы переставлены
        assertFinds("малако", "молоко")
        assertTrue(top("малако", 1).single().startsWith("Молоко"))
        assertFinds("смитана", "сметана")
        assertFinds("гречька", "греч")
        assertFinds("шаверма", "шаурма")
        assertFinds("тварог", "творог")
        assertEquals("молоко", full.find("малако").shownFor)
    }

    @Test fun colloquial() {
        assertFinds("курочка", "кури")
        assertTrue(top("курочка").none { it.startsWith("Курага") })
        assertFinds("макарошки", "макарон")
        assertFinds("пельмешки", "пельмен")
        assertFinds("картоха", "картоф")
        assertFinds("творожок", "творог")
        assertFinds("супчик", "суп")
        assertFinds("кофеек", "кофе")
    }

    @Test fun concepts() {
        assertFinds("фрукты", "яблок", 10)
        assertFinds("газировка", "кола", 10)
        assertFinds("сладкое", "торт", 15)
        assertFinds("красная рыба", "лосос", 5)
        assertFinds("фрукты", "банан", 5)
    }

    @Test fun exactStillWins() {
        assertTrue(top("гречка").first().contains("реч"))
        assertNull(full.find("гречка").shownFor)
    }

    @Test fun highlight() {
        assertEquals(listOf(0 until 5), highlightRanges("Гречка отварная", listOf("греч", "гречк")))
        assertEquals(listOf(8 until 13), highlightRanges("Салат с курицей", listOf("кури", "куриц")))
    }
}
