package app.porcia.domain.advice

import app.porcia.domain.ActivityLevel
import app.porcia.domain.DatedValue
import app.porcia.domain.DayIntake
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.Sex
import app.porcia.domain.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RecommendationsTest {

    private val today = LocalDate.of(2026, 12, 6)

    private fun input(
        profile: UserProfile,
        weights: List<DatedValue> = emptyList(),
        intake: List<DayIntake> = emptyList(),
        waist: Double? = null,
        startDaysAgo: Long = 60,
        expenditure: app.porcia.domain.RealExpenditure? = null,
    ) = AdviceInput(
        today = today,
        profile = profile,
        plan = NutritionCalculator.plan(profile, today),
        startDate = today.minusDays(startDaysAgo),
        startWeightKg = weights.firstOrNull()?.value ?: profile.weightKg,
        weights = weights,
        intake = intake,
        waist = waist?.let { DatedValue(today.minusDays(3), it) },
        lastMeasurement = waist?.let { today.minusDays(3) },
        expenditure = expenditure,
        calibratedOn = null,
    )

    private fun man(weight: Double, activity: ActivityLevel = ActivityLevel.SEDENTARY, target: Double = 85.0) = UserProfile(
        sex = Sex.MALE, age = 30, heightCm = 180.0, weightKg = weight, targetWeightKg = target,
        activity = activity, paceKgPerWeek = 0.5,
    )

    private fun week(kcal: Double, protein: Double, fat: Double, carbs: Double, days: Int = 7) =
        (1..days).map { DayIntake(today.minusDays(it.toLong()), kcal, protein, fat, carbs, 4) }

    @Test
    fun `indicators follow WHO and NICE thresholds`() {
        val r = Recommendations.build(input(man(108.0), waist = 110.0))
        val byName = r.indicators.associateBy { it.name }
        assertEquals("Ожирение I степени", byName.getValue("Индекс массы тела").verdict) // 33,3
        assertEquals(Level.HIGH_RISK, byName.getValue("Талия").level) // ≥ 102
        assertEquals("0,61", byName.getValue("Талия к росту").value)
        assertEquals(Level.HIGH_RISK, byName.getValue("Талия к росту").level)
        assertEquals(Level.GOOD, Norms.waistLevel(Sex.FEMALE, 79.0))
        assertEquals(Level.RISK, Norms.waistLevel(Sex.FEMALE, 84.0))
    }

    /** 24,98 показывается как «25» — и оценка должна быть как для 25, а веха «ИМТ ниже 25» ещё не взята. */
    @Test
    fun `bmi verdict matches the rounded number on screen`() {
        val p = UserProfile(
            sex = Sex.FEMALE, age = 32, heightCm = 168.0, weightKg = 70.5, targetWeightKg = 62.0,
            activity = ActivityLevel.LIGHT, paceKgPerWeek = 0.5,
        )
        val bmi = Recommendations.build(input(p)).indicators.first { it.name == "Индекс массы тела" }
        assertEquals("25", bmi.value)
        assertEquals(Level.WATCH, bmi.level)
        val projection = app.porcia.domain.Forecast.planProjection(p, 70.5, 74.0, today)
        val m = projection.milestones.first { it.title == "ИМТ ниже 25" }
        assertTrue("milestone ${m.weightKg}", m.weightKg < 70.45 && !m.reached)
        assertEquals("Нормальный вес", Norms.bmiClass(24.94).first)
    }

    /** Ест больше нормы, но реальный расход выше формулы и темп хороший — ругать за калории не за что. */
    @Test
    fun `over the norm is fine when the real expenditure covers it`() {
        val p = man(95.0)
        val plan = NutritionCalculator.plan(p, today)
        val eat = plan.targetKcal * 1.2
        val over = Recommendations.build(input(p, intake = week(eat, 150.0, 70.0, 250.0)))
        assertTrue(over.advice.any { it.id == "kcal_over" })
        val real = app.porcia.domain.RealExpenditure(
            kcal = (eat + 550).toInt(), formulaKcal = plan.formulaTdee, avgIntake = eat.toInt(),
            kgPerWeek = -0.5, days = 28, loggedDays = 26,
        )
        // Реальный расход появляется только вместе со взвешиваниями.
        val weights = (0..28 step 2).map { DatedValue(today.minusDays(28L - it), 97.0 - it * 0.5 / 7) }
        val fine = Recommendations.build(input(p, weights, week(eat, 150.0, 70.0, 250.0), expenditure = real))
        assertTrue(fine.advice.none { it.id == "kcal_over" })
        assertTrue(fine.advice.any { it.id == "calibrate" })
    }

    @Test
    fun `obesity without records puts health and weighing first, each in its place`() {
        val r = Recommendations.build(input(man(108.0)))
        val ids = r.advice.map { it.id }
        listOf("health_obesity", "weigh_now", "measure_waist").forEach { assertTrue("$it in $ids", it in ids) }
        assertTrue(r.advice.zipWithNext().all { (a, b) -> a.priority <= b.priority })
        val obesity = r.advice.first { it.id == "health_obesity" }
        assertTrue(obesity.text, "102,6 кг" in obesity.text) // −5% от 108
        assertEquals(NormSource.NICE_WEIGHT, obesity.source)
        assertEquals(listOf("health_obesity", "measure_waist"), r.at(AdvicePlace.BODY).map { it.id }.filter { it != "health_doctor" })
        assertEquals("weigh_now", r.at(AdvicePlace.PROGRESS).single().id)
        // Общих советов «на всякий случай» больше нет — только с поводом в данных.
        assertTrue(ids.none { it.startsWith("move_") || it == "sleep" || it == "water" || it == "diet_quality" })
    }

    @Test
    fun `food diary drives protein, fat and calorie advice`() {
        val p = man(95.0, ActivityLevel.MODERATE)
        val weights = (0..20).map { DatedValue(today.minusDays(20L - it), 96.0 - it * 0.05) }
        // 2700 ккал: белка 60 г, жиров 38% калорий — больше нормы, белка мало.
        val r = Recommendations.build(input(p, weights, week(2700.0, 60.0, 114.0, 290.0)))
        val ids = r.advice.map { it.id }
        assertTrue(ids.toString(), "protein" in ids && "fat_high" in ids && "kcal_over" in ids)
        assertEquals(7, r.week!!.loggedDays)
        assertEquals(38.0, r.week!!.fatShare, 0.5)
        assertTrue("log_more" !in ids)
    }

    @Test
    fun `too fast loss and missing records are flagged`() {
        val p = man(100.0, ActivityLevel.MODERATE)
        // −1,6 кг в неделю при весе 100 кг — больше 1% в неделю.
        val weights = (0..21).map { DatedValue(today.minusDays(21L - it), 105.0 - it * 1.6 / 7) }
        val r = Recommendations.build(input(p, weights, week(1800.0, 150.0, 60.0, 160.0, days = 2)))
        val ids = r.advice.map { it.id }
        assertTrue(ids.toString(), "pace_fast" in ids && "log_more" in ids)
        assertTrue("protein" !in ids) // по двум дням средние не считаем
    }

    @Test
    fun `healthy active person gets no urgent advice`() {
        val p = UserProfile(Sex.FEMALE, 28, 168.0, 60.0, 60.0, ActivityLevel.HIGH, 0.5)
        val weights = (0..14).map { DatedValue(today.minusDays(14L - it), 60.0) }
        val plan = NutritionCalculator.plan(p, today)
        val food = week(plan.targetKcal.toDouble(), plan.proteinG.toDouble(), plan.targetKcal * 0.28 / 9, plan.targetKcal * 0.5 / 4)
        val r = Recommendations.build(input(p, weights, food, waist = 70.0))
        assertTrue(r.advice.map { it.id }.toString(), r.advice.none { it.priority == Priority.HIGH })
        assertTrue(r.indicators.all { it.level == Level.GOOD })
        assertTrue(r.at(AdvicePlace.DIARY).isEmpty())
    }
}
