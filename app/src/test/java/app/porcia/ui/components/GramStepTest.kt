package app.porcia.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** Степпер граммов: шаг растёт с порцией и при удержании, значение встаёт на кратное шагу. */
class GramStepTest {
    @Test fun tapSteps() {
        assertEquals(35.0, stepGrams(30.0, up = true), 0.0)
        assertEquals(160.0, stepGrams(150.0, up = true), 0.0)
        assertEquals(225.0, stepGrams(200.0, up = true), 0.0)
        assertEquals(190.0, stepGrams(200.0, up = false), 0.0) // вниз от 200 — шагом поменьше
        assertEquals(0.0, stepGrams(5.0, up = false), 0.0)
    }

    @Test fun snapsToMultiples() {
        assertEquals(40.0, stepGrams(37.0, up = true), 0.0)
        assertEquals(35.0, stepGrams(37.0, up = false), 0.0)
    }

    @Test fun holdingAccelerates() {
        assertEquals(35.0, stepGrams(30.0, up = true, phase = 1), 0.0)
        assertEquals(40.0, stepGrams(30.0, up = true, phase = 2), 0.0)
        assertEquals(50.0, stepGrams(30.0, up = true, phase = 3), 0.0)
        assertEquals(150.0, stepGrams(120.0, up = true, phase = 3), 0.0)
    }
}
