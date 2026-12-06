package app.porcia.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NutritionCalculatorTest {

    private val today = LocalDate.of(2026, 1, 1)

    @Test
    fun mifflinMale() {
        assertEquals(1880.0, NutritionCalculator.mifflinStJeor(Sex.MALE, 30, 180.0, 90.0), 0.01)
    }

    @Test
    fun mifflinFemale() {
        assertEquals(1420.25, NutritionCalculator.mifflinStJeor(Sex.FEMALE, 30, 165.0, 70.0), 0.01)
    }

    @Test
    fun katchUsesLeanMass() {
        assertEquals(1828.0, NutritionCalculator.katchMcArdle(90.0, 25.0), 0.01)
    }

    @Test
    fun weightLossPlan() {
        val plan = NutritionCalculator.plan(
            UserProfile(Sex.MALE, 30, 180.0, 90.0, 80.0, ActivityLevel.MODERATE, 0.5),
            today,
        )
        assertEquals(GoalType.LOSE, plan.goal)
        assertEquals(BmrMethod.MIFFLIN, plan.bmrMethod)
        assertEquals(1880, plan.bmr)
        assertEquals(2914, plan.tdee)
        assertEquals(550, plan.dailyDelta)
        assertEquals(2360, plan.targetKcal)
        assertEquals(0.5, plan.actualPaceKgPerWeek, 0.001)
        assertEquals(20, plan.weeksToGoal)
        assertEquals(today.plusWeeks(20), plan.goalDate)
        // ИМТ 27,8 → белок считается от веса при ИМТ 25 (81 кг)
        assertEquals(146, plan.proteinG)
        assertEquals(73, plan.fatG)
        assertEquals(279, plan.carbsG)
        assertTrue(plan.notes.isEmpty())
    }

    @Test
    fun deficitIsCappedAndFloorApplied() {
        val plan = NutritionCalculator.plan(
            UserProfile(Sex.FEMALE, 50, 155.0, 60.0, 50.0, ActivityLevel.SEDENTARY, 1.0),
            today,
        )
        assertEquals(1200, plan.targetKcal)
        assertTrue(plan.actualPaceKgPerWeek < 0.2)
        assertEquals(2, plan.notes.size)
    }

    @Test
    fun bodyFatSwitchesToKatch() {
        val plan = NutritionCalculator.plan(
            UserProfile(Sex.MALE, 30, 180.0, 90.0, 80.0, ActivityLevel.MODERATE, 0.5, bodyFatPercent = 25.0),
            today,
        )
        assertEquals(BmrMethod.KATCH, plan.bmrMethod)
        assertEquals(1828, plan.bmr)
        // 2,2 г на кг сухой массы (67,5 кг)
        assertEquals(149, plan.proteinG)
    }

    @Test
    fun maintenanceHasNoDeadline() {
        val plan = NutritionCalculator.plan(
            UserProfile(Sex.FEMALE, 30, 165.0, 60.0, 60.0, ActivityLevel.LIGHT, 0.5),
            today,
        )
        assertEquals(GoalType.MAINTAIN, plan.goal)
        assertEquals(0, plan.dailyDelta)
        assertNull(plan.weeksToGoal)
    }

    @Test
    fun gainIsCapped() {
        val plan = NutritionCalculator.plan(
            UserProfile(Sex.MALE, 25, 180.0, 65.0, 75.0, ActivityLevel.SEDENTARY, 1.0),
            today,
        )
        assertEquals(GoalType.GAIN, plan.goal)
        assertTrue(plan.dailyDelta < 0)
        assertTrue(plan.targetKcal > plan.tdee)
    }

    @Test
    fun lowTargetBmiIsFlagged() {
        val plan = NutritionCalculator.plan(
            UserProfile(Sex.FEMALE, 25, 170.0, 60.0, 50.0, ActivityLevel.MODERATE, 0.5),
            today,
        )
        assertTrue(plan.notes.any { it.contains("ниже нормы") })
    }
}
