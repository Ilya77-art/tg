package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FoodRankingPersonalTest {

    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    @Test
    fun viewsAverageFullAndMirrorTakeCenterAndDampParts() {
        val out = FoodViews.combine(
            full = listOf(LabelScore("f:Borscht", 0.6f), LabelScore("f:Pizza", 0.4f)),
            mirrored = listOf(LabelScore("f:Borscht", 0.4f)),
            center = listOf(LabelScore("f:Shchi", 0.3f)),
            parts = listOf(LabelScore("f:Rye bread", 0.5f), LabelScore("f:Borscht", 0.9f)),
        ).associate { it.key to it.score }
        assertEquals(0.72f, out.getValue("f:Borscht"), 0.001f) // части: 0,9 × 0,8 больше среднего 0,5
        assertEquals(0.2f, out.getValue("f:Pizza"), 0.001f) // всплеск на одном виде гасится
        assertEquals(0.3f, out.getValue("f:Shchi"), 0.001f)
        assertEquals(0.4f, out.getValue("f:Rye bread"), 0.001f)
    }

    @Test
    fun personalChoiceRisesAfterCorrections() {
        val scores = listOf(LabelScore("f:Borscht", 0.5f), LabelScore("f:Shchi", 0.2f))
        val plain = FoodRanking.rank(scores, catalog)
        val borscht = plain.first().food.id
        // человек дважды исправил «борщ» на другое блюдо справочника
        val other = catalog.foods.first { it.id != borscht && !it.isGeneric && it.labels.isEmpty() }
        val learned = FoodRanking.rank(scores, catalog, personal = mapOf("f:Borscht" to mapOf(other.id to 3)))
        assertEquals(other.id, learned.first().food.id)
        assertTrue(learned.first().personal)
        // одна случайная правка не перебивает уверенный ответ модели
        val once = FoodRanking.rank(scores, catalog, personal = mapOf("f:Borscht" to mapOf(other.id to 1)))
        assertEquals(borscht, once.first().food.id)
    }
}
