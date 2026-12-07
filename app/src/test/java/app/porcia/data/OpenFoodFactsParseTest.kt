package app.porcia.data

import app.porcia.data.remote.OpenFoodFactsClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenFoodFactsParseTest {

    @Test
    fun parsesRussianProduct() {
        val body = """
            {"code":"4607001771562","status":1,"status_verbose":"product found",
             "product":{"product_name":"Kefir","product_name_ru":"Кефир 2,5%","brands":"Простоквашино, Danone",
               "serving_quantity":"250",
               "nutriments":{"energy-kcal_100g":53,"proteins_100g":2.9,"fat_100g":"2.5","carbohydrates_100g":4}}}
        """.trimIndent()
        val p = OpenFoodFactsClient.parse("4607001771562", body)!!
        assertEquals("Кефир 2,5%", p.name)
        assertEquals("Простоквашино", p.brand)
        assertEquals(53.0, p.kcal100, 0.001)
        assertEquals(2.9, p.protein100, 0.001)
        assertEquals(2.5, p.fat100, 0.001)
        assertEquals(4.0, p.carbs100, 0.001)
        assertEquals(250.0, p.servingGrams!!, 0.001)
        assertEquals("4607001771562", p.barcode)
    }

    @Test
    fun convertsKilojoules() {
        val body = """{"status":1,"product":{"product_name":"Хлеб","nutriments":{"energy_100g":1046}}}"""
        val p = OpenFoodFactsClient.parse("123", body)!!
        assertEquals(250.0, p.kcal100, 0.1)
    }

    @Test
    fun notFound() {
        assertNull(OpenFoodFactsClient.parse("1", """{"status":0,"status_verbose":"product not found"}"""))
    }

    @Test
    fun withoutEnergyIsUnusable() {
        assertNull(OpenFoodFactsClient.parse("1", """{"status":1,"product":{"product_name":"X","nutriments":{}}}"""))
    }

    /** Странные значения из базы не должны доходить до экрана: округление NaN роняет приложение. */
    @Test
    fun ignoresNonFiniteNumbers() {
        val body = """{"status":1,"product":{"product_name":"X","serving_quantity":"NaN",""" +
            """"nutriments":{"energy-kcal_100g":"NaN","energy_100g":"418,4","proteins_100g":"Infinity"}}}"""
        val p = OpenFoodFactsClient.parse("1", body)!!
        assertEquals(100.0, p.kcal100, 0.01)
        assertEquals(0.0, p.protein100, 0.0)
        assertNull(p.servingGrams)
    }

    @Test
    fun parsesMicronutrients() {
        val body = """
            {"status":1,"product":{"product_name":"Сок","nutriments":{"energy-kcal_100g":45,
              "sugars_100g":9.5,"fiber_100g":0.2,"salt_100g":0.05,"vitamin-c_100g":0.03,
              "vitamin-d_100g":0.0000015,"caffeine_100g":-1}}}
        """.trimIndent()
        val p = OpenFoodFactsClient.parse("1", body)!!
        val m = app.porcia.domain.food.Nutrients.decode(p.micros)
        assertEquals(9.5, m[app.porcia.domain.food.Nutrient.SUGARS]!!, 0.001)
        assertEquals(20.0, m[app.porcia.domain.food.Nutrient.SODIUM]!!, 0.01)
        assertEquals(30.0, m[app.porcia.domain.food.Nutrient.VIT_C]!!, 0.01)
        assertEquals(1.5, m[app.porcia.domain.food.Nutrient.VIT_D]!!, 0.01)
        assertNull(m[app.porcia.domain.food.Nutrient.CAFFEINE])
    }

    @Test
    fun parsesComposition() {
        val body = """
            {"status":1,"product":{"product_name_ru":"Газированный напиток",
              "ingredients_text_ru":"Вода,  сахар, краситель сахарный колер IV, регулятор кислотности ортофосфорная кислота",
              "ingredients_text_en":"Water, sugar",
              "additives_tags":["en:e150d","en:e338"],
              "nova_group":4,
              "nova_groups_markers":{"4":[["additives","en:e150d"],["ingredients","en:flavouring"]]},
              "nutriscore_grade":"e","nutriscore_score":14,
              "allergens_tags":[],"traces_tags":["en:milk"],
              "ingredients_analysis_tags":["en:palm-oil-free","en:vegan"],
              "categories_tags":["en:beverages","en:sodas"],
              "nutriments":{"energy-kcal_100g":42,"sugars_100g":10.6,
                "fruits-vegetables-legumes-estimate-from-ingredients_100g":0}}}
        """.trimIndent()
        val p = OpenFoodFactsClient.parse("5449000000996", body)!!
        val c = app.porcia.domain.food.ProductComposition.decode(p.composition)!!
        assertEquals("Вода, сахар, краситель сахарный колер IV, регулятор кислотности ортофосфорная кислота", c.ingredients)
        assertEquals(listOf("en:e150d", "en:e338"), c.additives)
        assertEquals(4, c.nova)
        assertEquals(listOf("en:e150d", "en:flavouring"), c.novaMarkers)
        assertEquals("e", c.nutriScore)
        assertEquals(14, c.nutriScoreValue)
        assertEquals(listOf("en:milk"), c.traces)
        assertEquals(listOf("en:beverages", "en:sodas"), c.categories)
        assertEquals(0.0, c.fruitsVeg!!, 0.0)
        // Без полей состава (выдача поиска) — состава нет, а не пустой
        assertNull(OpenFoodFactsClient.parse("1", """{"status":1,"product":{"product_name":"Хлеб","nutriments":{"energy-kcal_100g":250}}}""")!!.composition)
    }
}
