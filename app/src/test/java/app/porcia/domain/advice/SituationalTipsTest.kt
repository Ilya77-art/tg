package app.porcia.domain.advice

import app.porcia.domain.ActivityLevel
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.Sex
import app.porcia.domain.UserProfile
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.NutrientAnalysis
import app.porcia.domain.food.NutrientIntake
import app.porcia.domain.food.NutrientNorms
import app.porcia.domain.food.Nutrients
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class SituationalTipsTest {

    private val today = LocalDate.of(2026, 12, 6)
    private val woman = UserProfile(Sex.FEMALE, 32, 168.0, 70.5, 62.0, ActivityLevel.LIGHT, 0.5)
    private val plan = NutritionCalculator.plan(woman, today)
    private val noon = LocalTime.of(13, 0)

    private fun food(
        kcal: Double,
        protein: Double = 0.0,
        fat: Double = 0.0,
        carbs: Double = 0.0,
        vararg micros: Pair<Nutrient, Double>,
    ) = EatenFood("еда", kcal, protein, fat, carbs, Nutrients.of(*micros))

    @Test
    fun `ordinary meal in the middle of the day says nothing`() {
        val oatmeal = food(350.0, 12.0, 9.0, 55.0, Nutrient.FIBER to 5.0, Nutrient.SUGARS to 14.0)
        assertNull(SituationalTips.afterAdd(oatmeal, emptyList(), plan, noon))
    }

    @Test
    fun `crossing the calorie target is noticed once`() {
        val before = listOf(food(plan.targetKcal - 100.0, 60.0, 40.0, 150.0))
        val small = SituationalTips.afterAdd(food(150.0, 3.0, 5.0, 20.0), before, plan, noon)!!
        assertEquals("kcal_reached", small.id)
        val big = SituationalTips.afterAdd(food(600.0, 10.0, 30.0, 60.0), before, plan, noon)!!
        assertEquals("kcal_over", big.id)
        assertTrue(big.title, "500" in big.title)
        // Уже показали сегодня — второй раз не повторяем, берём следующую подходящую или ничего.
        assertTrue(SituationalTips.afterAdd(food(600.0, 10.0, 30.0, 60.0), before, plan, noon, skip = setOf("kcal_over"))?.id != "kcal_over")
    }

    @Test
    fun `sweet drink is flagged but fruit and yogurt are not`() {
        val cola = food(210.0, 0.0, 0.0, 53.0, Nutrient.SUGARS to 53.0)
        val tip = SituationalTips.afterAdd(cola, emptyList(), plan, noon)!!
        assertEquals("sugar", tip.id)
        assertTrue(tip.text, "напит" in tip.text)

        // Два банана: сахара много, но с клетчаткой — это не добавленный сахар.
        val bananas = food(240.0, 3.0, 1.0, 54.0, Nutrient.SUGARS to 33.0, Nutrient.FIBER to 7.0)
        assertTrue(SituationalTips.afterAdd(bananas, emptyList(), plan, noon)?.id != "sugar")
        // Йогурт: сахар молочный, белка много.
        val yogurt = food(180.0, 10.0, 5.0, 24.0, Nutrient.SUGARS to 22.0)
        assertTrue(SituationalTips.afterAdd(yogurt, emptyList(), plan, noon)?.id != "sugar")
    }

    @Test
    fun `salt, alcohol and late heavy meals`() {
        val sausage = food(330.0, 13.0, 30.0, 2.0, Nutrient.SODIUM to 1400.0)
        assertEquals("salt", SituationalTips.afterAdd(sausage, emptyList(), plan, noon)!!.id)
        val wine = food(250.0, 0.0, 0.0, 8.0, Nutrient.ALCOHOL to 30.0)
        assertEquals("alcohol", SituationalTips.afterAdd(wine, emptyList(), plan, noon)!!.id)
        val pizza = food(800.0, 30.0, 32.0, 90.0)
        assertEquals("late_heavy", SituationalTips.afterAdd(pizza, emptyList(), plan, LocalTime.of(22, 30))!!.id)
        // Днём та же пицца — не «поздний ужин» (может быть другой повод, например белок).
        assertTrue(SituationalTips.afterAdd(pizza, emptyList(), plan, noon)?.id != "late_heavy")
    }

    @Test
    fun `protein gap with little room left suggests concrete portions that fit`() {
        // Съедено почти всё, а белка мало: до нормы ~400 ккал, не хватает 50+ г белка.
        val before = listOf(food(plan.targetKcal - 400.0 - 150.0, plan.proteinG - 60.0, 40.0, 150.0))
        val tip = SituationalTips.afterAdd(food(150.0, 3.0, 4.0, 25.0), before, plan, LocalTime.of(15, 0))!!
        assertEquals("protein_plan", tip.id)
        assertTrue(tip.text, "творога" in tip.text && "ккал" in tip.text)
        val ideas = SituationalTips.proteinIdeas(30.0, 170.0)!!
        assertTrue(ideas, "творога" !in ideas && "грудки" in ideas) // 200 г творога = 242 ккал — не помещается
        assertNull(SituationalTips.proteinIdeas(30.0, 50.0))
    }

    @Test
    fun `reaching protein is praised`() {
        val before = listOf(food(800.0, plan.proteinG - 20.0, 20.0, 80.0))
        val tip = SituationalTips.afterAdd(food(200.0, 30.0, 5.0, 5.0), before, plan, noon)!!
        assertEquals("protein_done", tip.id)
        assertEquals(TipTone.GOOD, tip.tone)
    }

    @Test
    fun `day review gives a verdict and concrete steps for tomorrow`() {
        val day = listOf(
            food(plan.targetKcal * 0.7, 20.0, 40.0, 110.0, Nutrient.FIBER to 4.0, Nutrient.SUGARS to 70.0, Nutrient.SODIUM to 2600.0),
            food(plan.targetKcal * 0.5, 15.0, 30.0, 90.0, Nutrient.FIBER to 3.0, Nutrient.SUGARS to 10.0, Nutrient.SODIUM to 500.0),
        )
        val report = NutrientAnalysis.report(
            day.map { NutrientIntake(today.toEpochDay(), it.kcal, it.micros.encode()) },
            NutrientNorms.forPerson(woman.sex, woman.age, plan.targetKcal.toDouble()),
        )
        val review = SituationalTips.dayReview(day, plan, report)!!
        assertEquals(TipTone.CAUTION, review.tone)
        assertTrue(review.headline, review.headline.startsWith("Сверх нормы"))
        val ids = review.tips.map { it.id }
        assertEquals(listOf("day_protein", "day_sugar", "day_salt"), ids)
        assertTrue(review.tips.size <= 3)
    }

    @Test
    fun `a good day is praised and an unfinished one is not scolded`() {
        val good = listOf(food(plan.targetKcal.toDouble(), plan.proteinG.toDouble(), plan.fatG.toDouble(), plan.carbsG.toDouble()))
        val review = SituationalTips.dayReview(good, plan, null)!!
        assertEquals(TipTone.GOOD, review.tone)
        assertEquals("day_protein_ok", review.tips.single().id)

        // +5%: в пределах точности — не «в норме» (тарелка показывает «сверх»), но и не упрёк.
        val bitOver = listOf(food(plan.targetKcal * 1.05, plan.proteinG.toDouble(), plan.fatG.toDouble(), plan.carbsG.toDouble()))
        val bitOverReview = SituationalTips.dayReview(bitOver, plan, null)!!
        assertEquals(TipTone.GOOD, bitOverReview.tone)
        assertTrue(bitOverReview.headline, bitOverReview.headline.startsWith("Чуть больше нормы: +"))

        val half = listOf(food(plan.targetKcal * 0.5, plan.proteinG * 0.5, 20.0, 60.0))
        val todayReview = SituationalTips.dayReview(half, plan, null, isToday = true)!!
        assertTrue(todayReview.headline, todayReview.headline.startsWith("Пока"))
        val past = SituationalTips.dayReview(half, plan, null, isToday = false)!!
        assertTrue(past.headline, past.headline.startsWith("Меньше нормы"))
        assertNull(SituationalTips.dayReview(emptyList(), plan, null))
    }

    @Test
    fun `weekly pattern is added once and not duplicated`() {
        val weeklyProtein = Advice("protein", AdvicePlace.DIARY, Priority.MEDIUM, "Белка 60 г из 110 г", "…", NormSource.ISSN_PROTEIN)
        val weeklyFat = Advice("fat_high", AdvicePlace.DIARY, Priority.MEDIUM, "Жиров 38% калорий", "…", NormSource.EFSA)
        val lowProtein = listOf(food(plan.targetKcal.toDouble(), 30.0, 50.0, 200.0))
        val review = SituationalTips.dayReview(lowProtein, plan, null, listOf(weeklyProtein, weeklyFat))!!
        assertEquals(listOf("day_protein", "week_fat_high"), review.tips.map { it.id })
        assertNotNull(review.tips.last().title.removePrefix("За неделю: ").takeIf { it.startsWith("жиров") })
    }
}
