package app.porcia.data.remote

import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.NutritionGuess
import app.porcia.domain.food.ProductComposition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Поиск по названию в Open Food Facts. */
sealed interface ProductSearch {
    data class Found(val products: List<ProductEntity>) : ProductSearch
    data class Failed(val message: String) : ProductSearch
}

sealed interface BarcodeLookup {
    data class Found(val product: ProductEntity) : BarcodeLookup

    /**
     * В базе есть только название, без калорийности. [estimate] — примерное КБЖУ похожих продуктов,
     * [composition] — состав из карточки, если он там есть.
     */
    data class Partial(
        val barcode: String,
        val name: String,
        val brand: String?,
        val servingGrams: Double? = null,
        val estimate: NutritionGuess? = null,
        val composition: ProductComposition? = null,
    ) : BarcodeLookup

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
    /**
     * Карточка по штрихкоду. Один и тот же код в карточках записан по-разному: UPC из 12 цифр бывает
     * сохранён 13-значным с нулём впереди и наоборот, — пробуем оба написания.
     */
    suspend fun lookup(barcode: String): BarcodeLookup = withContext(Dispatchers.IO) {
        for (code in codeVariants(barcode)) {
            val r = fetchProduct(barcode, code)
            if (r != BarcodeLookup.NotFound) return@withContext r
        }
        BarcodeLookup.NotFound
    }

