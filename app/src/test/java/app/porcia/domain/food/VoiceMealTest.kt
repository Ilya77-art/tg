package app.porcia.domain.food

import app.porcia.domain.food.VoiceMeal.MealWord
import app.porcia.domain.food.VoiceMeal.Role
import app.porcia.domain.food.VoiceMeal.Unit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceMealTest {
    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    private fun items(said: String) = VoiceMeal.parse(said).items.map { i -> i.words.joinToString(" ") { it.norm } to i.amount }

    @Test
    fun `splits a phrase into dishes with amounts`() {
        assertEquals(
            listOf("гречка" to VoiceMeal.Amount(200.0, Unit.GRAM), "котлета" to null),
            items("гречка 200 грамм и котлета"),
        )
        // Запятых распознавание не ставит: второе количество начинает новое блюдо.
        assertEquals(
            listOf("гречки" to VoiceMeal.Amount(200.0, Unit.GRAM), "котлеты" to VoiceMeal.Amount(100.0, Unit.GRAM)),
            items("200 грамм гречки 100 грамм котлеты"),
        )
        assertEquals(
            listOf("гречка" to VoiceMeal.Amount(200.0, Unit.GRAM), "котлета" to VoiceMeal.Amount(2.0, Unit.COUNT)),
            items("гречка 200 грамм котлета две"),
        )
    }

    @Test
    fun `understands number words, containers and halves`() {
        assertEquals(listOf("творога" to VoiceMeal.Amount(150.0, Unit.GRAM)), items("сто пятьдесят грамм творога"))
        assertEquals(
            listOf("молока" to VoiceMeal.Amount(1.0, Unit.GLASS), "борща" to VoiceMeal.Amount(0.5, Unit.PLATE)),
            items("стакан молока, полтарелки борща"),
        )
        assertEquals(listOf("меда" to VoiceMeal.Amount(1.0, Unit.TEASPOON)), items("я съел чайную ложку мёда"))
        assertEquals(listOf("риса" to VoiceMeal.Amount(2.5, Unit.SPOON)), items("две с половиной ложки риса"))
        // «Без сахара» — не еда; «грамм» без числа — не количество.
        assertEquals(listOf("кофе" to null), items("кофе без сахара"))
    }

    @Test
    fun `finds the meal and drops filler words`() {
        val p = VoiceMeal.parse("Я сегодня на завтрак съел два яйца и кофе с молоком")
        assertEquals(MealWord.BREAKFAST, p.meal)
        assertEquals(listOf("яйца" to VoiceMeal.Amount(2.0, Unit.COUNT), "кофе с молоком" to null), p.items.map { i -> i.words.joinToString(" ") { it.norm } to i.amount })
        assertEquals(MealWord.DINNER, VoiceMeal.parse("за ужином плов").meal)
        assertNull(VoiceMeal.parse("плов").meal)
    }

    @Test
    fun `matches dishes in the catalog and counts grams`() {
        val r = VoiceMeal.understand("гречка 200 грамм и две котлеты", catalog)
        assertEquals(listOf("buckwheat", "kotleta"), r.lines.map { it.food?.catalogId })
        assertEquals(listOf(200.0, 240.0), r.lines.map { it.grams })

        val eggs = VoiceMeal.understand("на завтрак два яйца и кофе с молоком", catalog)
        assertEquals(MealWord.BREAKFAST, eggs.meal)
        assertEquals("латте — «кофе с молоком» целиком", "latte", eggs.lines[1].food?.catalogId)
        assertEquals(110.0, eggs.lines[0].grams, 0.1)

        val glass = VoiceMeal.understand("стакан молока", catalog)
        assertEquals(250.0, glass.lines.single().grams, 0.1)
        assertTrue(glass.lines.single().food!!.name.startsWith("Молоко"))
    }

    @Test
    fun `splits on «с» only when the whole phrase is not a dish, and keeps only the words it used`() {
        val r = VoiceMeal.understand("гречка с котлетой", catalog)
        assertEquals(listOf("buckwheat", "kotleta"), r.lines.map { it.food?.catalogId })

        val said = "я съел домашний борщ"
        val b = VoiceMeal.understand(said, catalog)
        assertEquals("borscht", b.lines.single().food?.catalogId)
        val food = b.marks.filter { it.role == Role.FOOD }.map { said.substring(it.start, it.end) }
        assertEquals("в подсветку попало только нужное слово", listOf("борщ"), food)
    }

    @Test
    fun `prefers own foods but not by a loose prefix`() {
        val mine = listOf(
            VoiceMeal.Food("Сырники со сметаной", 220.0, 12.0, 10.0, 20.0, 200.0),
            VoiceMeal.Food("Творог 5% Простоквашино", 121.0, 17.0, 5.0, 2.0, 200.0, barcode = "4600000000001"),
        )
        val t = VoiceMeal.understand("творога 150 грамм", catalog, mine)
        assertEquals("4600000000001", t.lines.single().food?.barcode)
        assertEquals(150.0, t.lines.single().grams, 0.1)
        val c = VoiceMeal.understand("сыр", catalog, mine)
        assertEquals("cheese", c.lines.single().food?.catalogId)
    }

    @Test
    fun `unknown words stay as a line to search for`() {
        val r = VoiceMeal.understand("кваррдыбр", catalog)
        assertNull(r.lines.single().food)
        assertEquals("кваррдыбр", r.lines.single().query)
    }
}
