package app.porcia.data

import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.data.remote.ProductSearch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Поиск по названию в Open Food Facts. Из песочницы сборки сеть до базы закрыта,
 * поэтому ответы — образцы в формате обоих поисковых сервисов.
 */
class OpenFoodFactsSearchTest {

    private val classic = """
        {"count":3,"page":1,"page_size":24,"skip":0,"products":[
          {"code":"4607001771562","product_name":"Kefir","product_name_ru":"Кефир 2,5%","brands":"Простоквашино,Danone",
           "nutriments":{"energy-kcal_100g":53,"proteins_100g":2.9,"fat_100g":2.5,"carbohydrates_100g":4}},
          {"code":"4600000000002","product_name":"Кефир без калорий","nutriments":{}},
          {"code":"4607001771562","product_name_ru":"Кефир 2,5% (дубль)","nutriments":{"energy-kcal_100g":53}},
          {"code":"","product_name":"Без штрихкода","nutriments":{"energy-kcal_100g":40}},
          {"code":"4600000000003","product_name":"Ошибка в карточке","nutriments":{"energy-kcal_100g":5300}},
          {"code":"4600000000004","product_name":"  Кефир   1%  ","nutriments":{"energy_100g":167.4}}
        ]}
    """.trimIndent()

    /** Новый поисковый сервис: `hits`, бренды списком, название может быть словарём по языкам. */
    private val modern = """
        {"hits":[
          {"code":"4601234567890","product_name":{"ru":"Творог 5%","en":"Cottage cheese"},"brands":["Савушкин","Brest"],
           "serving_quantity":180,"nutriments":{"energy-kcal_100g":121,"proteins_100g":17,"fat_100g":5,"carbohydrates_100g":1.8}}
        ],"count":1,"page":1,"page_size":24,"page_count":1}
    """.trimIndent()

    @Test
    fun `classic search keeps usable products once`() {
        val list = OpenFoodFactsClient.parseSearch(classic)!!
        assertEquals(listOf("4607001771562", "4600000000004"), list.map { it.id })
        assertEquals("Кефир 2,5%", list[0].name)
        assertEquals("Простоквашино", list[0].brand)
        assertEquals("Кефир 1%", list[1].name)
        assertEquals(40.0, list[1].kcal100, 0.1)
    }

    @Test
    fun `modern search with brands as a list and localized names`() {
        val p = OpenFoodFactsClient.parseSearch(modern)!!.single()
        assertEquals("Творог 5%", p.name)
        assertEquals("Савушкин", p.brand)
        assertEquals(180.0, p.servingGrams!!, 0.0)
        assertEquals(17.0, p.protein100, 0.0)
    }

    @Test
    fun `an error page is not a result`() {
        assertNull(OpenFoodFactsClient.parseSearch("<html>Service unavailable</html>"))
        assertNull(OpenFoodFactsClient.parseSearch("""{"error":"x"}"""))
    }

    private fun client(handler: (String) -> Pair<Int, String>): Pair<OpenFoodFactsClient, MutableList<String>> {
        val calls = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                val url = chain.request().url.toString()
                calls += url
                val (code, body) = handler(url)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("x")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            },
        ).build()
        return OpenFoodFactsClient(http) to calls
    }

    @Test
    fun `asks the classic search with the query and sends a user agent`() = runBlocking {
        val (c, calls) = client { 200 to classic }
        val r = c.search("кефир 2,5") as ProductSearch.Found
        assertEquals(2, r.products.size)
        assertEquals(1, calls.size)
        assertTrue(calls[0], calls[0].startsWith("https://world.openfoodfacts.org/cgi/search.pl?"))
        assertTrue(calls[0], calls[0].contains("search_terms=%D0%BA%D0%B5%D1%84%D0%B8%D1%80%202%2C5"))
        assertTrue(calls[0].contains("json=1"))
    }

    @Test
    fun `falls back to the new search when the classic one is overloaded`() = runBlocking {
        val (c, calls) = client { url -> if (url.contains("cgi/search.pl")) 503 to "<html>busy</html>" else 200 to modern }
        val r = c.search("творог") as ProductSearch.Found
        assertEquals("Творог 5%", r.products.single().name)
        assertEquals(2, calls.size)
        assertTrue(calls[1].startsWith("https://search.openfoodfacts.org/search?"))
    }

    @Test
    fun `explains the rate limit`() = runBlocking {
        val (c, _) = client { 429 to "" }
        val r = c.search("сыр") as ProductSearch.Failed
        assertTrue(r.message, r.message.contains("подождать"))
    }

    @Test
    fun `no internet is a clear message and no second request`() = runBlocking {
        var calls = 0
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { calls++; throw IOException("offline") }).build()
        val r = OpenFoodFactsClient(http).search("хлеб") as ProductSearch.Failed
        assertTrue(r.message.contains("интернет"))
        assertEquals(1, calls)
    }

    @Test
    fun `too short query does not go to the network`() = runBlocking {
        val (c, calls) = client { 200 to classic }
        assertEquals(ProductSearch.Found(emptyList()), c.search(" я "))
        assertTrue(calls.isEmpty())
    }
}
