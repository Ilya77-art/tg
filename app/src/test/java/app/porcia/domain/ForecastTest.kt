package app.porcia.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.sin

class ForecastTest {

    private val today = LocalDate.of(2026, 12, 6)

    private fun profile(weight: Double = 90.0, target: Double = 80.0, bf: Double? = null) = UserProfile(
        sex = Sex.MALE, age = 35, heightCm = 180.0, weightKg = weight, targetWeightKg = target,
        activity = ActivityLevel.LIGHT, paceKgPerWeek = 0.5, bodyFatPercent = bf,
    )

    /** Вес снижается ровно на 0,5 кг в неделю (с колебаниями воды), едим 2000 ккал: расход = 2000 + 550. */
    @Test
    fun `real expenditure adds the energy of weight change to intake`() {
        val weights = (0..28).map { d ->
            DatedValue(today.minusDays(28L - d), 90.0 - 0.5 / 7 * d + 0.3 * sin(d * 1.3))
        }
        val intake = (1..28).map { DayIntake(today.minusDays(it.toLong()), 2000.0, 120.0, 60.0, 220.0, 4) }
        val e = Forecast.realExpenditure(today, weights, intake, formulaTdee = 2300)!!
        assertTrue("kcal ${e.kcal}", e.kcal in 2480..2620)
        assertEquals(2000, e.avgIntake)
        assertTrue(e.kgPerWeek in -0.6..-0.4)
        assertEquals(e.kcal / 2300.0, e.calibration, 1e-9)
    }

    @Test
    fun `real expenditure needs enough records`() {
        val weights = (0..28 step 7).map { DatedValue(today.minusDays(28L - it), 90.0 - it * 0.07) }
        val sparse = (1..28 step 4).map { DayIntake(today.minusDays(it.toLong()), 1900.0, 100.0, 60.0, 200.0, 3) }
        assertNull(Forecast.realExpenditure(today, weights, sparse, 2300))
        // Записано всё, но так мало, что это явно неполный дневник.
        val partial = (1..28).map { DayIntake(today.minusDays(it.toLong()), 600.0, 30.0, 20.0, 70.0, 1) }
        assertNull(Forecast.realExpenditure(today, weights, partial, 2300))
    }

    /** Первые 2 недели диеты вес падает за счёт воды — эти дни в расход не идут. */
    @Test
    fun `real expenditure skips the water weeks at the start`() {
        // Первые 14 дней −2 кг воды сверху к жиру, потом ровно −0,5 кг в неделю.
        val weights = (0..28).map { d ->
            val water = if (d < 14) 2.0 * d / 14 else 2.0
            DatedValue(today.minusDays(28L - d), 90.0 - 0.5 / 7 * d - water)
        }
        val intake = (1..28).map { DayIntake(today.minusDays(it.toLong()), 2000.0, 120.0, 60.0, 220.0, 4) }
        val naive = Forecast.realExpenditure(today, weights, intake, 2300)!!
        val start = today.minusDays(28)
        val fair = Forecast.realExpenditure(today, weights, intake, 2300, notBefore = start.plusDays(14))!!
        assertTrue("naive ${naive.kcal}", naive.kcal > 2700)
        assertTrue("fair ${fair.kcal}", fair.kcal in 2500..2600)
    }

    @Test
    fun `trend gives a date and a range around it`() {
        val weights = (0..27).map { d -> DatedValue(today.minusDays(27L - d), 85.0 - 0.6 / 7 * d + 0.4 * sin(d * 2.1)) }
        val f = Forecast.trend(weights, targetKg = 80.0, today = today)!!
        assertEquals(-0.6, f.kgPerWeek, 0.15)
        val date = f.date!!
        val weeks = ChronoUnit.DAYS.between(today, date) / 7.0
        assertTrue("weeks $weeks", weeks in 4.0..8.0)
        assertTrue(!f.earliest!!.isAfter(date) && !f.latest!!.isBefore(date))
        // Вес растёт, а цель ниже — даты нет.
        val up = weights.map { it.copy(value = 170 - it.value) }
        assertNull(Forecast.trend(up, 80.0, today)!!.date)
    }

    @Test
    fun `plan projection reaches the goal with milestones on the way`() {
        val pr = Forecast.planProjection(profile(weight = 100.0, target = 80.0, bf = 30.0), 100.0, startWeightKg = 106.0, today = today)
        val goal = pr.goalDate!!
        assertEquals(80.0, pr.points.last().value, 1e-9)
        assertTrue(pr.points.zipWithNext().all { (a, b) -> b.value < a.value })
        // 20 кг по 0,5 кг в неделю — около 40 недель.
        val weeks = ChronoUnit.DAYS.between(today, goal) / 7.0
        assertTrue("weeks $weeks", weeks in 36.0..46.0)
        val titles = pr.milestones.map { it.title }
        assertEquals(listOf("−5% от начального веса", "ИМТ ниже 30", "−10% от начального веса", "ИМТ ниже 25", "Цель"), titles)
        assertTrue(pr.milestones.zipWithNext().all { (a, b) -> a.weightKg >= b.weightKg })
        assertTrue(pr.milestones.first().reached) // 100 кг уже ниже 100,7 (−5% от 106)
        assertTrue(pr.milestones.drop(1).all { !it.reached && it.date != null && !it.date!!.isAfter(goal) })
        // По модели Форбса при 30 кг жира он даёт около двух третей потерь: к 80 кг — около 20%.
        assertTrue("fat ${pr.bodyFatAtGoal}", pr.bodyFatAtGoal!! in 18.5..22.5)
        assertEquals(pr.points[4].value, pr.weightAt(pr.points[4].date)!!, 1e-9)
    }

    @Test
    fun `calibration changes expenditure and the norm`() {
        val base = NutritionCalculator.plan(profile())
        val tuned = NutritionCalculator.plan(profile().copy(tdeeCalibration = 1.1))
        assertEquals(base.formulaTdee, tuned.formulaTdee)
        assertEquals(base.formulaTdee * 1.1, tuned.tdee.toDouble(), 2.0)
        assertTrue(tuned.targetKcal > base.targetKcal)
        assertTrue(tuned.notes.any { "+10%" in it })
        assertTrue(base.notes.none { "уточнён" in it })
    }
}
