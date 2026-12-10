package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** Чек, меню и рецепт по ссылке: разбор строк и поиск блюд в справочнике. */
class PrintedFoodTest {
    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())
        .plus(File("src/main/assets/fooddb.tsv").useLines { FoodCatalog.parseDatabase(it).toList() })

    private fun matched(text: String): String? = PrintedFood.match(text, catalog, raw = true)?.name?.lowercase()

    @Test
    fun receiptQrGivesDateAndSum() {
        val qr = ReceiptText.parseQr("t=20261208T1932&s=1245.50&fn=7380440700076549&i=41295&fp=2891450922&n=1")
        assertNotNull(qr)
        assertEquals(LocalDateTime.of(2026, 12, 8, 19, 32), qr!!.time)
        assertEquals(1245.5, qr.sum!!, 0.001)
        assertEquals("41295", qr.fd)
        assertNull(ReceiptText.parseQr("https://example.com/promo"))
        assertNull(ReceiptText.parseQr("4601234567890"))
    }

    @Test
    fun receiptLinesBecomePurchases() {
        val lines = listOf(
            "ООО \"Продукты у дома\"",
            "КАССОВЫЙ ЧЕК",
            "Приход",
            "1. Молоко ПРОСТОКВАШИНО паст.3,2% 930мл",
            "2 x 89,99 = 179,98",
            "2. Хлеб Бородинский 300г",
            "1 * 45,00 =45,00",
            "3. Бананы весовые",
            "0,856 кг x 99,90 = 85,51",
            "4600605012345 Сыр Российский 45% 200г 189,90",
            "ИТОГ =500,39",
            "НДС 10%    45,49",
            "Безналичными =500,39",
            "Кассир Иванова А.",
            "ФН 7380440700076549",
            "Спасибо за покупку!",
        )
        val items = ReceiptText.items(lines)
        assertEquals(items.joinToString { it.name }, 4, items.size)
        assertEquals(2, items[0].count)
        assertEquals(1, items[2].count)
        assertTrue(matched(items[0].name)!!.contains("молок"))
        assertTrue(matched(items[1].name)!!.contains("хлеб"))
        assertTrue(matched(items[2].name)!!.contains("банан"))
        assertTrue(matched(items[3].name)!!.contains("сыр"))
    }

    @Test
    fun receiptAbbreviationsAreExpanded() {
        assertTrue(matched("ФИЛЕ ГРУД. ЦБ ОХЛ.")!!.let { it.contains("кур") || it.contains("цыпл") || it.contains("груд") })
        assertTrue(matched("Мол. 2,5% 1л")!!.contains("молок"))
    }

    @Test
    fun menuLinesGiveDishesWithPortionsAndPrices() {
        val lines = listOf(
            "САЛАТЫ",
            "Цезарь с курицей 250 г ........ 490 ₽",
            "листья салата, курица, пармезан, соус цезарь",
            "Греческий салат 220 г 390",
            "СУПЫ",
            "Борщ со сметаной 300/30 г",
            "350 ₽",
            "Куриный суп с лапшой 300 мл 290 р.",
            "ДЕСЕРТЫ",
            "Чизкейк 120 г 320",
        )
        val dishes = MenuText.dishes(lines)
        assertEquals(dishes.joinToString { it.name }, 5, dishes.size)
        val borscht = dishes.first { it.name.startsWith("Борщ") }
        assertEquals(330.0, borscht.grams!!, 0.1)
        assertEquals(350.0, borscht.price!!, 0.1)
        assertEquals(250.0, dishes[0].grams!!, 0.1)
        assertEquals(490.0, dishes[0].price!!, 0.1)

        val est = MenuText.estimate(dishes, catalog)
        assertTrue(est.all { it.food != null })
        assertTrue(est.first { it.dish.name.startsWith("Цезарь") }.food!!.name.contains("Цезарь"))
        // Суп легче чизкейка: суп «лёгкий», чизкейк — нет.
        val soup = est.first { it.dish.name.startsWith("Куриный") }
        val cake = est.first { it.dish.name.startsWith("Чизкейк") }
        assertTrue(soup.light)
        assertFalse(cake.light)
        assertTrue(cake.kcal > soup.kcal)
    }

    @Test
    fun recipePageFromJsonLd() {
        val html = """
            <html><head><title>Блины — рецепт</title>
            <script type="application/ld+json">
            {"@context":"https://schema.org","@graph":[{"@type":"WebPage","name":"Блины"},
             {"@type":"Recipe","name":"Блины на молоке","recipeYield":"4 порции",
              "recipeIngredient":["Молоко 3,2% — 500 мл","Яйцо куриное — 2 шт.","Мука пшеничная — 1 стакан",
                "Сахар — 2 ст. л.","Масло растительное — 1 ч.л.","Соль по вкусу"]}]}
            </script></head><body></body></html>
        """.trimIndent()
        val page = RecipePage.parse(html)!!
        assertEquals("Блины на молоке", page.title)
        assertEquals(4, page.servings)
        assertEquals(6, page.ingredients.size)

        val milk = RecipePage.line(page.ingredients[0])
        assertEquals(500.0, milk.grams!!, 0.1)
        val eggs = RecipePage.line(page.ingredients[1])
        assertEquals(2.0, eggs.pieces!!, 0.01)
        val eggFood = PrintedFood.match(eggs.name, catalog, raw = true)
        assertTrue(eggFood!!.name.lowercase().contains("яйц"))
        assertTrue(RecipePage.gramsFor(eggs, eggFood) in 80.0..140.0)
        assertEquals(200.0, RecipePage.line(page.ingredients[2]).grams!!, 0.1)
        assertEquals(30.0, RecipePage.line(page.ingredients[3]).grams!!, 0.1)
        assertEquals(5.0, RecipePage.line(page.ingredients[4]).grams!!, 0.1)
        val salt = RecipePage.line(page.ingredients[5])
        assertTrue(salt.optional)
        assertEquals(0.0, RecipePage.gramsFor(salt, null), 0.0)
        assertTrue(matched(RecipePage.line(page.ingredients[2]).name)!!.contains("мук"))
    }

    @Test
    fun recipePageFromMicrodataAndAmountsFirst() {
        val html = """
            <meta property="og:title" content="Гречка с грибами">
            <ul><li itemprop="recipeIngredient">200 г гречки</li>
            <li itemprop="recipeIngredient"><span>Шампиньоны</span> 300&nbsp;г</li>
            <li itemprop="recipeIngredient">½ ч. л. соли</li></ul>
        """.trimIndent()
        val page = RecipePage.parse(html)!!
        assertEquals("Гречка с грибами", page.title)
        assertEquals(3, page.ingredients.size)
        val buck = RecipePage.line(page.ingredients[0])
        assertEquals(200.0, buck.grams!!, 0.1)
        assertTrue(matched(buck.name)!!.contains("греч"))
        assertEquals(300.0, RecipePage.line(page.ingredients[1]).grams!!, 0.1)
        assertEquals(2.5, RecipePage.line(page.ingredients[2]).grams!!, 0.01)
        assertNull(RecipePage.parse("<html><body>Просто страница</body></html>"))
    }
}
