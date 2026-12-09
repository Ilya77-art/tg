package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductCompareTest {
    private val skyr = CompareSide(
        "Скир", kcal100 = 65.0, protein100 = 11.0, fat100 = 0.5, carbs100 = 4.0,
        micros = Nutrients.of(Nutrient.SUGARS to 4.0), harm = 18, servingGrams = 140.0,
    )
    private val yogurt = CompareSide(
        "Йогурт клубничный", kcal100 = 105.0, protein100 = 3.0, fat100 = 2.5, carbs100 = 16.0,
        micros = Nutrients.of(Nutrient.SUGARS to 14.0, Nutrient.FIBER to 0.4), harm = 52, servingGrams = 125.0,
    )

    @Test
    fun rowsOnlyWhereBothKnown() {
        val rows = ProductCompare.rows(skyr, yogurt).map { it.metric }
        assertTrue(CompareMetric.SUGARS in rows)
        // Клетчатка известна только у йогурта — строки нет.
        assertTrue(CompareMetric.FIBER !in rows)
        assertTrue(CompareMetric.HARM in rows)
    }

    @Test
    fun winners() {
        val rows = ProductCompare.rows(skyr, yogurt).associateBy { it.metric }
        assertEquals(0, rows.getValue(CompareMetric.PROTEIN).winner)
        assertEquals(0, rows.getValue(CompareMetric.SUGARS).winner)
        assertEquals(0, rows.getValue(CompareMetric.HARM).winner)
        // Калории и жиры — без «победителя»: меньше не значит лучше.
        assertNull(rows.getValue(CompareMetric.KCAL).winner)
        assertNull(rows.getValue(CompareMetric.FAT).winner)
    }

    @Test
    fun tieWithinLabelNoise() {
        val a = skyr.copy(protein100 = 10.0)
        val b = skyr.copy(name = "Другой", protein100 = 10.4)
        assertNull(ProductCompare.rows(a, b).first { it.metric == CompareMetric.PROTEIN }.winner)
    }

    @Test
    fun perPortionScalesButNotHarm() {
        val rows = ProductCompare.rows(skyr, yogurt, perPortion = true).associateBy { it.metric }
        assertEquals(65.0 * 1.4, rows.getValue(CompareMetric.KCAL).a, 1e-9)
        assertEquals(105.0 * 1.25, rows.getValue(CompareMetric.KCAL).b, 1e-9)
        assertEquals(18.0, rows.getValue(CompareMetric.HARM).a, 1e-9)
    }

    @Test
    fun verdict() {
        val v = ProductCompare.verdict(skyr, yogurt)
        assertEquals("«Скир» полезнее: вредность 18 против 52.", v[0])
        assertEquals("Белка больше в «Скир» — в 3,7 раза.", v[1])
        assertEquals("«Скир» легче на 40 ккал на 100 г.", v[2])
        assertEquals(1, ProductCompare.verdict(skyr, skyr.copy(name = "Скир 2")).size)
    }

    @Test
    fun proteinPrice() {
        // 140 г скира за 90 ₽: белка 15,4 г → 100 г белка ≈ 584 ₽.
        assertEquals(584.4, ProductCompare.pricePer100Protein(90.0, 140.0, 11.0)!!, 0.1)
        assertNull(ProductCompare.pricePer100Protein(90.0, 140.0, 0.4))
        assertEquals(64.3, ProductCompare.pricePer100g(90.0, 140.0)!!, 0.1)
    }
}
