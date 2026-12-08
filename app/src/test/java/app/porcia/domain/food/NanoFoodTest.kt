package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Разбор ответов Gemini Nano и сопоставление их со справочником. */
class NanoFoodTest {

    @Test
    fun parsesTheAskedFormat() {
        val a = NanoFood.parse("borscht | борщ | 300 g\nrye bread | ржаной хлеб | 40")
        assertEquals(listOf("borscht", "rye bread"), a.items.map { it.english })
        assertEquals(listOf("борщ", "ржаной хлеб"), a.items.map { it.russian })
        assertEquals(listOf(300.0, 40.0), a.items.map { it.grams })
    }

    @Test
    fun toleratesChattyMarkdownAnswers() {
        val a = NanoFood.parse(
            "Here is what I see:\n1. **Borscht** | Борщ | ~300g\n2. Sour cream | сметана | 20-30 g\n" +
                "Note: weights are approximate.",
        )
        assertEquals(listOf("Borscht", "Sour cream"), a.items.map { it.english })
        assertEquals(listOf(300.0, 25.0), a.items.map { it.grams })
    }

    @Test
    fun skipsHeaderAndKeepsColumnsInAnyOrder() {
        val a = NanoFood.parse("Dish name in English | Dish name in Russian | Estimated weight in grams\nPizza | 250 g | пицца")
        assertEquals(1, a.items.size)
        assertEquals("Pizza", a.items[0].english)
        assertEquals("пицца", a.items[0].russian)
        assertEquals(250.0, a.items[0].grams!!, 0.0)
    }

    @Test
    fun readsLinesWithoutSeparators() {
        val a = NanoFood.parse("- Fried eggs (about 150 g)\n- Toast — 30 g\n- Black coffee")
        assertEquals(listOf("Fried eggs", "Toast", "Black coffee"), a.items.map { it.english })
        assertEquals(listOf(150.0, 30.0, null), a.items.map { it.grams })
    }

    @Test
    fun russianOnlyAnswerIsSearchedInRussian() {
        val item = NanoFood.parse("Борщ | 300 г").items.single()
        assertEquals("Борщ", item.russian)
        assertEquals(300.0, item.grams!!, 0.0)
    }

    @Test
    fun noFood() {
        assertTrue(NanoFood.parse("none").notFood)
        assertTrue(NanoFood.parse("None.").notFood)
        assertTrue(NanoFood.parse("No food is visible in this photo.").notFood)
        assertTrue(NanoFood.parse("").items.isEmpty())
    }

    @Test
    fun gramsAreSane() {
        assertEquals(1200.0, NanoFood.grams("1.2 kg")!!, 0.0)
        assertEquals(175.0, NanoFood.grams("150–200 г")!!, 0.0)
        assertEquals(250.0, NanoFood.grams("about 250 grams")!!, 0.0)
        assertNull(NanoFood.grams("5000 g"))
        assertNull(NanoFood.grams("2 g"))
    }

    @Test
    fun keepsAtMostSixDistinctItems() {
        val text = (1..9).joinToString("\n") { "dish $it | блюдо | 100" } + "\nDish 1 | блюдо | 100"
        val a = NanoFood.parse(text)
        assertEquals(NanoFood.MAX_ITEMS, a.items.size)
        assertEquals(a.items.map { it.english.lowercase() }.distinct().size, a.items.size)
    }

