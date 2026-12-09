package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PantryMatchTest {
    private val home = listOf("Крупа гречневая ядрица «Увелка»", "Яйца куриные С1", "Филе куриное охлаждённое", "Свёкла", "Капуста белокочанная")

    @Test
    fun matchesByRoot() {
        assertEquals(listOf("Крупа гречневая ядрица «Увелка»"), PantryMatch.uses("buckwheat", home))
        assertTrue(PantryMatch.atHome("omelette", home))
        assertTrue(PantryMatch.atHome("chicken_breast", home))
        assertEquals(listOf("Свёкла", "Капуста белокочанная"), PantryMatch.uses("borscht", home))
    }

    @Test
    fun needsEveryGroup() {
        // Для голубцов нужен ещё и фарш.
        assertNull(PantryMatch.uses("golubtsy", home))
        assertFalse(PantryMatch.atHome("pilaf", home))
        assertTrue(PantryMatch.atHome("pilaf", home + "Рис круглозёрный"))
    }

    @Test
    fun avoidsFalseRoots() {
        assertFalse(PantryMatch.atHome("rice", listOf("Ирис «Кис-кис»")))
        assertFalse(PantryMatch.atHome("cheese", listOf("Морковь сырая")))
        assertTrue(PantryMatch.atHome("cheese", listOf("Сыр российский")))
        assertFalse(PantryMatch.atHome("liver", listOf("Печенье овсяное")))
        assertFalse(PantryMatch.atHome("veg_salad", listOf("Томатная паста")))
    }

    @Test
    fun dishesPreferMoreFromHome() {
        val foods = listOf(
            IdeaFood("shchi", "Щи", 30.0, 1.5, 1.0, 4.0, 300.0, setOf(Role.SOUP)),
            IdeaFood("borscht", "Борщ", 45.0, 2.0, 2.0, 5.0, 300.0, setOf(Role.SOUP)),
            IdeaFood("omelette", "Омлет", 150.0, 10.0, 11.0, 2.0, 150.0, setOf(Role.MAIN)),
            IdeaFood("steak", "Стейк", 250.0, 26.0, 16.0, 0.0, 150.0, setOf(Role.MAIN)),
        )
        val d = PantryMatch.dishes(home, foods)
        assertEquals("Борщ", d.first().food.name)
        assertTrue(d.none { it.food.key == "steak" })
    }

    @Test
    fun homeIdeasRankHigher() {
        val chicken = IdeaFood("chicken_breast", "Куриная грудка", 165.0, 24.0, 3.6, 0.0, 150.0, setOf(Role.MAIN))
        val fish = IdeaFood("baked_fish", "Рыба запечённая", 160.0, 30.0, 4.0, 0.0, 150.0, setOf(Role.MAIN))
        val left = Leftover(600.0, 40.0, 20.0, 60.0)
        val plain = MealIdeas.suggest(left, Slot.DINNER, 250.0, 40.0, listOf(fish, chicken), emptyList(), count = 1)
        val home = MealIdeas.suggest(left, Slot.DINNER, 250.0, 40.0, listOf(fish, chicken.copy(atHome = true)), emptyList(), count = 1)
        assertEquals("Рыба запечённая", plain.first().parts.first().food.name)
        assertEquals("Куриная грудка", home.first().parts.first().food.name)
    }
}
