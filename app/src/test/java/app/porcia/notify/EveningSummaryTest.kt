package app.porcia.notify

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime

class EveningSummaryTest {

    @Test
    fun `next summary is today at 21 before nine and tomorrow after`() {
        assertEquals(Duration.ofHours(3), EveningSummary.delayUntilNext(LocalDateTime.of(2026, 12, 7, 18, 0)))
        assertEquals(Duration.ofMinutes(5), EveningSummary.delayUntilNext(LocalDateTime.of(2026, 12, 7, 20, 55)))
        // В 21:00 ровно и позже — уже завтра, чтобы не прислать дважды за вечер.
        assertEquals(Duration.ofHours(24), EveningSummary.delayUntilNext(LocalDateTime.of(2026, 12, 7, 21, 0)))
        assertEquals(Duration.ofHours(23), EveningSummary.delayUntilNext(LocalDateTime.of(2026, 12, 7, 22, 0)))
        // Через полночь в конце месяца.
        assertEquals(Duration.ofHours(22), EveningSummary.delayUntilNext(LocalDateTime.of(2026, 12, 31, 23, 0)))
    }
}
