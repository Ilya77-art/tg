package app.porcia.data.remote

import app.porcia.domain.Sex
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.PaymentRequiredException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.ServiceUnavailableException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.Duration

class AiException(message: String) : Exception(message)

@Serializable
data class FoodItem(
    val name: String,
    val grams: Double,
    val kcal: Double,
    @SerialName("protein_g") val protein: Double,
    @SerialName("fat_g") val fat: Double,
    @SerialName("carbs_g") val carbs: Double,
)

@Serializable
data class FoodAnalysis(
    val items: List<FoodItem>,
    val confidence: String,
    val comment: String,
)

@Serializable
data class BodyAnalysis(
    @SerialName("body_fat_percent") val percent: Double,
    @SerialName("range_low") val low: Double,
    @SerialName("range_high") val high: Double,
    val confidence: String,
    @SerialName("visible_signs") val visibleSigns: String,
    val comment: String,
)

data class BodyContext(
    val sex: Sex,
    val age: Int,
    val heightCm: Double,
    val weightKg: Double,
    val waistCm: Double?,
)

/**
 * Распознавание еды и оценка % жира по фото через Claude API.
 * Ключ пользователь вводит в профиле; он хранится только на устройстве.
 */
class ClaudeVision(private val apiKey: suspend () -> String) {

    private var cached: Pair<String, AnthropicClient>? = null

    suspend fun analyzeFood(jpegBase64: String, hint: String?): FoodAnalysis {
        val text = buildString {
            append("Оцени, что на фото и сколько это по калориям и БЖУ.")
            if (!hint.isNullOrBlank()) append("\nПодсказка от пользователя: ").append(hint.trim())
        }
        return run(foodParams(jpegBase64, text), FoodAnalysis.serializer())
    }

    suspend fun analyzeBody(jpegBase64: String, ctx: BodyContext): BodyAnalysis {
        val text = buildString {
            append("Параметры: пол — ${if (ctx.sex == Sex.MALE) "мужской" else "женский"}, ")
            append("возраст ${ctx.age}, рост ${fmt(ctx.heightCm)} см, вес ${fmt(ctx.weightKg)} кг")
            ctx.waistCm?.let { append(", талия ${fmt(it)} см") }
            append(".\nОцени процент жира в теле по фото.")
        }
        return run(bodyParams(jpegBase64, text), BodyAnalysis.serializer())
    }

    private suspend fun <T> run(params: MessageCreateParams, serializer: kotlinx.serialization.KSerializer<T>): T {
        val key = apiKey()
        if (key.isBlank()) {
            throw AiException("Добавьте API-ключ Anthropic в разделе «Профиль», чтобы распознавать фото.")
        }
        return withContext(Dispatchers.IO) {
            try {
                val message = client(key).beta().messages().create(params)
                when (message.stopReason().orElse(null)) {
                    BetaStopReason.REFUSAL -> throw AiException(
                        "Модель не стала анализировать это фото. Попробуйте другой снимок.",
                    )
                    BetaStopReason.MAX_TOKENS -> throw AiException("Ответ получился слишком длинным. Попробуйте ещё раз.")
                    else -> Unit
                }
                val text = message.content().mapNotNull { block -> block.text().orElse(null)?.text() }.joinToString("")
                json.decodeFromString(serializer, text)
            } catch (e: UnauthorizedException) {
                throw AiException("API-ключ не подходит. Проверьте его в разделе «Профиль».")
            } catch (e: PermissionDeniedException) {
                throw AiException("У этого ключа нет доступа к модели $MODEL.")
            } catch (e: PaymentRequiredException) {
                throw AiException("На аккаунте Anthropic закончился баланс.")
            } catch (e: RateLimitException) {
                throw AiException("Слишком много запросов. Подождите минуту и повторите.")
            } catch (e: OverloadedException) {
                throw AiException("Сервис сейчас перегружен. Повторите через минуту.")
            } catch (e: ServiceUnavailableException) {
                throw AiException("Сервис временно недоступен. Повторите через минуту.")
            } catch (e: InternalServerException) {
                throw AiException("Ошибка на стороне сервиса. Повторите попытку.")
            } catch (e: BadRequestException) {
                throw AiException("Запрос отклонён: ${e.message}")
            } catch (e: AnthropicServiceException) {
                throw AiException("Ошибка сервиса (${e.statusCode()}). Повторите попытку.")
            } catch (e: AnthropicIoException) {
                throw AiException("Нет связи с сервером. Проверьте интернет.")
            } catch (e: SerializationException) {
                throw AiException("Не удалось разобрать ответ модели. Попробуйте ещё раз.")
            } catch (e: IllegalArgumentException) {
                throw AiException("Не удалось разобрать ответ модели. Попробуйте ещё раз.")
            }
        }
    }

    @Synchronized
    private fun client(key: String): AnthropicClient {
        cached?.let { (k, c) -> if (k == key) return c else c.close() }
        val c = AnthropicOkHttpClient.builder()
            .apiKey(key)
            .timeout(Duration.ofSeconds(120))
            .build()
        cached = key to c
        return c
    }

