package app.porcia.domain.food

import app.porcia.domain.food.PhotoScale.Reference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoScaleTest {

    @Test
    fun cardGivesCentimetresPerPixel() {
        // Карта — 200 пикселей, линия через блюдо — 300: поперечник полторы карты.
        val d = PhotoScale.diameterCm(300.0, 200.0, Reference.CARD)!!
        assertEquals(12.84, d, 0.01)
    }

    @Test
    fun riceMoundAndSoupBowlLandInUsualPortions() {
        val rice = PhotoScale.grams(10.0, HandPortions.Kind.COOKED)
        assertTrue("рис: $rice", rice in 100.0..160.0)
        val soup = PhotoScale.grams(15.0, HandPortions.Kind.LIQUID)
        assertTrue("суп: $soup", soup in 300.0..450.0)
        assertEquals(0.0, rice % 5, 0.0)
    }

    @Test
    fun lineLengthUsesImageAspect() {
        // Горизонталь во всю ширину кадра 1200×800 — 1200 пикселей, вертикаль во всю высоту — 800.
        assertEquals(1200.0, PhotoScale.lengthPx(0f, 0.5f, 1f, 0.5f, 1200, 800), 0.001)
        assertEquals(800.0, PhotoScale.lengthPx(0.5f, 0f, 0.5f, 1f, 1200, 800), 0.001)
    }

    @Test
    fun tinyLinesAreRejected() {
        assertNull(PhotoScale.diameterCm(300.0, 3.0, Reference.FORK))
    }
}