    private fun fetchProduct(barcode: String, code: String): BarcodeLookup {
        val request = Request.Builder()
            .url("https://world.openfoodfacts.org/api/v2/product/$code?fields=$FIELDS,$COMPOSITION_FIELDS")
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            http.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (response.code == 404) return BarcodeLookup.NotFound
                if (!response.isSuccessful) return BarcodeLookup.Failed("Сервер базы продуктов ответил ошибкой ${response.code}")
                parseLookup(barcode, body)
            }
        } catch (e: IOException) {
            BarcodeLookup.Failed("Нет связи с базой продуктов. Проверьте интернет.")
        }
    }

    /**
     * Ссылка на фото продукта (лицевая сторона упаковки, ≈400 px). null — фото в карточке нет;
     * [IOException] — нет связи (тогда стоит попробовать позже).
     */
    suspend fun imageUrl(barcode: String): String? = withContext(Dispatchers.IO) {
        for (code in codeVariants(barcode)) {
            val request = Request.Builder()
                .url("https://world.openfoodfacts.org/api/v2/product/$code?fields=$IMAGE_FIELDS")
                .header("User-Agent", USER_AGENT)
                .build()
            val body = http.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.string() else null } ?: continue
            parseImageUrl(body)?.let { return@withContext it }
        }
        null
    }

    /** Скачать картинку по ссылке из карточки. false — по ссылке не картинка; [IOException] — нет связи. */
    suspend fun download(url: String, to: java.io.File): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        http.newCall(request).execute().use { r ->
            val type = r.header("Content-Type").orEmpty()
            if (!r.isSuccessful || !type.startsWith("image/")) return@withContext false
            val part = java.io.File(to.parentFile, to.name + ".part")
            part.outputStream().use { out -> r.body.byteStream().copyTo(out) }
            part.length() > 0 && part.renameTo(to)
        }
    }

    /**
     * Поиск по названию. Сначала — классический поиск сайта (отдаёт те же карточки, что и по штрихкоду),
     * если он перегружен — новый поисковый сервис Open Food Facts. В выдаче только продукты с калорийностью.
     */
    suspend fun search(query: String): ProductSearch = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext ProductSearch.Found(emptyList())
        val classic = "https://world.openfoodfacts.org/cgi/search.pl".toHttpUrl().newBuilder()
            .addQueryParameter("search_terms", q)
            .addQueryParameter("search_simple", "1")
            .addQueryParameter("action", "process")
            .addQueryParameter("json", "1")
            .addQueryParameter("page_size", PAGE_SIZE.toString())
            .addQueryParameter("sort_by", "unique_scans_n")
            .addQueryParameter("lc", "ru")
            .addQueryParameter("fields", FIELDS)
            .build()
        val modern = "https://search.openfoodfacts.org/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("page_size", PAGE_SIZE.toString())
            .addQueryParameter("langs", "ru,en")
            .addQueryParameter("fields", FIELDS)
            .build()
        when (val first = fetchSearch(classic)) {
            is SearchFetch.Ok -> ProductSearch.Found(first.products)
            is SearchFetch.Offline -> ProductSearch.Failed("Нет связи с базой продуктов. Проверьте интернет.")
            is SearchFetch.Busy -> when (val second = fetchSearch(modern)) {
                is SearchFetch.Ok -> ProductSearch.Found(second.products)
                is SearchFetch.Offline -> ProductSearch.Failed("Нет связи с базой продуктов. Проверьте интернет.")
                is SearchFetch.Busy -> ProductSearch.Failed(
                    if (first.code == 429 || second.code == 429) {
                        "База продуктов просит подождать: слишком много запросов. Попробуйте через минуту."
                    } else {
                        "База продуктов сейчас не отвечает. Попробуйте позже."
                    },
                )
            }
        }
    }

    private sealed interface SearchFetch {
        data class Ok(val products: List<ProductEntity>) : SearchFetch
        data class Busy(val code: Int) : SearchFetch
        data object Offline : SearchFetch
    }

    private fun fetchSearch(url: HttpUrl): SearchFetch {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return SearchFetch.Busy(response.code)
                parseSearch(response.body.string())?.let { SearchFetch.Ok(it) } ?: SearchFetch.Busy(response.code)
            }
        } catch (e: IOException) {
            SearchFetch.Offline
        }
    }

    companion object {
        private const val USER_AGENT = "Porcia-Android/2.2"
        private const val PAGE_SIZE = 24
        private const val FIELDS =
            "code,product_name,product_name_ru,product_name_en,generic_name,brands,nutriments,serving_quantity"

        /** Состав и всё для оценки вредности — только для карточки по штрихкоду (в поиске лишнее). */
        private const val COMPOSITION_FIELDS =
            "ingredients_text,ingredients_text_ru,ingredients_text_en,additives_tags,nova_group,nova_groups_markers," +
                "nutriscore_grade,nutriscore_score,allergens_tags,traces_tags,ingredients_analysis_tags,categories_tags," +
                "ingredients_tags,labels_tags"

        private val json = Json { ignoreUnknownKeys = true }

        private const val IMAGE_FIELDS = "image_front_url,image_url"

        /** Ссылка на фото из ответа API v2: лицевая сторона, иначе главное фото; только https. */
        fun parseImageUrl(body: String): String? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val product = root["product"] as? JsonObject ?: return null
            return IMAGE_FIELDS.split(',').firstNotNullOfOrNull { key ->
                product[key].text()?.takeIf { it.startsWith("https://") }
            }
        }

        /** Написания одного кода: как отсканировали, UPC-A с нулём впереди (EAN-13) и EAN-13 без ведущего нуля. */
        fun codeVariants(code: String): List<String> = buildList {
            add(code)
            if (code.length == 12) add("0$code")
            if (code.length == 13 && code[0] == '0') add(code.drop(1))
        }

        /** Разбор ответа API v2. null — продукта нет или у него нет калорийности. */
        fun parse(barcode: String, body: String): ProductEntity? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            if (root["status"].number()?.toInt() == 0) return null
            val product = root["product"] as? JsonObject ?: return null
            return product(product, barcode)?.let { if (it.name.isEmpty()) it.copy(name = "Продукт $barcode") else it }
        }

        /** Разбор ответа API v2: карточка с калорийностью, только название или ничего. */
        fun parseLookup(barcode: String, body: String): BarcodeLookup {
            parse(barcode, body)?.let { return BarcodeLookup.Found(it) }
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return BarcodeLookup.NotFound
            val product = root["product"] as? JsonObject ?: return BarcodeLookup.NotFound
            val name = name(product)?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() } ?: return BarcodeLookup.NotFound
            val n = product["nutriments"] as? JsonObject ?: JsonObject(emptyMap())
            return BarcodeLookup.Partial(
                barcode = barcode,
                name = name,
                brand = brand(product),
                servingGrams = product["serving_quantity"].number()?.takeIf { it > 0 },
                composition = composition(product, n),
            )
        }

        private fun name(product: JsonObject): String? =
            listOf("product_name_ru", "product_name", "product_name_en", "generic_name_ru", "generic_name")
                .firstNotNullOfOrNull { key -> product[key].localized()?.takeIf { it.isNotBlank() } }

        private fun brand(product: JsonObject): String? =
            product["brands"].firstText()?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * Разбор выдачи поиска: классический поиск отдаёт `products`, новый сервис — `hits`.
         * null — ответ не похож на выдачу (например, страница ошибки вместо JSON).
         */
        fun parseSearch(body: String): List<ProductEntity>? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val list = (root["products"] ?: root["hits"]) as? JsonArray ?: return null
            return list.asSequence()
                .mapNotNull { it as? JsonObject }
                .mapNotNull { obj -> obj["code"].text()?.trim()?.takeIf { it.isNotEmpty() }?.let { product(obj, it) } }
                .filter { it.name.isNotEmpty() && it.kcal100 in 0.0..MAX_KCAL_100 }
                .distinctBy { it.id }
                .toList()
        }

        /** Самая калорийная еда — масло, ~900 ккал на 100 г; больше — ошибка в карточке. */
        private const val MAX_KCAL_100 = 950.0

        /** Карточка продукта (общая для штрихкода и поиска). Без калорийности — null. */
        private fun product(product: JsonObject, code: String): ProductEntity? {
            val n = product["nutriments"] as? JsonObject ?: JsonObject(emptyMap())
            val kcal = n["energy-kcal_100g"].number()
                ?: n["energy_100g"].number()?.let { it / 4.184 }
                ?: return null
            val name = name(product).orEmpty()
            return ProductEntity(
                composition = composition(product, n)?.encode(),
                id = code,
                name = name.trim().replace(Regex("\\s+"), " "),
                brand = brand(product),
                kcal100 = kcal,
                protein100 = n["proteins_100g"].number() ?: 0.0,
                fat100 = n["fat_100g"].number() ?: 0.0,
                carbs100 = n["carbohydrates_100g"].number() ?: 0.0,
                servingGrams = product["serving_quantity"].number()?.takeIf { it > 0 },
                source = ProductSource.OPEN_FOOD_FACTS,
                micros = micros(n).encode(),
            )
        }

        /**
         * Нутриенты из карточки, если покупатели их заполнили. В Open Food Facts всё «_100g» — в граммах:
         * натрий 0,4 означает 400 мг. Натрий без записи считаем из соли (соль = натрий × 2,5).
         */
        internal fun micros(n: JsonObject): Nutrients {
            fun g(key: String) = n["${key}_100g"].number()?.takeIf { it >= 0 }
            fun mg(key: String) = g(key)?.let { it * 1000 }
            fun mcg(key: String) = g(key)?.let { it * 1_000_000 }
            return Nutrients.of(
                Nutrient.FIBER to g("fiber"),
                Nutrient.SUGARS to g("sugars"),
                Nutrient.SAT_FAT to g("saturated-fat"),
                Nutrient.MONO_FAT to g("monounsaturated-fat"),
                Nutrient.POLY_FAT to g("polyunsaturated-fat"),
                Nutrient.CHOLESTEROL to mg("cholesterol"),
                Nutrient.SODIUM to (mg("sodium") ?: g("salt")?.let { it * 1000 / 2.5 }),
                Nutrient.POTASSIUM to mg("potassium"),
                Nutrient.CALCIUM to mg("calcium"),
                Nutrient.MAGNESIUM to mg("magnesium"),
                Nutrient.PHOSPHORUS to mg("phosphorus"),
                Nutrient.IRON to mg("iron"),
                Nutrient.ZINC to mg("zinc"),
                Nutrient.SELENIUM to mcg("selenium"),
                Nutrient.VIT_A to mcg("vitamin-a"),
                Nutrient.VIT_D to mcg("vitamin-d"),
                Nutrient.VIT_E to mg("vitamin-e"),
                Nutrient.VIT_K to mcg("vitamin-k"),
                Nutrient.VIT_C to mg("vitamin-c"),
                Nutrient.B1 to mg("vitamin-b1"),
                Nutrient.B2 to mg("vitamin-b2"),
                Nutrient.B3 to mg("vitamin-pp"),
                Nutrient.B6 to mg("vitamin-b6"),
                Nutrient.FOLATE to mcg("vitamin-b9"),
                Nutrient.B12 to mcg("vitamin-b12"),
                Nutrient.CAFFEINE to mg("caffeine"),
                Nutrient.ALCOHOL to n["alcohol_100g"].number()?.takeIf { it > 0 }?.let { it * 0.789 },
            )
        }

        /**
         * Состав и метки из карточки. null — в ответе нет ничего о составе (например, выдача поиска,
         * где эти поля не запрашиваются).
         */
        internal fun composition(product: JsonObject, n: JsonObject): ProductComposition? {
            fun tags(key: String): List<String> =
                (product[key] as? JsonArray)?.mapNotNull { it.text()?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
            val text = listOf("ingredients_text_ru", "ingredients_text", "ingredients_text_en")
                .firstNotNullOfOrNull { product[it].localized()?.trim()?.takeIf(String::isNotEmpty) }
            val markers = (product["nova_groups_markers"] as? JsonObject)?.get("4") as? JsonArray
            val c = ProductComposition(
                ingredients = text?.replace(Regex("\\s+"), " "),
                additives = tags("additives_tags"),
                nova = product["nova_group"].number()?.toInt()?.takeIf { it in 1..4 },
                novaMarkers = markers?.mapNotNull { (it as? JsonArray)?.getOrNull(1).text() }.orEmpty(),
                nutriScore = product["nutriscore_grade"].text()?.lowercase()?.takeIf { it.length == 1 && it[0] in 'a'..'e' },
                nutriScoreValue = product["nutriscore_score"].number()?.toInt(),
                allergens = tags("allergens_tags"),
                traces = tags("traces_tags"),
                analysis = tags("ingredients_analysis_tags"),
                categories = tags("categories_tags"),
                ingredientTags = tags("ingredients_tags"),
                fruitsVeg = (
                    n["fruits-vegetables-legumes-estimate-from-ingredients_100g"]
                        ?: n["fruits-vegetables-nuts-estimate-from-ingredients_100g"]
                    ).number(),
                transFat = n["trans-fat_100g"].number()?.takeIf { it >= 0 },
                labels = tags("labels_tags"),
            )
            return c.takeUnless { it.isEmpty }
        }

        /** Строка или словарь по языкам ({"ru": …, "en": …}) — берём русский, потом основной. */
        private fun JsonElement?.localized(): String? = when (this) {
            is JsonPrimitive -> contentOrNull
            is JsonObject -> (this["ru"] ?: this["main"] ?: this["en"] ?: values.firstOrNull()).text()
            else -> null
        }

        /** Строка или массив строк (бренды в новом поиске приходят списком). */
        private fun JsonElement?.firstText(): String? = when (this) {
            is JsonPrimitive -> contentOrNull
            is JsonArray -> firstOrNull().text()
            else -> null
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
