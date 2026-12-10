package app.porcia.domain.food

import app.porcia.domain.food.HandPortions.Hand
import app.porcia.domain.food.HandPortions.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandPortionsTest {

    private fun first(name: String, kcal: Double, p: Double, f: Double, c: Double, scale: Double = 1.0) =
        HandPortions.suggest(name, kcal, p, f, c, scale).first()

    @Test
    fun meatIsMeasuredByPalm() {
        val (hand, g) = first("Куриная грудка запечённая", 165.0, 31.0, 3.6, 0.0)
        assertEquals(Hand.PALM, hand)
        assertEquals(110.0, g, 0.0)
    }

    @Test
    fun cookedGrainsByFistAndOilByThumb() {
        val (hand, g) = first("Рис отварной", 130.0, 2.7, 0.3, 28.0)
        assertEquals(Hand.FIST, hand)
        assertTrue(g in 160.0..210.0)
        val (thumb, oil) = first("Масло оливковое", 898.0, 0.0, 99.8, 0.0)
        assertEquals(Hand.THUMB, thumb)
        assertEquals(14.0, oil, 0.0)
    }

    @Test
    fun leafyIsLightBreadIsAPalmSlice() {
        assertEquals(Kind.LEAFY, HandPortions.kind("Шпинат", 23.0, 2.9, 0.4, 3.6))
        assertTrue(first("Шпинат", 23.0, 2.9, 0.4, 3.6).second < 80)
        val (hand, g) = first("Хлеб ржаной", 210.0, 6.6, 1.2, 40.0)
        assertEquals(Hand.PALM, hand)
        assertTrue(g in 30.0..45.0)
    }

    @Test
    fun handGrowsWithHeight() {
        assertTrue(HandPortions.scale(185.0) > 1.2)
        assertTrue(HandPortions.scale(158.0) < 0.85)
        assertEquals(1.0, HandPortions.scale(null), 0.0)
        val small = first("Творог 5%", 121.0, 17.0, 5.0, 1.8, HandPortions.scale(158.0)).second
        val big = first("Творог 5%", 121.0, 17.0, 5.0, 1.8, HandPortions.scale(185.0)).second
        assertTrue(big > small * 1.4)
    }
}
