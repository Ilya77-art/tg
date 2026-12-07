package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Test

/** Nutri-Score 2023: значения посчитаны вручную по таблицам алгоритма и сверены с буквами на упаковках. */
class NutriScoreTest {

    private fun food(kcal: Double, sugars: Double, satFat: Double, fat: Double, salt: Double, fiber: Double, protein: Double, fv: Double = 0.0) =
        NutriInput(kcal, sugars, satFat, fat, salt, fiber, protein, fv)

    @Test
    fun `cola is E, diet cola C, water A`() {
        val cola = NutriScore.compute(NutriInput(42.0, 10.6, 0.0, 0.0, 0.01, 0.0, 0.0, 0.0), NutriKind.BEVERAGE)
        assertEquals(12, cola.score) // энергия 3 + сахара 9
        assertEquals('E', cola.grade)
        val diet = NutriScore.compute(NutriInput(0.4, 0.0, 0.0, 0.0, 0.02, 0.0, 0.0, 0.0, sweeteners = true), NutriKind.BEVERAGE)
        assertEquals(4, diet.score) // подсластители +4
        assertEquals('C', diet.grade)
        assertEquals('A', NutriScore.compute(NutriInput(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), NutriKind.WATER).grade)
    }

    @Test
    fun `apple is A`() {
        val apple = NutriScore.compute(food(52.0, 10.4, 0.0, 0.2, 0.0, 2.4, 0.3, fv = 100.0), NutriKind.FOOD)
        assertEquals(-2, apple.score)
        assertEquals('A', apple.grade)
    }

    @Test
    fun `butter is E and olive oil B`() {
        val butter = NutriScore.compute(food(717.0, 0.6, 51.0, 81.0, 0.02, 0.0, 0.9), NutriKind.FAT)
        assertEquals(19, butter.score) // энергия из насыщенных 10 + их доля 9
        assertEquals('E', butter.grade)
        val olive = NutriScore.compute(food(884.0, 0.0, 14.0, 100.0, 0.0, 0.0, 0.0, fv = 100.0), NutriKind.FAT)
        assertEquals(0, olive.score)
        assertEquals('B', olive.grade)
    }

    @Test
    fun `cheese keeps protein points, other foods lose them`() {
        val cheddar = food(403.0, 0.5, 21.0, 33.0, 1.8, 0.0, 25.0)
        val asCheese = NutriScore.compute(cheddar, NutriKind.CHEESE)
        assertEquals(16, asCheese.score)
        assertEquals('D', asCheese.grade)
        // Не сыр с теми же цифрами: «плохого» ≥ 11 — белок не засчитывается.
        assertEquals(23, NutriScore.compute(cheddar, NutriKind.FOOD).score)
    }

    @Test
    fun `red meat protein is capped`() {
        val beef = food(250.0, 0.0, 6.0, 15.0, 0.15, 0.0, 26.0)
        assertEquals(2, NutriScore.compute(beef, NutriKind.RED_MEAT).parts["protein"])
        assertEquals(7, NutriScore.compute(beef, NutriKind.FOOD).parts["protein"])
    }
}
