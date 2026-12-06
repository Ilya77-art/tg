package app.porcia.domain.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class BodyShapeTest {

    @Test
    fun encodeDecodeRoundTrip() {
        val s = TestShapes.shape()
        val back = BodyShape.decode(s.encode())
        assertNotNull(back)
        back!!
        assertEquals(s.heightCm, back.heightCm, 0.01)
        assertEquals(s.hasSide, back.hasSide)
        assertEquals(s.rows.size, back.rows.size)
        s.rows.zip(back.rows).forEach { (a, b) ->
            assertEquals(a.t, b.t, 0.006)
            assertEquals(a.parts.size, b.parts.size)
            a.parts.zip(b.parts).forEach { (p, q) ->
                assertEquals(p.width, q.width, 0.006)
                assertEquals(p.depth, q.depth, 0.006)
                assertEquals(p.x, q.x, 0.006)
                assertEquals(p.z, q.z, 0.006)
            }
        }
    }

    @Test
    fun decodeRejectsGarbage() {
        assertNull(BodyShape.decode(null))
        assertNull(BodyShape.decode(""))
        assertNull(BodyShape.decode("v2;h=170"))
        assertNull(BodyShape.decode("v1;h=abc|0.1:1,2"))
    }

    @Test
    fun circleCircumference() {
        val p = ShapePart(0.0, 0.0, 20.0, 20.0)
        assertEquals(PI * 20, p.circumference, 0.05)
    }

    @Test
    fun zonesPickWidestAndNarrowest() {
        val s = TestShapes.shape()
        val waist = s.circumference(BodyZone.WAIST)!!
        val hips = s.circumference(BodyZone.HIPS)!!
        val chest = s.circumference(BodyZone.CHEST)!!
        assertTrue("талия $waist < бёдер $hips", waist < hips)
        assertTrue("талия $waist < груди $chest", waist < chest)
        // реалистичный диапазон для силуэта 168 см
        assertTrue(waist in 60.0..95.0)
        assertTrue(hips in 80.0..115.0)
        // нога — одна, а не обе
        val thigh = s.circumference(BodyZone.THIGH)!!
        assertTrue(thigh in 40.0..65.0)
    }

    @Test
    fun smallerWaistShowsInZones() {
        val before = TestShapes.shape(waist = 1.0)
        val after = TestShapes.shape(waist = 0.94)
        assertTrue(after.circumference(BodyZone.WAIST)!! < before.circumference(BodyZone.WAIST)!! - 3)
    }

    @Test
    fun withoutSideUsesTypicalDepth() {
        val s = TestShapes.shape(withSide = false)
        assertFalse(s.hasSide)
        val row = s.rows.first { it.t in 0.40..0.42 }
        val p = row.parts.single()
        assertEquals(p.width * BodyShape.typicalDepthRatio(row.t, false), p.depth, 0.01)
    }

    @Test
    fun outlineRotatesBetweenWidthAndDepth() {
        val s = TestShapes.shape()
        val row = s.rows.indexOfFirst { it.t in 0.40..0.42 }
        val front = s.outline(0.0)[row]
        val side = s.outline(PI / 2)[row]
        val part = s.rows[row].parts.single()
        assertEquals(part.width, front.third - front.second, 0.01)
        assertEquals(part.depth, side.third - side.second, 0.01)
    }

    @Test
    fun buildNeedsEnoughRows() {
        assertNull(BodyShape.build(170.0, listOf(ProfileRow(0.5, listOf(0.0 to 30.0))), null))
    }
}
