package app.porcia

import androidx.camera.camera2.Camera2Config
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraXConfig
import android.util.Log
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import app.porcia.data.BodyRepository
import app.porcia.data.DiaryRepository
import app.porcia.data.ProfileStore
import app.porcia.data.StoredProfile
import app.porcia.data.barcode.OfflineBarcodes
import app.porcia.data.db.AppDatabase
import app.porcia.data.vision.BodyAnalyzer
import app.porcia.data.vision.FoodModelDownloads
import app.porcia.data.vision.FoodModelStore
import app.porcia.data.vision.FoodRecognizer
import app.porcia.data.vision.ModelState
import app.porcia.data.vision.CyrillicReader
import app.porcia.data.vision.LabelReader
import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.domain.UserProfile
import app.porcia.domain.food.IngredientLexicon
import app.porcia.domain.food.NameEstimator
import app.porcia.domain.food.FoodCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.porcia.domain.food.AdditiveBook
import app.porcia.domain.food.NanoMatcher
import app.porcia.data.vision.FoodAssistant
import app.porcia.data.vision.GeminiNano
import app.porcia.notify.EveningSummary
import app.porcia.widget.PlateWidget

class AppContainer(private val context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = AppDatabase.create(context)
    val profileStore = ProfileStore(context)
    /** Офлайн-база штрихкодов: 2,3 млн продуктов из выгрузки Open Food Facts (что в неё входит — tools/barcodes/build.py). */
    val barcodes: OfflineBarcodes by lazy { OfflineBarcodes.fromAssets(context.assets) }

    val packaged by lazy {
        fun lines(name: String) = runCatching {
            context.assets.open("barcodes/$name.tsv").bufferedReader().use { it.readLines() }
        }.getOrElse { emptyList() }
        app.porcia.data.barcode.PackagedSearch(barcodes, { lines("names") }, { lines("partial") }, { lines("codes") })
    }

    private val nameEstimator by lazy {
        NameEstimator.parse(context.assets.open(ESTIMATES).bufferedReader().use { it.readText() })
    }

    private val openFoodFacts = OpenFoodFactsClient()

    /** Картинки еды: свои снимки и фото продуктов из Open Food Facts. */
    val pictures = app.porcia.data.FoodPictures(
        java.io.File(context.filesDir, "pictures"),
        openFoodFacts,
        dishIds = { context.assets.list("dishes").orEmpty().map { it.substringBeforeLast('.') }.toSet() },
        dishNames = { catalog.foods.associate { it.name to it.id } },
    )

    val diary = DiaryRepository(
        db.foodDao(),
        db.productDao(),
        openFoodFacts,
        db.photoChoiceDao(),
        db.photoMemoryDao(),
        offline = barcodes,
        estimator = { nameEstimator },
    )
    val body = BodyRepository(db.bodyDao())
    val planner = db.weekDao()

    /** Перенос запускает те же подсказки, что и обычная запись, даже если лист уже закрыт. */
    suspend fun logPortion(row: app.porcia.data.db.PlannedFood, today: Long): Long? = appScope.async {
        val id = planner.confirm(row.id, today) ?: return@async null
        diary.afterLog(listOf(row.asEntry()), setOf(id))
        id
    }.await()

    val pantry = app.porcia.data.PantryRepository(db.pantryDao())

    /** Справочник блюд для распознавания по фото (assets/foods.tsv). */
    val catalog: FoodCatalog by lazy { FoodCatalog.parse(context.assets.open("foods.tsv").bufferedReader().use { it.readText() }) }

    /**
     * Весь справочник: подобранные блюда + база USDA и BLS (≈15 тыс. продуктов с витаминами и минералами).
     * Читается в фоне при первом поиске; если файл базы не прочитался — остаются подобранные блюда.
     */
    private val fullCatalogLoad = lazy {
        appScope.async(Dispatchers.IO) {
            val extra = runCatching {
                context.assets.open(FOOD_DATABASE).bufferedReader().useLines { FoodCatalog.parseDatabase(it) }
            }.getOrElse { emptyList() }
            catalog.plus(app.porcia.domain.food.RegionalMeals.from(catalog) + extra)
        }
    }

    suspend fun fullCatalog(): FoodCatalog = fullCatalogLoad.value.await()

    /** Справочник пищевых добавок (assets/additives.json): ≈700 добавок с оценкой риска и пояснениями. */
    val additives: AdditiveBook by lazy {
        AdditiveBook.parse(context.assets.open(ADDITIVES).bufferedReader().use { it.readText() })
    }

    /** Справочник без задержки главного потока: первый разбор файла — в фоне. */
    suspend fun additiveBook(): AdditiveBook = kotlinx.coroutines.withContext(Dispatchers.Default) { additives }

    /** Словарь слов составов: исправляет неуверенно прочитанные слова. */
    private val ingredientLexicon: IngredientLexicon by lazy {
        IngredientLexicon.parse(context.assets.open(CyrillicReader.LEXICON_ASSET).bufferedReader().use { it.readText() })
    }

    /** Рецепт со страницы сайта по ссылке, которую вставил человек. */
    var recipeFetcher: app.porcia.data.remote.RecipeFetcher = app.porcia.data.remote.RecipeFetcher()

    /** Компьютерное зрение на телефоне: модели грузятся при первом фото. */
    val labelReader = LabelReader(
        CyrillicReader(
            modelBytes = { context.assets.open(CyrillicReader.ASSET).use { it.readBytes() } },
            lexicon = { runCatching { ingredientLexicon }.getOrNull() },
        ),
    )

    /** Модель распознавания еды: скачивается по запросу (321 МБ), в APK её нет. */
    val foodModel = FoodModelStore(context)

    /** Новые версии из релизов GitHub: проверка, загрузка, установка, «Что нового». */
    val updates = app.porcia.data.update.UpdateManager(context, appScope)

    /** Готова ли модель и как идёт загрузка. В тестах подменяется. */
    var foodModelState: Flow<ModelState> = FoodModelDownloads.state(context, foodModel)

    fun downloadFoodModel(wifiOnly: Boolean) = FoodModelDownloads.start(context, wifiOnly)

    fun cancelFoodModel() = FoodModelDownloads.cancel(context)

    /** Удалить модель с телефона (освободить 306 МБ); скачать можно снова в любой момент. */
    fun deleteFoodModel() {
        FoodModelDownloads.cancel(context)
        foodRecognizer.trim()
        appScope.launch {
            kotlinx.coroutines.delay(300)
            foodModel.delete()
        }
    }

    val foodRecognizer = FoodRecognizer(
        context,
        foodModel,
        catalog = { fullCatalog() },
        choices = { diary.photoChoices(it) },
        memory = { diary.photoMemory() },
    )
    val bodyAnalyzer = BodyAnalyzer(context)

    /** Второе мнение о фото еды — Gemini Nano, если она есть на телефоне. В тестах подменяется. */
    var foodAssistant: FoodAssistant = GeminiNano(context)

    private val nanoPhrases by lazy {
        NanoMatcher.parsePhrases(context.assets.open(FOOD_PROMPTS).bufferedReader().use { it.readText() })
    }
    private var nanoMatcher: NanoMatcher? = null

    /** Сопоставление ответов Gemini Nano со справочником (английские описания блюд + весь справочник). */
    suspend fun nanoMatcher(): NanoMatcher = nanoMatcher
        ?: kotlinx.coroutines.withContext(Dispatchers.Default) { NanoMatcher(nanoPhrases, fullCatalog()) }.also { nanoMatcher = it }

    /** Профиль + текущий вес и % жира из журнала. null — анкета не заполнена. */
    val userProfile: Flow<UserProfile?> = combine(
        profileStore.profile,
        body.latestWeight,
        body.latestMeasurement,
    ) { stored, weight, measurement ->
        stored?.toUser(weight?.weightKg, measurement?.finalPercent)
    }
}

