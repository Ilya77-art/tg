package app.porcia.data.vision

import org.junit.Assert.assertEquals
import org.junit.Test

class BodyAnalyzerTest {

    /** Причина под текстом ошибки: исходная ошибка, одной строкой — её можно прислать как есть. */
    @Test
    fun `reason names the root error in one line`() {
        val root = IllegalStateException("Graph has errors:\nCalculator::Open() failed")
        assertEquals("IllegalStateException: Graph has errors:", BodyAnalyzer.reason(RuntimeException("wrapper", root)))
        assertEquals("OutOfMemoryError", BodyAnalyzer.reason(OutOfMemoryError()))
    }
}
