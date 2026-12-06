package app.porcia.data.remote

import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface BarcodeLookup {
    data class Found(val product: ProductEntity) : BarcodeLookup
    data object NotFound : BarcodeLookup
    data class Failed(val message: String) : BarcodeLookup
}

/**
 * Открытая база продуктов Open Food Facts (openfoodfacts.org), без ключа.
 * Хорошо покрывает продукты из российских магазинов.
 */
class OpenFoodFactsClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun lookup(barcode: String): BarcodeLookup = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://world.openfoodfacts.org/api/v2/product/$barcode?fields=$FIELDS")
            .header("User-Agent", "Porcia-Android/1.0")
            .build()
        try {
            http.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.code == 404) return@withContext BarcodeLookup.NotFound
                if (!response.isSuccessful) {
                    return@withContext BarcodeLookup.Failed("Сервер базы продуктов ответил ошибкой ${response.code}")
                }
                parse(barcode, body)?.let { BarcodeLookup.Found(it) } ?: BarcodeLookup.NotFound
            }
        } catch (e: IOException) {
            BarcodeLookup.Failed("Нет связи с базой продуктов. Проверьте интернет.")
        }
    }

    companion object {
        private const val FIELDS =
            "code,product_name,product_name_ru,product_name_en,generic_name,brands,nutriments,serving_quantity"

        private val json = Json { ignoreUnknownKeys = true }

        /** Разбор ответа API v2. null — продукта нет или у него нет калорийности. */
        fun parse(barcode: String, body: String): ProductEntity? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            if (root["status"].number()?.toInt() == 0) return null
            val product = root["product"] as? JsonObject ?: return null
            val n = product["nutriments"] as? JsonObject ?: JsonObject(emptyMap())

            val kcal = n["energy-kcal_100g"].number()
                ?: n["energy_100g"].number()?.let { it / 4.184 }
                ?: return null

            val name = listOf("product_name_ru", "product_name", "product_name_en", "generic_name")
                .firstNotNullOfOrNull { key -> product[key].text()?.takeIf { it.isNotBlank() } }
                ?: "Продукт $barcode"

            return ProductEntity(
                id = barcode,
                name = name.trim(),
                brand = product["brands"].text()?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
                kcal100 = kcal,
                protein100 = n["proteins_100g"].number() ?: 0.0,
                fat100 = n["fat_100g"].number() ?: 0.0,
                carbs100 = n["carbohydrates_100g"].number() ?: 0.0,
                servingGrams = product["serving_quantity"].number()?.takeIf { it > 0 },
                source = ProductSource.OPEN_FOOD_FACTS,
            )
        }

        /** Число из ответа; строки вида «12,5» тоже понимаем. NaN и бесконечности — как «нет значения». */
        private fun JsonElement?.number(): Double? {
            val p = this as? JsonPrimitive ?: return null
            val v = p.doubleOrNull ?: p.intOrNull?.toDouble() ?: p.contentOrNull?.replace(',', '.')?.toDoubleOrNull()
            return v?.takeIf { it.isFinite() }
        }

        private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
    }
}
