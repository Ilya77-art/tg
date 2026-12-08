package app.porcia.domain.food

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MealIdeasTest {

    private val catalog by lazy {
        val f = File("src/main/assets/foods.tsv").takeIf { it.exists() } ?: File("app/src/main/assets/foods.tsv")
        FoodCatalog.parse(f.readText())
    }
    private val foods by lazy { MealIdeas.catalogFoods(catalog) }

    private fun show(plan: IdeasPlan?) {
        println("${plan?.slot} ≈ ${plan?.kcal?.toInt()} ккал, белок ${plan?.protein?.toInt()} г")
        plan?.ideas?.forEach { i ->
            println("  " + i.parts.joinToString(" + ") { "${it.food.name} ${it.grams.toInt()} г" } +
                " — ${i.kcal.toInt()} ккал, Б ${i.protein.toInt()}, Ж ${i.fat.toInt()}" + if (i.mine) " (своё)" else "")
        }
    }

    @Test
    fun everyListedFoodIsInTheCatalog() {
        val missing = MealIdeas.CATALOG_ROLES.keys.filter { catalog[it] == null }
        assertTrue("нет в foods.tsv: $missing", missing.isEmpty())
    }

    @Test
    fun dinnerFitsTheLeftoverAndAddsProtein() {
        val left = Leftover(kcal = 620.0, protein = 45.0, fat = 20.0, carbs = 70.0)
        val plan = MealIdeas.plan(left, hour = 19, eaten = setOf(Slot.BREAKFAST, Slot.LUNCH), catalog = foods, mine = emptyList())
        show(plan)
        plan!!
        assertEquals(Slot.DINNER, plan.slot)
        assertEquals(3, plan.ideas.size)
        plan.ideas.forEach { i ->
            assertTrue("${i.kcal}", i.kcal <= left.kcal + 40 && i.kcal >= 0.55 * plan.kcal)
            assertTrue("белок ${i.protein}", i.protein >= 25)
        }
        // Разные источники белка.
        assertEquals(3, plan.ideas.map { MealIdeas.familyOf(it.parts.first().food.name) }.toSet().size)
    }

    @Test
    fun morningSplitsTheDayAndSuggestsBreakfast() {
        val left = Leftover(kcal = 1700.0, protein = 110.0, fat = 55.0, carbs = 180.0)
        val plan = MealIdeas.plan(left, hour = 8, eaten = emptySet(), catalog = foods, mine = emptyList())
        show(plan)
        plan!!
        assertEquals(Slot.BREAKFAST, plan.slot)
        assertTrue(plan.kcal in 400.0..600.0)
        plan.ideas.forEach { i -> assertTrue(i.parts.first().food.roles.contains(Role.BREAKFAST)) }
    }

    @Test
    fun smallLeftoverGetsASnack() {
        val left = Leftover(kcal = 210.0, protein = 25.0, fat = 5.0, carbs = 20.0)
        val plan = MealIdeas.plan(left, hour = 20, eaten = setOf(Slot.BREAKFAST, Slot.LUNCH, Slot.DINNER), catalog = foods, mine = emptyList())
        show(plan)
        plan!!
        assertEquals(Slot.SNACK, plan.slot)
        assertTrue(plan.ideas.isNotEmpty())
        plan.ideas.forEach { assertTrue(it.kcal <= 250) }
        // Белок нужен — первым идёт что-то белковое (творог, йогурт, яйцо).
        assertTrue(plan.ideas.first().protein >= 12)
    }

    @Test
    fun nothingWhenTheNormIsReached() {
        assertNull(MealIdeas.plan(Leftover(90.0, 10.0, 0.0, 0.0), 18, emptySet(), foods, emptyList()))
        assertNull(MealIdeas.plan(Leftover(-200.0, -5.0, -10.0, -20.0), 18, emptySet(), foods, emptyList()))
    }

    @Test
    fun ownFoodComesFirstWhenItFits() {
        val history = listOf(
            MealIdeas.Logged("Гречка с курицей", 300.0, 420.0, 32.0, 11.0, 46.0, Slot.DINNER),
            MealIdeas.Logged("Гречка с курицей", 320.0, 450.0, 34.0, 12.0, 49.0, Slot.DINNER),
            MealIdeas.Logged("Гречка с Курицей", 280.0, 390.0, 30.0, 10.0, 43.0, Slot.LUNCH),
            MealIdeas.Logged("Торт Наполеон", 120.0, 440.0, 6.0, 25.0, 50.0, Slot.DINNER),
            MealIdeas.Logged("Торт Наполеон", 120.0, 440.0, 6.0, 25.0, 50.0, Slot.DINNER),
            MealIdeas.Logged("Кола", 330.0, 139.0, 0.0, 0.0, 35.0, Slot.DINNER),
            MealIdeas.Logged("Кола", 330.0, 139.0, 0.0, 0.0, 35.0, Slot.DINNER),
            MealIdeas.Logged("Сырники", 150.0, 330.0, 22.0, 15.0, 25.0, Slot.BREAKFAST), // один раз — не привычка
        )
        val mine = MealIdeas.mineFromDiary(history)
        assertEquals(listOf("Гречка с Курицей"), mine.map { it.name })
        assertEquals(setOf(Slot.DINNER, Slot.LUNCH), mine.single().slots)
        assertEquals(300.0, mine.single().portion, 1e-9)

        val plan = MealIdeas.plan(Leftover(500.0, 40.0, 18.0, 50.0), 19, setOf(Slot.BREAKFAST, Slot.LUNCH), foods, mine)
        show(plan)
        assertTrue(plan!!.ideas.first().mine)
        assertEquals(1, plan.ideas.count { it.mine })
    }

    @Test
    fun suitabilityFilter() {
        assertTrue(MealIdeas.suitable("Творог 5%", 180.0, 216.0, null))
        assertFalse(MealIdeas.suitable("Сок апельсиновый", 250.0, 110.0, 22.0))
        assertFalse(MealIdeas.suitable("Пиво светлое", 500.0, 215.0, null))
        assertFalse(MealIdeas.suitable("Кофе с молоком", 250.0, 58.0, null))
        assertFalse(MealIdeas.suitable("Шоколад молочный", 20.0, 110.0, null))
    }
}
