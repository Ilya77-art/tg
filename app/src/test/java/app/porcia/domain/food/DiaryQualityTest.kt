package app.porcia.domain.food

import app.porcia.domain.Sex
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DiaryQualityTest {
    private val norms = NutrientNorms.forPerson(Sex.MALE, 30, 2000.0)
    private val small = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    @Test fun poachedFoodsHaveRussianNamesAndSearchAliases() {
        val db = File("src/main/assets/fooddb.tsv").useLines { FoodCatalog.parseDatabase(it) }
        val catalog = small.plus(db)
        assertTrue(db.none { "браконьер" in it.name.lowercase() })
        assertTrue(db.count { it.nameEn.contains("poached", true) && it.keywords.isNotBlank() } >= 52)
        assertTrue(catalog.search("яйцо пашот").any { it.id == "bE107122" })
        assertTrue(catalog.search("яйцо без скорлупы").any { it.id == "u01131" })
        assertTrue(catalog.search("отварная треска").any { it.id == "bT204132" })
        assertTrue(catalog.search("salmon poached").any { it.id == "bT410132" })
    }

    @Test fun onlyDisputedFieldsAreRemoved() {
        val latte = requireNotNull(small["latte"])
        assertNull(latte.nutrients100()[Nutrient.SUGARS])
        assertEquals(3.3, latte.carbs100, 0.001)
        assertEquals(25.0, latte.nutrients100()[Nutrient.CAFFEINE]!!, 0.001)
        assertNull(small["buckwheat"]!!.nutrients100()[Nutrient.SAT_FAT])
    }

    @Test fun missingVitaminIsNotZeroEvenWhenEveryFoodHasFiber() {
        val report = NutrientAnalysis.report(listOf(
            NutrientIntake(0, 100.0, "fib=2;na=0"),
            NutrientIntake(0, 300.0, "fib=3"),
        ), norms)
        assertEquals(1.0, report.coverage, 0.0)
        assertEquals(0, report.line(Nutrient.VIT_C)!!.knownEntries)
        assertEquals(1, report.line(Nutrient.SODIUM)!!.knownEntries)
        assertEquals(0.25, report.line(Nutrient.SODIUM)!!.coverage, 0.0)
        assertEquals(NutrientStatus.NONE, report.line(Nutrient.SODIUM)!!.status)
        assertEquals(5.0, report.line(Nutrient.FIBER)!!.value, 0.0)
        assertEquals(0.0, report.line(Nutrient.CAFFEINE)!!.coverage, 0.0)
    }

    @Test fun caffeineInZeroCalorieDrinkIsCounted() {
        val report = NutrientAnalysis.report(listOf(
            NutrientIntake(0, 0.0, "caf=90"), NutrientIntake(0, 200.0, null),
        ), norms)
        val caffeine = report.line(Nutrient.CAFFEINE)!!
        assertEquals(90.0, caffeine.value, 0.0)
        assertEquals(0.5, caffeine.coverage, 0.0)
        assertFalse(caffeine.weightedByCalories)
    }
}
