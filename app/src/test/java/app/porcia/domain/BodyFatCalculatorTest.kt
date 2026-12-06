package app.porcia.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BodyFatCalculatorTest {

    @Test
    fun navyMale() {
        val bf = BodyFatCalculator.navy(Sex.MALE, 180.0, 40.0, 90.0, null)!!
        assertEquals(18.37, bf, 0.01)
    }

    @Test
    fun navyFemaleNeedsHips() {
        assertNull(BodyFatCalculator.navy(Sex.FEMALE, 165.0, 33.0, 75.0, null))
        val bf = BodyFatCalculator.navy(Sex.FEMALE, 165.0, 33.0, 75.0, 100.0)!!
        assertEquals(29.43, bf, 0.01)
    }

    @Test
    fun navyRejectsImpossibleMeasurements() {
        assertNull(BodyFatCalculator.navy(Sex.MALE, 180.0, 45.0, 40.0, null))
    }

    @Test
    fun deurenberg() {
        assertEquals(20.7, BodyFatCalculator.deurenberg(Sex.MALE, 30, 25.0), 0.001)
    }

    @Test
    fun combineWeightsMethods() {
        val est = BodyFatCalculator.combine(
            Sex.MALE,
            90.0,
            listOf(
                MethodEstimate(BodyFatMethod.NAVY, 18.0),
                MethodEstimate(BodyFatMethod.PHOTO, 21.0),
                MethodEstimate(BodyFatMethod.BMI, 24.0),
            ),
        )!!
        // (18*3 + 21*2 + 24*1) / 6 = 20
        assertEquals(20.0, est.percent, 0.001)
        assertEquals(18.0, est.fatMassKg, 0.001)
        assertEquals(72.0, est.leanMassKg, 0.001)
        assertTrue(est.low <= 18.0 && est.high >= 24.0)
        assertEquals("Средний", est.category.title)
    }

    @Test
    fun categories() {
        assertEquals("Спортивный", BodyFatCalculator.category(Sex.MALE, 10.0).title)
        assertEquals("Подтянутый", BodyFatCalculator.category(Sex.FEMALE, 22.0).title)
        assertEquals("Повышенный", BodyFatCalculator.category(Sex.FEMALE, 35.0).title)
    }
}

class ProgressMathTest {

    private val start = LocalDate.of(2026, 1, 1)

    @Test
    fun slopeOfSteadyLoss() {
        val pts = (0..14).map { DatedValue(start.plusDays(it.toLong()), 100.0 - it / 7.0) }
        assertEquals(-1.0, ProgressMath.slopePerWeek(pts)!!, 0.0001)
    }

    @Test
    fun movingAverageSmooths() {
        val pts = listOf(
            DatedValue(start, 80.0),
            DatedValue(start.plusDays(1), 82.0),
            DatedValue(start.plusDays(2), 81.0),
        )
        val avg = ProgressMath.movingAverage(pts)
        assertEquals(81.0, avg.last().value, 0.0001)
    }

    @Test
    fun forecastTowardsGoal() {
        val date = ProgressMath.forecast(90.0, 80.0, -0.5, start)
        assertEquals(start.plusDays(140), date)
        assertNull(ProgressMath.forecast(90.0, 80.0, 0.5, start))
    }
}
