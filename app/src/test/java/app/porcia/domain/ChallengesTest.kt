package app.porcia.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengesTest {

    private fun e(name: String, grams: Double = 100.0, kcal: Double = 100.0, protein: Double = 0.0, fiber: Double? = null, sugars: Double? = null) =
        Eaten(name, grams, kcal, protein, fiber, sugars)

    @Test
    fun encodesAndDecodes() {
        val list = listOf(Challenge(ChallengeKind.PROTEIN, 20000, 7), Challenge(ChallengeKind.VEGGIES, 20001, 14))
        assertEquals(list, Challenge.decode(Challenge.encode(list)))
        // Мусор и неизвестные челленджи из будущих версий пропускаем.
        assertEquals(list.take(1), Challenge.decode("PROTEIN:20000:7;NEW_ONE:1:7;broken"))
        assertEquals(emptyList<Challenge>(), Challenge.decode(null))
    }

    @Test
    fun proteinDaysAreCountedAgainstThePlan() {
        val c = Challenge(ChallengeKind.PROTEIN, 100, 7)
        val byDay = mapOf(
            100L to listOf(e("Творог", protein = 60.0), e("Курица", protein = 55.0)),
            101L to listOf(e("Гречка", protein = 12.0)),
            // 102 — ничего не записано
            103L to listOf(e("Омлет", protein = 50.0)),
        )
        val p = Challenges.progress(c, byDay, today = 103, kcalTarget = 1800, proteinTarget = 110)
        assertEquals(listOf(DayMark.DONE, DayMark.MISSED, DayMark.EMPTY, DayMark.TODAY, DayMark.AHEAD, DayMark.AHEAD, DayMark.AHEAD), p.days.map { it.mark })
        assertEquals(1, p.done)
        assertEquals(4, p.dayNumber)
        assertEquals(50.0, p.today!!, 1e-9)
        assertEquals(110.0, p.goal!!, 1e-9)
        assertFalse(p.finished)
    }

    @Test
    fun todayCountsAsSoonAsTheGoalIsReached() {
        val c = Challenge(ChallengeKind.PROTEIN, 100, 7)
        val p = Challenges.progress(c, mapOf(100L to listOf(e("Курица", protein = 120.0))), 100, 1800, 110)
        assertEquals(DayMark.DONE, p.days[0].mark)
    }

    @Test
    fun caloriesInRangeAreJudgedOnlyAfterTheDay() {
        val c = Challenge(ChallengeKind.ON_TARGET, 100, 7)
        val byDay = mapOf(
            100L to listOf(e("Обед", kcal = 1700.0)), // 94 % — в норме
            101L to listOf(e("Обед", kcal = 2100.0)), // 117 % — перебор
            102L to listOf(e("Обед", kcal = 1000.0)), // 56 % — слишком мало
            103L to listOf(e("Обед", kcal = 1800.0)), // сегодня — ещё не итог
        )
        val p = Challenges.progress(c, byDay, 103, 1800, 110)
        assertEquals(listOf(DayMark.DONE, DayMark.MISSED, DayMark.MISSED, DayMark.TODAY), p.days.take(4).map { it.mark })
    }

    @Test
    fun sweetDrinkBreaksTheDayAtOnce() {
        val c = Challenge(ChallengeKind.NO_SWEET_DRINKS, 100, 14)
        val byDay = mapOf(
            100L to listOf(e("Кофе с молоком"), e("Борщ")),
            101L to listOf(e("Coca-Cola", grams = 330.0)),
            102L to listOf(e("Сок апельсиновый", grams = 200.0)),
        )
        val p = Challenges.progress(c, byDay, 102, 1800, 110)
        assertEquals(listOf(DayMark.DONE, DayMark.MISSED, DayMark.MISSED), p.days.take(3).map { it.mark })
        assertEquals("Сок апельсиновый", p.slip)
        val clean = Challenges.progress(c, mapOf(102L to listOf(e("Чай"))), 102, 1800, 110)
        assertEquals(DayMark.TODAY, clean.days[2].mark)
        assertNull(clean.slip)
    }

    @Test
    fun whatCountsAsASweetDrink() {
        assertTrue(FoodKinds.sweetDrink(e("Лимонад «Буратино»", 500.0)))
        assertTrue(FoodKinds.sweetDrink(e("Морс клюквенный", 250.0)))
        assertTrue(FoodKinds.sweetDrink(e("Чай с сахаром", 250.0)))
        assertTrue(FoodKinds.sweetDrink(e("Энергетик Adrenaline", 250.0)))
        assertFalse(FoodKinds.sweetDrink(e("Coca-Cola Zero", 330.0)))
        assertFalse(FoodKinds.sweetDrink(e("Томатный сок", 200.0)))
        assertFalse(FoodKinds.sweetDrink(e("Лимонный сок", 10.0)))
        assertFalse(FoodKinds.sweetDrink(e("Колбаса докторская", 50.0)))
        assertFalse(FoodKinds.sweetDrink(e("Сахар-рафинад", 10.0)))
        // Сахара известны и их почти нет — не сладкий напиток.
        assertFalse(FoodKinds.sweetDrink(e("Квас домашний", 500.0, sugars = 5.0)))
    }

    @Test
    fun produceGramsFollowWho() {
        assertEquals(150.0, FoodKinds.produceGrams("Огурцы свежие", 150.0), 1e-9)
        assertEquals(180.0, FoodKinds.produceGrams("Яблоко", 180.0), 1e-9)
        assertEquals(80.0, FoodKinds.produceGrams("Салат листовой", 80.0), 1e-9)
        // Картофель, сок, варенье и йогурт с клубникой — не овощи и не фрукты.
        assertEquals(0.0, FoodKinds.produceGrams("Картофель отварной", 200.0), 1e-9)
        assertEquals(0.0, FoodKinds.produceGrams("Сок яблочный", 200.0), 1e-9)
        assertEquals(0.0, FoodKinds.produceGrams("Варенье клубничное", 30.0), 1e-9)
        assertEquals(0.0, FoodKinds.produceGrams("Йогурт клубника", 120.0), 1e-9)
        assertEquals(0.0, FoodKinds.produceGrams("Сливки 10%", 50.0), 1e-9)
        assertEquals(0.0, FoodKinds.produceGrams("Колбаса", 50.0), 1e-9)
        // В блюдах — только доля овощей.
        assertEquals(160.0, FoodKinds.produceGrams("Салат из помидоров и огурцов", 200.0), 1e-9)
        assertEquals(100.0, FoodKinds.produceGrams("Салат с курицей и овощами", 200.0), 1e-9)
        assertEquals(75.0, FoodKinds.produceGrams("Борщ", 250.0), 1e-9)
        assertEquals(50.0, FoodKinds.produceGrams("Оливье", 200.0), 1e-9)
    }

    @Test
    fun veggiesAndFiberAddUpOverTheDay() {
        val veg = Challenges.progress(
            Challenge(ChallengeKind.VEGGIES, 100, 14),
            mapOf(100L to listOf(e("Яблоко", 180.0), e("Огурец", 120.0), e("Помидор", 120.0))),
            101, 1800, 110,
        )
        assertEquals(DayMark.DONE, veg.days[0].mark)
        assertEquals(420.0, veg.days[0].value!!, 1e-9)

        val fiber = Challenges.progress(
            Challenge(ChallengeKind.FIBER, 100, 7),
            mapOf(100L to listOf(e("Овсянка", fiber = 8.0), e("Чечевица", fiber = 12.0), e("Хлеб", fiber = null))),
            101, 1800, 110,
        )
        assertEquals(DayMark.MISSED, fiber.days[0].mark)
        assertEquals(20.0, fiber.days[0].value!!, 1e-9)
    }

    @Test
    fun finishedChallenge() {
        val c = Challenge(ChallengeKind.PROTEIN, 100, 7)
        val byDay = (100L..106L).associateWith { listOf(e("Курица", protein = 120.0)) }
        val p = Challenges.progress(c, byDay, 110, 1800, 110)
        assertTrue(p.finished)
        assertTrue(p.perfect)
        assertEquals(7, p.dayNumber)
        assertNull(p.today)
    }
}