/** Большая база продуктов в assets. */
const val FOOD_DATABASE = "fooddb.tsv"

/** Как выглядят блюда на фото — английские описания (tools/vision/photo_prompts.tsv). */
const val FOOD_PROMPTS = "models/food_prompts.tsv"

/** КБЖУ по первым словам названия — для продуктов, у которых в базе только название. */
const val ESTIMATES = "barcodes/estimates.tsv"

/** Справочник добавок в assets. */
const val ADDITIVES = "additives.json"

fun StoredProfile.toUser(currentWeight: Double?, bodyFat: Double?) = UserProfile(
    sex = sex,
    age = age,
    heightCm = heightCm,
    weightKg = currentWeight ?: startWeightKg,
    targetWeightKg = targetWeightKg,
    activity = activity,
    paceKgPerWeek = paceKgPerWeek,
    bodyFatPercent = bodyFat,
    tdeeCalibration = tdeeCalibration,
)

/**
 * CameraX проверяет при запуске все камеры телефона; на некоторых моделях фронтальная или
 * дополнительная камера отвечает с ошибкой, и тогда не запускается вообще ничего. Сканеру нужна
 * только задняя — её одну и проверяем (заодно камера открывается быстрее).
 */
class PorciaApp : Application(), CameraXConfig.Provider {
    override fun getCameraXConfig(): CameraXConfig =
        CameraXConfig.Builder.fromConfig(Camera2Config.defaultConfig())
            .setAvailableCamerasLimiter(CameraSelector.DEFAULT_BACK_CAMERA)
            .setMinimumLoggingLevel(Log.WARN)
            .build()

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        container = AppContainer(this)
        // Модель распознавания еды занимает сотни мегабайт: в фоне отдаём память системе.
        registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) container.foodRecognizer.trim()
            }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = container.foodRecognizer.trim()
        })
        // Виджет «Тарелка дня» меняется сразу, как только что-то записали.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { runCatching { PlateWidget.follow(this@PorciaApp) } }
        // Итог дня в 21:00: если включён, убедиться, что следующий запланирован (после обновления, сбоя).
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            if (container.profileStore.eveningSummary.first()) {
                runCatching { EveningSummary.schedule(this@PorciaApp, fresh = false) }
            }
        }
    }
}

val Context.container: AppContainer get() = (applicationContext as PorciaApp).container
