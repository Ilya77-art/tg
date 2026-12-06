package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Большая база `fooddb.tsv` (USDA + BLS): объём, здравость значений, поиск по-русски и латиницей. */
class FoodDatabaseTest {

    private val dbFile = File("src/main/assets/fooddb.tsv")
    private val db = dbFile.useLines { FoodCatalog.parseDatabase(it) }
    private val curated = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())
    private val full = curated.plus(db)

    @Test
    fun hasTenThousandPlusSaneRows() {
        assertTrue("строк ${db.size}", db.size >= 14_000)
        assertTrue("всего ${full.foods.size}", full.foods.size >= 15_000)
        assertEquals(db.size, db.map { it.id }.toSet().size)
        for (f in db) {
            assertTrue(f.id, f.kcal100 in 0.0..950.0)
            assertTrue(f.id, f.protein100 in 0.0..100.0 && f.fat100 in 0.0..100.0 && f.carbs100 in 0.0..100.0)
            assertTrue(f.id, f.name.isNotBlank() && f.nameEn.isNotBlank())
            assertTrue(f.id, f.source != null)
        }
        val withMicros = db.count { !it.nutrients100().isEmpty }
        assertTrue("с нутриентами $withMicros", withMicros > db.size * 0.9)
    }

    @Test
    fun attributionIsInTheFile() {
        val head = dbFile.useLines { lines -> lines.takeWhile { it.startsWith("#") }.joinToString("\n") }
        assertTrue(head.contains("USDA"))
        assertTrue(head.contains("Max Rubner-Institut"))
        assertTrue(head.contains("CC BY 4.0"))
    }

    @Test
    fun searchFindsRussianAndLatin() {
        val buckwheat = full.search("гречка", 10)
        assertTrue(buckwheat.isNotEmpty())
        assertTrue(buckwheat.take(3).all { "греч" in it.name.lowercase() })
        assertTrue(full.search("kellogg", 10).isNotEmpty())
        assertTrue(full.search("лосось", 10).isNotEmpty())
        // подобранное вручную блюдо — выше записей из базы
        val borscht = full.search("борщ", 10)
        assertEquals("borscht", borscht.first().id)
        assertTrue(borscht.none { "бородин" in it.name.lowercase() })
        // подобранные блюда не выдаются за записи баз
        assertTrue(curated.foods.none { it.fromDatabase })
        assertTrue(db.all { it.fromDatabase })
    }

    @Test
    fun caffeineIsKnownForCoffee() {
        val coffee = db.filter { "coffee" in it.nameEn.lowercase() && "brewed" in it.nameEn.lowercase() && "decaf" !in it.nameEn.lowercase() }
        assertTrue(coffee.isNotEmpty())
        assertTrue(coffee.any { (it.nutrients100()[Nutrient.CAFFEINE] ?: 0.0) > 20 })
    }
}
