package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FoodRankingTest {

    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    @Test
    fun `share shows how much the answer stands out`() {
        val ranked = FoodRanking.rank(mapOf("borscht" to 0.5f, "shchi" to 0.1f, "pizza" to 0.0001f), catalog)
        // шансы 1 : 0,111 → доли 0,9 и 0,1; пицца ниже порога вероятности
        assertEquals(listOf("borscht", "shchi"), ranked.map { it.food.id })
        assertEquals(0.9f, ranked[0].score, 0.001f)
        assertEquals(0.5f, ranked[0].probability, 0.0001f)
        assertTrue(FoodRanking.isConfident(ranked))
    }

    @Test
    fun `close call is not confident`() {
        val ranked = FoodRanking.rank(mapOf("pelmeni" to 0.3f, "vareniki" to 0.25f), catalog)
        assertEquals("pelmeni", ranked.first().food.id)
        assertFalse(FoodRanking.isConfident(ranked))
    }

    @Test
    fun `stand-out answer with tiny probability is not confident`() {
        // незнакомое блюдо: всё маловероятно, хотя одно и выделяется
        val ranked = FoodRanking.rank(mapOf("borscht" to 0.005f, "shchi" to 0.0005f), catalog)
        assertEquals("borscht", ranked.first().food.id)
        assertFalse(FoodRanking.isConfident(ranked))
    }

    @Test
    fun `generic category yields to a concrete dish`() {
        val ranked = FoodRanking.rank(mapOf("gen_soup" to 0.6f, "borscht" to 0.3f), catalog)
        assertEquals("borscht", ranked.first().food.id) // 0,6 × 0,2 = 0,12 < 0,3
        val unknown = FoodRanking.rank(mapOf("gen_soup" to 0.6f, "borscht" to 0.002f), catalog)
        assertEquals("gen_soup", unknown.first().food.id)
    }

    @Test
    fun `service groups and unknown ids are ignored`() {
        val ranked = FoodRanking.rank(mapOf(FoodRanking.NONFOOD to 0.9f, "no_such_dish" to 0.9f, "tea" to 0.2f), catalog)
        assertEquals(listOf("tea"), ranked.map { it.food.id })
    }

    @Test
    fun `not food when something inedible wins and no dish is likely`() {
        assertTrue(FoodRanking.looksLikeNotFood(mapOf(FoodRanking.NONFOOD to 0.3f, "borscht" to 0.002f)))
        assertFalse(FoodRanking.looksLikeNotFood(mapOf(FoodRanking.NONFOOD to 0.3f, "borscht" to 0.2f)))
        assertFalse(FoodRanking.looksLikeNotFood(mapOf("borscht" to 0.002f)))
    }

    @Test
    fun `repeated corrections win, a single one does not`() {
        val probabilities = mapOf("borscht" to 0.5f, "shchi" to 0.05f)
        val key = FoodRanking.choiceKey("borscht")
        val once = FoodRanking.rank(probabilities, catalog, choices = mapOf(key to mapOf("okroshka" to 1)))
        assertEquals("borscht", once.first().food.id)
        assertTrue(once.any { it.food.id == "okroshka" && it.personal })
        val thrice = FoodRanking.rank(probabilities, catalog, choices = mapOf(key to mapOf("okroshka" to 3)))
        assertEquals("okroshka", thrice.first().food.id)
        assertTrue(thrice.first().personal)
    }

    @Test
    fun `similar past photo lifts its dishes`() {
        val ranked = FoodRanking.rank(mapOf("pelmeni" to 0.2f, "vareniki" to 0.1f), catalog, memory = mapOf("vareniki" to 0.8f))
        assertEquals("vareniki", ranked.first().food.id)
        assertTrue(ranked.first().personal)
        assertEquals(0.8f, ranked.first().probability, 0.0001f)
    }
}
