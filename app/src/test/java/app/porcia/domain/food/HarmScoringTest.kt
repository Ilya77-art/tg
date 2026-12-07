package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Шкала вредности 1–100 на знакомых продуктах: порядок и полосы должны совпадать с рекомендациями медиков. */
class HarmScoringTest {

    private val book = AdditiveBook.parse(File("src/main/assets/additives.json").readText())

    private fun score(
        name: String,
        kcal: Double,
        protein: Double,
        fat: Double,
        carbs: Double,
        sugars: Double?,
        satFat: Double?,
        saltG: Double?,
        fiber: Double? = 0.0,
        composition: ProductComposition? = null,
        extra: List<Pair<Nutrient, Double?>> = emptyList(),
    ): HarmScore {
        val nutrients = Nutrients.of(
            Nutrient.SUGARS to sugars,
            Nutrient.SAT_FAT to satFat,
            Nutrient.SODIUM to saltG?.let { it / 2.5 * 1000 },
            Nutrient.FIBER to fiber,
            *extra.toTypedArray(),
        )
        return HarmScoring.score(HarmInput(name, kcal, protein, fat, carbs, nutrients, composition), book)
    }

    private val water by lazy {
        score("Вода питьевая", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, composition = ProductComposition(ingredients = "вода", nova = 1, categories = listOf("en:beverages", "en:waters")))
    }
    private val apple by lazy {
        score("Яблоко", 52.0, 0.3, 0.2, 14.0, 10.4, 0.0, 0.0, 2.4, ProductComposition(ingredients = "яблоко", nova = 1, fruitsVeg = 100.0, categories = listOf("en:fruits")))
    }
    private val bread by lazy {
        score(
            "Хлеб ржаной", 210.0, 6.5, 1.2, 40.0, 3.0, 0.2, 1.1, 6.0,
            ProductComposition(ingredients = "мука ржаная, вода, соль, дрожжи", nova = 3, categories = listOf("en:breads")),
        )
    }
    private val cola by lazy {
        score(
            "Кола", 42.0, 0.0, 0.0, 10.6, 10.6, 0.0, 0.01, 0.0,
            ProductComposition(
                ingredients = "вода, сахар, диоксид углерода, краситель сахарный колер IV (E150d), регулятор кислотности ортофосфорная кислота, натуральные ароматизаторы, кофеин",
                additives = listOf("en:e150d", "en:e338", "en:e290"),
                nova = 4, nutriScore = "e", nutriScoreValue = 12, categories = listOf("en:beverages", "en:sodas"),
            ),
        )
    }
    private val sausage by lazy {
        score(
            "Колбаса варёная «Докторская»", 257.0, 12.8, 22.2, 1.5, 0.5, 8.5, 2.2, 0.0,
            ProductComposition(
                ingredients = "свинина, говядина, вода, яйца куриные, молоко сухое, соль, фиксатор окраски нитрит натрия, " +
                    "стабилизатор трифосфаты (E451), антиокислитель аскорбиновая кислота",
            ),
        )
    }

    @Test
    fun `healthy foods score low, junk scores high`() {
        assertEquals(1, water.value)
        assertEquals(HarmBand.EXCELLENT, water.band)
        assertEquals(HarmBand.EXCELLENT, apple.band)
        assertTrue("хлеб ${bread.value}", bread.value in 15..40)
        assertTrue("кола ${cola.value}", cola.band == HarmBand.POOR || cola.band == HarmBand.BAD)
        assertTrue(water.value < apple.value && apple.value < bread.value && bread.value < cola.value)
    }

    @Test
    fun `processed meat with nitrite is at least bad`() {
        assertTrue("колбаса ${sausage.value}", sausage.value in 61..95)
        assertTrue(sausage.factors.any { it.title == "Переработанное мясо" })
        assertTrue(sausage.additives.any { it.code == "E250" })
        assertTrue(sausage.additives.any { it.code == "E451" })
        assertTrue(sausage.novaEstimated) // NOVA по составу: добавки → 3 или 4
    }

    @Test
    fun `high risk additive does not let a product look good`() {
        val sweets = score(
            "Драже", 380.0, 0.5, 0.5, 92.0, 0.0, 0.0, 0.0, 0.0,
            ProductComposition(ingredients = "крахмал, краситель тартразин", nova = 4),
        )
        assertTrue(sweets.value >= 41)
        assertTrue(sweets.factors.any { it.additive?.code == "E102" })
    }

    @Test
    fun `missing data is reported, not hidden`() {
        val unknown = score("Печенье", 450.0, 6.0, 18.0, 65.0, null, null, null)
        assertFalse(unknown.complete)
        assertTrue(unknown.missing.any { "сахара" in it })
        assertTrue(unknown.missing.any { "состав" in it })
        assertTrue(apple.complete)
    }

    @Test
    fun `parts never exceed their maximum`() {
        val worst = score(
            "Энергетик", 60.0, 0.0, 0.0, 15.0, 15.0, 0.0, 0.3, 0.0,
            ProductComposition(
                ingredients = "вода, глюкозно-фруктозный сироп, тартразин, E129, E110, E124, E211, аспартам, ацесульфам калия",
                nova = 4, categories = listOf("en:beverages", "en:energy-drinks"),
            ),
            extra = listOf(Nutrient.CAFFEINE to 32.0),
        )
        worst.parts.forEach { (part, value) -> assertTrue("$part $value", value in 0..part.max) }
        assertTrue(worst.value in 81..100)
        assertTrue(worst.factors.any { it.title == "Много кофеина" })
    }

    @Test
    fun `nutrition curve is monotonic and anchored at grade borders`() {
        for (kind in listOf(NutriKind.FOOD, NutriKind.FAT, NutriKind.BEVERAGE)) {
            val values = (-15..35).map { HarmScoring.nutritionHarm(it, kind) }
            assertEquals(values, values.sorted())
        }
        assertEquals(30, HarmScoring.nutritionHarm(10, NutriKind.FOOD)) // граница C/D
        assertEquals(45, HarmScoring.nutritionHarm(18, NutriKind.FOOD)) // граница D/E
    }
}