    // --- Сопоставление со справочником ---

    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())
    private val phrases = NanoMatcher.parsePhrases(File("src/main/assets/models/food_prompts.tsv").readText())
    private val matcher = NanoMatcher(phrases, catalog)

    @Test
    fun shippedPhrasesMatchTheVisionTool() {
        // Описания в приложении — копия tools/vision/photo_prompts.tsv: правьте их там и копируйте сюда.
        assertEquals(File("../tools/vision/photo_prompts.tsv").readText(), File("src/main/assets/models/food_prompts.tsv").readText())
        assertTrue(phrases.size > 350)
        assertTrue(phrases.keys.filterNot { it.startsWith("_") }.all { catalog[it] != null })
    }

    private fun id(english: String, russian: String? = null, prior: Map<String, Float> = emptyMap()) =
        matcher.match(NanoItem(english, russian, null), prior).food?.id

    @Test
    fun matchesEnglishDishNames() {
        assertEquals("borscht", id("borscht"))
        assertEquals("borscht", id("Borscht with sour cream"))
        assertEquals("buckwheat", id("buckwheat porridge"))
        assertEquals("fried_eggs", id("fried eggs"))
        assertEquals("pelmeni", id("dumplings"))
        assertEquals("pizza", id("Pizza"))
        assertEquals("greek_salad", id("Greek salad"))
        assertEquals("caesar", id("Caesar salad"))
        assertEquals("rye_bread", id("rye bread"))
    }

    @Test
    fun fallsBackToRussianName() {
        // Английского названия нет в описаниях — ищем по-русски.
        assertEquals("borscht", id("beet thing", "борщ"))
    }

    @Test
    fun ambiguousNameFollowsTheMainModel() {
        val withoutPrior = id("soup")
        val withPrior = id("soup", prior = mapOf("shchi" to 0.6f, "borscht" to 0.1f))
        assertTrue(withoutPrior != null)
        assertEquals("shchi", withPrior)
    }

    @Test
    fun unknownDishIsLeftForSearch() {
        val pick = matcher.match(NanoItem("zzqx", "кзщ", 120.0))
        assertNull(pick.food)
        assertEquals("кзщ", pick.query)
        assertEquals(120.0, pick.grams, 0.0)
    }

    @Test
    fun gramsFromNanoOrTypicalPortion() {
        assertEquals(300.0, matcher.match(NanoItem("borscht", "борщ", 300.0)).grams, 0.0)
        val typical = catalog["borscht"]!!.portionGrams
        assertEquals(roundPortion(typical), matcher.match(NanoItem("borscht", "борщ", null)).grams, 0.0)
    }

    @Test
    fun duplicatesCollapse() {
        val picks = matcher.match(NanoAnswer(listOf(NanoItem("borscht", null, 300.0), NanoItem("beetroot soup", null, 250.0))))
        assertEquals(1, picks.count { it.food?.id == "borscht" })
    }

    // --- Описание фото (запасной путь для телефонов, где модель не принимает картинки в Prompt API) ---

    @Test
    fun captionFindsTheDishes() {
        val picks = matcher.fromCaption("A bowl of red beetroot soup with a dollop of sour cream and a slice of rye bread on a wooden table.")
        assertEquals(listOf("borscht", "rye_bread"), picks.map { it.food?.id })
        picks.forEach { assertEquals(roundPortion(it.food!!.portionGrams), it.grams, 0.0) }
    }

    private fun caption(text: String) = matcher.fromCaption(text).map { it.food?.id }

    @Test
    fun captionTypicalAnswers() {
        assertEquals(listOf("pizza"), caption("A pizza with melted cheese, tomato sauce and pepperoni slices."))
        assertEquals(listOf("pasta"), caption("A plate of pasta with tomato sauce and basil leaves."))
        assertEquals(listOf("greek_salad"), caption("A bowl of salad with tomatoes, cucumbers, feta cheese and olives."))
        assertEquals("buckwheat", caption("A bowl of buckwheat porridge with butter.").first())
        assertEquals("fried_eggs", caption("A plate of fried eggs with bacon and toast.").first())
        assertTrue("pelmeni" in caption("Dumplings in a bowl with sour cream and dill."))
        assertTrue(caption("A burger with fries.").containsAll(listOf("burger", "fries")))
    }

    @Test
    fun captionPriorBreaksTies() {
        // «Суп в тарелке» неоднозначен — побеждает то, что считала вероятным основная модель.
        val picks = matcher.fromCaption("A bowl of soup.", prior = mapOf("shchi" to 0.7f))
        assertEquals("shchi", picks.firstOrNull()?.food?.id)
    }

    @Test
    fun captionWithoutFoodGivesNothing() {
        assertTrue(caption("A black cat sitting on a laptop keyboard next to a window.").isEmpty())
        assertTrue(caption("A person holding a smartphone in a room.").isEmpty())
        assertTrue(caption("").isEmpty())
    }
}
