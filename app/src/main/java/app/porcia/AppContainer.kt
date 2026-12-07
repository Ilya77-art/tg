package app.porcia

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import app.porcia.data.BodyRepository
import app.porcia.data.DiaryRepository
import app.porcia.data.ProfileStore
import app.porcia.data.StoredProfile
import app.porcia.data.db.AppDatabase
import app.porcia.data.vision.BodyAnalyzer
import app.porcia.data.vision.FoodRecognizer
import app.porcia.data.vision.LabelReader
import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.domain.UserProfile
import app.porcia.domain.food.FoodCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.porcia.notify.EveningSummary
import app.porcia.widget.PlateWidget

class AppContainer(private val context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = AppDatabase.create(context)
    val profileStore = ProfileStore(context)
    val diary = DiaryRepository(db.foodDao(), db.productDao(), OpenFoodFactsClient(), db.photoChoiceDao(), db.photoMemoryDao())
    val body = BodyRepository(db.bodyDao())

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
            catalog.plus(extra)
        }
    }

    suspend fun fullCatalog(): FoodCatalog = fullCatalogLoad.value.await()

    /** Компьютерное зрение на телефоне: модели грузятся при первом фото. */
    val labelReader = LabelReader()

    val foodRecognizer = FoodRecognizer(
        context,
        catalog = { fullCatalog() },
        choices = { diary.photoChoices(it) },
        memory = { diary.photoMemory() },
    )
    val bodyAnalyzer = BodyAnalyzer(context)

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

class PorciaApp : Application() {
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
