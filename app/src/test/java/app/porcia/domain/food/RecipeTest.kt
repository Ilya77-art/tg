package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTest {
    private val buckwheat = Recipe.Ingredient("Гречка сухая", 200.0, 313.0, 12.6, 3.3, 62.1, ref = "buckwheat_dry")
    private val butter = Recipe.Ingredient("Масло сливочное", 20.0, 748.0, 0.5, 82.5, 0.8)

    @Test
    fun cookedWeightDecidesPer100() {
        // 200 г сухой гречки впитали воду: вышло 600 г каши.
        val r = Recipe(listOf(buckwheat, butter), cookedGrams = 600.0, portions = 3)
        assertEquals(626.0 + 149.6, r.kcal, 0.01)
        assertEquals((626.0 + 149.6) / 6.0, r.kcal100, 0.01)
        assertEquals(200.0, r.portionGrams, 0.001)
        assertEquals(600.0 / 220.0, r.cookFactor!!, 1e-6)
    }

    @Test
    fun withoutCookedWeightUsesRawSum() {
        val r = Recipe(listOf(buckwheat, butter), cookedGrams = null, portions = 2)
        assertEquals(220.0, r.yieldGrams, 0.001)
        assertEquals(110.0, r.portionGrams, 0.001)
        assertEquals(r.kcal / 2.2, r.kcal100, 0.01)
        assertNull(r.cookFactor)
    }

    @Test
    fun roundTripKeepsEverything() {
        val r = Recipe(listOf(buckwheat, butter.copy(name = "Масло\tсливочное\n82%")), cookedGrams = 587.5, portions = 4)
        val back = Recipe.decode(r.encode())!!
        assertEquals(587.5, back.cookedGrams!!, 0.001)
        assertEquals(4, back.portions)
        assertEquals(2, back.ingredients.size)
        assertEquals("buckwheat_dry", back.ingredients[0].ref)
        assertEquals("Масло сливочное 82%", back.ingredients[1].name)
        assertEquals(r.kcal, back.kcal, 0.05)
    }

    @Test
    fun junkDecodesToNull() {
        assertNull(Recipe.decode(null))
        assertNull(Recipe.decode(""))
        assertNull(Recipe.decode("hello\tworld"))
        assertTrue(Recipe.decode("r1\t-\t2")!!.isEmpty)
    }

    @Test
    fun portionsAreClamped() {
        val r = Recipe(listOf(buckwheat), portions = 0)
        assertEquals(1, r.portionCount)
        assertEquals(200.0, r.portionGrams, 0.001)
    }
}
