package app.porcia.data

import app.porcia.data.barcode.OfflineBarcodes
import app.porcia.data.remote.BarcodeLookup
import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.domain.food.NameEstimator
import app.porcia.ui.food.isStoreCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Офлайн-база штрихкодов (assets/barcodes) и оценка КБЖУ по названию. */
class OfflineBarcodesTest {
    private val dir = File("src/main/assets/barcodes")
    private val base = OfflineBarcodes.fromDirectory(dir)

    @Test
    fun holdsMillionsOfProducts() {
        assertTrue("в базе ${base.size}", base.size > 2_000_000)
    }

    @Test
    fun findsKnownProducts() {
        val nutella = base.lookup("3017620422003")!!
        assertEquals("Nutella", nutella.name)
        assertEquals(539.0, nutella.kcal!!, 1.0)
        assertTrue(nutella.fat!! in 28.0..33.0)

        val cola = base.lookup("5449000000996")!!
        assertTrue(cola.name.contains("Coca", ignoreCase = true))
        assertTrue(cola.kcal!! in 35.0..50.0)
    }

    @Test
    fun leadingZerosDoNotMatter() {
        // UPC-A сканер отдаёт 12 цифр, в базе код записан 13-значным с нулём впереди.
        val a = base.lookup("016229001711")
        val b = base.lookup("0016229001711")
        assertNotNull(a)
        assertEquals(a, b)
    }

    @Test
    fun leavesOutWhatIsNotSoldHere() {
        // Внутренний код французского магазина: в другом магазине тот же код — другой товар.
        assertNull(base.lookup("2000000000093"))
        // Продаётся только в США — при сети найдётся онлайн.
        assertNull(base.lookup("0000609124107"))
    }

    @Test
    fun keepsNameOnlyProducts() {
        // У этой халвы в Open Food Facts есть название, но нет КБЖУ — раньше это было «не найдено».
        val halva = base.lookup("4600080282004")!!
        assertTrue(halva.name.startsWith("Халва"))
        assertFalse(halva.hasNutrition)
    }

    @Test
    fun namesAreCleanText() {
        val p = base.lookup("4600300078127")!!
        assertFalse(p.name, "&quot;" in p.name)
    }

    @Test
    fun unknownOrBadCodes() {
        assertNull(base.lookup("1234567"))
        assertNull(base.lookup("abc"))
        assertNull(base.lookup("99999999999999"))
    }

    // --- Оценка по названию ---

    private val estimator = NameEstimator.parse(File(dir, "estimates.tsv").readText())

    @Test
    fun estimatesByFirstWords() {
        val milk = estimator.estimate("Молоко пастеризованное 3,2%")!!
        assertEquals("молоко", milk.basis)
        assertTrue(milk.kcal in 40.0..75.0)

        val halva = estimator.estimate("Халва глазированная в шоколадной глазури")
        assertNotNull(halva)
        assertTrue(halva!!.kcal > 400)

        val chocolate = estimator.estimate("Шоколад молочный с начинкой «Алёнка»")!!
        assertTrue(chocolate.basis.startsWith("шоколад"))
        assertTrue(chocolate.kcal in 480.0..600.0)
    }

    @Test
    fun skipsWordsWithWideSpread() {
        // «Колбасы» бывают от 150 до 500 ккал — по одному этому слову не угадываем.
        val g = estimator.estimate("Колбаса")
        assertNull(g)
        assertNull(estimator.estimate("Продукт"))
        assertNull(estimator.estimate(""))
    }

    @Test
    fun storeCodes() {
        assertTrue(isStoreCode("2300452001238"))
        assertFalse(isStoreCode("4600080282004"))
        assertFalse(isStoreCode("23004520012"))
    }

    @Test
    fun onlineNameOnlyCardIsPartial() {
        val body = """{"status":1,"product":{"product_name_ru":"Халва  подсолнечная","brands":"Азовская КФ, X",
            "nutriments":{},"ingredients_text_ru":"ядро семян подсолнечника, сахар"}}"""
        val r = OpenFoodFactsClient.parseLookup("4600000000001", body)
        assertTrue(r is BarcodeLookup.Partial)
        r as BarcodeLookup.Partial
        assertEquals("Халва подсолнечная", r.name)
        assertEquals("Азовская КФ", r.brand)
        assertEquals("ядро семян подсолнечника, сахар", r.composition?.ingredients)
        assertEquals(BarcodeLookup.NotFound, OpenFoodFactsClient.parseLookup("1", """{"status":0}"""))
    }
}
