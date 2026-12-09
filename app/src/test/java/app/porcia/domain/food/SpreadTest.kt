package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadTest {
    private fun food(id: String) = CatalogFood(id, "x", 100.0, 5.0, 5.0, 10.0, 200.0)

    @Test fun catalogKinds() {
        assertEquals(Spread.EXACT, Spread.of(food("u01234")), 0.0) // USDA — измерение
        assertEquals(Spread.DISH, Spread.of(food("borscht")), 0.0) // средний рецепт
        assertEquals(Spread.GENERIC, Spread.of(food("gen_soup")), 0.0)
    }

    @Test fun photoAddsPortion() {
        assertEquals(0.25, Spread.photo(food("borscht")), 1e-9) // √(0,15² + 0,2²)
        assertEquals(0.2, Spread.photo(food("u01234")), 1e-9)
        assertTrue(Spread.isApprox(Spread.photo(food("u01234"))))
        assertFalse(Spread.isApprox(Spread.EXACT))
    }

    @Test fun guessFromIqr() {
        assertEquals(0.1, Spread.ofGuess(0.05), 1e-9)
        assertEquals(0.2, Spread.ofGuess(0.4), 1e-9)
        assertEquals(0.4, Spread.ofGuess(1.5), 1e-9)
    }

    @Test fun roundingWithoutFalsePrecision() {
        assertEquals(320, Spread.round(317.0))
        assertEquals(85, Spread.round(83.0))
        assertEquals(1170, Spread.round(1166.0))
    }

    @Test fun exactDayHasNoRange() {
        assertNull(Spread.range(listOf(500.0 to 0.0, 700.0 to 0.0)))
    }

    @Test fun rangeAddsErrorsAsIndependent() {
        // Два фото по 400 ккал (±100 каждое) и этикетка на 300: ±141, а не ±200.
        val r = Spread.range(listOf(400.0 to 0.25, 400.0 to 0.25, 300.0 to 0.0))!!
        assertEquals(960, r.first)
        assertEquals(1240, r.last)
        assertEquals(0.128, Spread.ofSum(listOf(400.0 to 0.25, 400.0 to 0.25, 300.0 to 0.0)), 1e-3)
    }

    @Test fun smallUncertaintyIsNotShown() {
        assertNull(Spread.range(listOf(100.0 to 0.15, 1500.0 to 0.0)))
    }
}
