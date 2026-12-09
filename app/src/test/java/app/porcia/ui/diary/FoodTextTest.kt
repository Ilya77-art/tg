package app.porcia.ui.diary

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Когда предлагать «Записать списком»: несколько блюд — да, одно название — нет. */
class FoodTextTest {
    @Test fun lists() {
        assertTrue(looksLikeFoodList("гречка 200 г, курица 150 г"))
        assertTrue(looksLikeFoodList("два яйца и кофе с молоком"))
        assertTrue(looksLikeFoodList("Овсянка 60 г\nБанан\nКефир 200 мл"))
    }

    @Test fun singleNames() {
        assertFalse(looksLikeFoodList("гречка"))
        assertFalse(looksLikeFoodList("суп"))
        assertFalse(looksLikeFoodList("творог 5%"))
    }
}
