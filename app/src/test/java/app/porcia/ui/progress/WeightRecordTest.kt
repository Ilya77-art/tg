package app.porcia.ui.progress

import app.porcia.data.StoredProfile
import app.porcia.data.db.WeightEntity
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WeightRecordTest {
    private val day = LocalDate.of(2026, 12, 10)
    private fun profile(start: Double, target: Double) =
        StoredProfile(Sex.FEMALE, 30, 168.0, target, ActivityLevel.LIGHT, 0.5, start, 0L)
    private fun w(daysAgo: Long, kg: Double) = WeightEntity(day.minusDays(daysAgo).toEpochDay(), kg)

    @Test
    fun lossGoalNewMinimumIsRecord() {
        val all = listOf(w(3, 72.0), w(2, 71.4), w(1, 71.6))
        assertTrue(isWeightRecord(71.2, day, all, profile(73.0, 65.0)))
        assertFalse(isWeightRecord(71.4, day, all, profile(73.0, 65.0)))
    }

    @Test
    fun gainGoalNewMaximumIsRecord() {
        val all = listOf(w(2, 60.0), w(1, 60.5))
        assertTrue(isWeightRecord(60.8, day, all, profile(59.0, 64.0)))
        assertFalse(isWeightRecord(60.2, day, all, profile(59.0, 64.0)))
    }

    @Test
    fun needsHistoryAndIgnoresSameDay() {
        assertFalse(isWeightRecord(70.0, day, listOf(w(1, 72.0)), profile(73.0, 65.0)))
        // Перевзвешивание в тот же день не считается за прошлый замер.
        val all = listOf(w(0, 71.0), w(2, 72.0))
        assertFalse(isWeightRecord(70.0, day, all, profile(73.0, 65.0)))
        assertFalse(isWeightRecord(70.0, day, listOf(w(2, 72.0), w(1, 71.0)), profile(70.0, 70.0)))
    }
}
