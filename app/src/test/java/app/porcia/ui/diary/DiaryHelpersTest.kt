package app.porcia.ui.diary

import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.domain.food.CatalogFood
import app.porcia.domain.food.FoodCatalog
import app.porcia.ui.diaryToday
import app.porcia.ui.isAfterMidnight
import app.porcia.ui.pillDate
import app.porcia.ui.spokenDate
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiaryHelpersTest {
    private val catalog = FoodCatalog(
        listOf(
            CatalogFood("tvorog", "Творог 5%", 121.0, 17.2, 5.0, 1.8, 180.0),
            CatalogFood("chicken_breast", "Куриная грудка отварная", 137.0, 29.8, 1.8, 0.5, 150.0),
            CatalogFood("veg_salad", "Салат из свежих овощей", 60.0, 1.0, 4.5, 4.0, 200.0),
            CatalogFood("boiled_egg", "Яйцо варёное", 155.0, 12.6, 10.6, 1.1, 55.0),
        ),
    )

    private fun e(name: String, kcal: Double, at: Long, grams: Double = 100.0) = FoodEntryEntity(
        epochDay = 0, meal = Meal.LUNCH, name = name, grams = grams, kcal = kcal, protein = 1.0, fat = 1.0, carbs = 1.0,
        source = FoodSource.MANUAL, createdAt = at,
    )

    @Test
    fun startersFillInWhenOwnFoodsAreFew() {
        val q = quickFoods(listOf(e("Кефир 1%", 100.0, 1), e("кефир 1%", 120.0, 2), e("Суп", 200.0, 3)), catalog)
        // Кефир записан дважды — первым, с последней порцией; суп один раз — не предлагается.
        assertEquals("кефир 1%", q.first().name)
        assertEquals(120.0, q.first().kcal, 0.0)
        assertEquals(listOf("Творог", "Куриная грудка", "Салат", "Яйцо"), q.drop(1).map { it.label })
        // Порция справочника: творог 180 г — 218 ккал.
        val tvorog = q[1]
        assertEquals(180.0, tvorog.grams, 0.0)
        assertEquals(121.0 * 1.8, tvorog.kcal, 1e-9)
    }

    @Test
    fun ownFoodsOnlyWhenThereAreEnough() {
        val recent = listOf("Овсянка", "Кофе", "Яблоко").flatMapIndexed { i, n -> List(3 - i + 1) { k -> e(n, 50.0, (i * 10 + k).toLong()) } }
        val q = quickFoods(recent, catalog)
        assertEquals(listOf("Овсянка", "Кофе", "Яблоко"), q.map { it.label })
    }

    @Test
    fun longNamesAreCutAtWord() {
        assertEquals("Куриная грудка…", chipLabel("Куриная грудка отварная без кожи", max = 18))
        assertEquals("Творог", chipLabel("  Творог "))
    }

    @Test
    fun quickFoodBecomesEntry() {
        val f = QuickFood("Творог", "Творог 5%", 180.0, 218.0, 31.0, 9.0, 3.2, barcode = "4600000000001")
        val entry = f.entry(LocalDate.of(2026, 12, 8), Meal.SNACK)
        assertEquals(LocalDate.of(2026, 12, 8).toEpochDay(), entry.epochDay)
        assertEquals(Meal.SNACK, entry.meal)
        assertEquals(FoodSource.BARCODE, entry.source)
        assertEquals("4600000000001", entry.barcode)
    }

    @Test
    fun spokenPhraseBecomesQuery() {
        assertEquals(Spoken("творога", Meal.BREAKFAST), spokenQuery("Я съел на завтрак 200 грамм творога"))
        assertEquals(Spoken("гречка с курицей", Meal.DINNER), spokenQuery("на ужин гречка с курицей"))
        assertEquals(Spoken("кофе с молоком", null), spokenQuery("выпила кофе с молоком."))
        // Ничего не осталось — ищем по сказанному как есть.
        assertEquals("200 грамм", spokenQuery("200 грамм").query)
        assertNull(spokenQuery("банан").meal)
    }

    @Test
    fun emojiByName() {
        assertEquals("🥣", foodEmoji("Овсянка на молоке с бананом"))
        assertEquals("🍲", foodEmoji("Борщ со сметаной"))
        assertEquals("🍞", foodEmoji("Хлеб ржаной"))
        assertEquals("🍇", foodEmoji("Виноград"))
        assertEquals("🍷", foodEmoji("Вино красное"))
        assertEquals("☕", foodEmoji("Кофе с молоком"))
        assertEquals("🍽️", foodEmoji("Что-то новое"))
        // «Сырая» — не сыр.
        assertEquals("🥕", foodEmoji("Морковь сырая"))
        assertEquals("🧀", foodEmoji("Сыр российский"))
        // «Яйца куриные» — яйца, а не курица; «Филе куриное» — курица.
        assertEquals("🥚", foodEmoji("Яйца куриные С1"))
        assertEquals("🍗", foodEmoji("Филе грудки куриное"))
    }

    @Test
    fun datePill() {
        val today = LocalDate.of(2026, 12, 8)
        assertEquals("Сегодня", pillDate(today, today))
        assertEquals("Вчера", pillDate(today.minusDays(1), today))
        assertEquals("Вс, 6 дек", pillDate(today.minusDays(2), today))
        assertEquals("8 дек", pillDate(today, today, compact = true))
        assertEquals("7 дек", pillDate(today.minusDays(1), today, compact = true))
        // 1 января вчерашний день — «Вчера», хоть год и другой.
        assertEquals("Вчера", pillDate(LocalDate.of(2025, 12, 31), LocalDate.of(2026, 1, 1)))
        assertEquals("31 дек 2025", pillDate(LocalDate.of(2025, 12, 31), today))
        assertEquals("Сегодня, 8 декабря", spokenDate(today, today))
        assertEquals("Вчера, 7 декабря", spokenDate(today.minusDays(1), today))
        assertTrue(spokenDate(LocalDate.of(2025, 5, 1), today).endsWith("2025"))
    }

    @Test
    fun diaryDayStartsAtFour() {
        val day = LocalDate.of(2026, 12, 10)
        assertEquals(day.minusDays(1), diaryToday(day.atTime(0, 0)))
        assertEquals(day.minusDays(1), diaryToday(day.atTime(3, 59, 59)))
        assertEquals(day, diaryToday(day.atTime(4, 0)))
        assertEquals(day, diaryToday(day.atTime(23, 59)))
        // 1 января в 01:00 — ещё 31 декабря прошлого года.
        assertEquals(LocalDate.of(2025, 12, 31), diaryToday(LocalDate.of(2026, 1, 1).atTime(1, 0)))
        assertTrue(isAfterMidnight(java.time.LocalTime.of(3, 59)))
        assertTrue(!isAfterMidnight(java.time.LocalTime.of(4, 0)))
    }
}