    companion object {
        const val MODEL = "claude-opus-5-5"

        private val json = Json { ignoreUnknownKeys = true }

        private const val FOOD_SYSTEM = """Ты — нутрициолог в приложении для подсчёта калорий. По фотографии еды:
1. Найди все блюда, продукты и напитки в кадре. Сложное блюдо можно разбить на составляющие, если так точнее (например, «гречка», «куриная грудка», «соус»).
2. Оцени массу каждой порции в граммах по ориентирам: размер тарелки (обычно 24–27 см), приборы, руки, упаковка, толщина кусков.
3. Посчитай калории и БЖУ по типичному составу с учётом способа приготовления. Не забывай про масло для жарки, соусы и заправки — это частый источник скрытых калорий.
4. Если пользователь дал подсказку (вес, состав, марку), она важнее твоей визуальной оценки.
Названия пиши по-русски, коротко, с маленькой буквы не начинай. Числа — без единиц измерения.
confidence: high — продукты и порции видны чётко; medium — есть сомнения в составе или массе; low — плохо видно или блюдо неочевидно.
В comment в 1–2 предложениях объясни главное допущение (например, «считал, что салат заправлен 1 ст. л. масла»).
Если еды на фото нет — верни пустой items и объясни это в comment."""

        private const val BODY_SYSTEM = """Ты оцениваешь процент жира в теле по фотографии для фитнес-приложения. Это ориентир для отслеживания прогресса, а не медицинское заключение.
Смотри на визуальные признаки: видимость мышц пресса и их разделение, рельеф плеч и рук, вены, жировые складки на талии и боках, форму талии, распределение жира. Сопоставь с указанными ростом, весом, полом и возрастом.
Дай одну лучшую оценку body_fat_percent и реалистичный диапазон range_low–range_high.
confidence: high — тело хорошо видно (бельё или спортивная одежда, ровный свет, стоя в полный рост); medium — частично скрыто или неудачный ракурс; low — тело почти не видно.
visible_signs — 1–2 предложения о том, на что ты опирался.
comment — 1–2 предложения: если уверенность не высокая, подскажи, как переснять (свет сверху-спереди, расслабленная поза, анфас и профиль); иначе — короткий нейтральный комментарий без оценок внешности.
Если на фото нет человека — верни 0 для чисел, confidence low и объясни в comment."""

        private val FOOD_SCHEMA: Map<String, Any> = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "items" to mapOf(
                    "type" to "array",
                    "items" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "name" to mapOf("type" to "string"),
                            "grams" to mapOf("type" to "number"),
                            "kcal" to mapOf("type" to "number"),
                            "protein_g" to mapOf("type" to "number"),
                            "fat_g" to mapOf("type" to "number"),
                            "carbs_g" to mapOf("type" to "number"),
                        ),
                        "required" to listOf("name", "grams", "kcal", "protein_g", "fat_g", "carbs_g"),
                        "additionalProperties" to false,
                    ),
                ),
                "confidence" to mapOf("type" to "string", "enum" to listOf("low", "medium", "high")),
                "comment" to mapOf("type" to "string"),
            ),
            "required" to listOf("items", "confidence", "comment"),
            "additionalProperties" to false,
        )

        private val BODY_SCHEMA: Map<String, Any> = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "body_fat_percent" to mapOf("type" to "number"),
                "range_low" to mapOf("type" to "number"),
                "range_high" to mapOf("type" to "number"),
                "confidence" to mapOf("type" to "string", "enum" to listOf("low", "medium", "high")),
                "visible_signs" to mapOf("type" to "string"),
                "comment" to mapOf("type" to "string"),
            ),
            "required" to listOf("body_fat_percent", "range_low", "range_high", "confidence", "visible_signs", "comment"),
            "additionalProperties" to false,
        )

        internal fun foodParams(jpegBase64: String, text: String) =
            params(FOOD_SYSTEM, FOOD_SCHEMA, jpegBase64, text)

        internal fun bodyParams(jpegBase64: String, text: String) =
            params(BODY_SYSTEM, BODY_SCHEMA, jpegBase64, text)

        private fun params(system: String, schema: Map<String, Any>, jpegBase64: String, text: String): MessageCreateParams =
            MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L)
                .system(system)
                // Если основная модель откажет, сервер сам повторит запрос на подходящей модели.
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .outputConfig(
                    BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.MEDIUM)
                        .format(
                            BetaJsonOutputFormat.builder()
                                .schema(
                                    BetaJsonOutputFormat.Schema.builder()
                                        .putAllAdditionalProperties(schema.mapValues { JsonValue.from(it.value) })
                                        .build(),
                                )
                                .build(),
                        )
                        .build(),
                )
                .addUserMessageOfContentBlockParams(
                    listOf(
                        BetaContentBlockParam.ofImage(
                            BetaImageBlockParam.builder()
                                .source(
                                    BetaBase64ImageSource.builder()
                                        .data(jpegBase64)
                                        .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                        .build(),
                                )
                                .build(),
                        ),
                        BetaContentBlockParam.ofText(text),
                    ),
                )
                .build()

        private fun fmt(v: Double): String =
            if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)
    }
}
