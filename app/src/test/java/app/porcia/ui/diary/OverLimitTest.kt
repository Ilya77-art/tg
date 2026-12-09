package app.porcia.ui.diary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Перебор показывается только заметный: больше 10% нормы и не меньше порога. */
class OverLimitTest {
    @Test fun gramOverIsCalm() {
        assertNull(overBy(eaten = 61.0, target = 60.0, floor = 3.0))
        assertNull(overBy(eaten = 65.0, target = 60.0, floor = 3.0))
    }

    @Test fun noticeableOverIsShown() {
        assertEquals(8.0, overBy(eaten = 68.0, target = 60.0, floor = 3.0)!!, 1e-9)
    }

    @Test fun smallTargetsNeedFloor() {
        // 10 г нормы: +2 г — это 20%, но всего два грамма.
        assertNull(overBy(eaten = 12.0, target = 10.0, floor = 3.0))
    }

    @Test fun kcalUseOwnFloor() {
        assertNull(overBy(eaten = 2140.0, target = 2000.0, floor = 50.0))
        assertEquals(250.0, overBy(eaten = 2250.0, target = 2000.0, floor = 50.0)!!, 1e-9)
    }

    @Test fun noTargetNoOver() {
        assertNull(overBy(eaten = 50.0, target = 0.0, floor = 3.0))
    }
}
