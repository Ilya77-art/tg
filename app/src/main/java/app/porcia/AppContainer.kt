package app.porcia

import android.app.Application
import android.content.Context
import app.porcia.data.BodyRepository
import app.porcia.data.DiaryRepository
import app.porcia.data.ProfileStore
import app.porcia.data.StoredProfile
import app.porcia.data.db.AppDatabase
import app.porcia.data.vision.BodyAnalyzer
import app.porcia.data.vision.FoodRecognizer
import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.domain.UserProfile
import app.porcia.domain.food.FoodCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class AppContainer(private val context: Context) {
    private val db = AppDatabase.create(context)
    val profileStore = ProfileStore(context)
    val diary = DiaryRepository(db.foodDao(), db.productDao(), OpenFoodFactsClient())
    val body = BodyRepository(db.bodyDao())

    /** Справочник блюд для распознавания по фото (assets/foods.tsv). */
    val catalog: FoodCatalog by lazy { FoodCatalog.parse(context.assets.open("foods.tsv").bufferedReader().use { it.readText() }) }

    /** Компьютерное зрение на телефоне: модели грузятся при первом фото. */
    val foodRecognizer = FoodRecognizer(context) { catalog }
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
    }
}

val Context.container: AppContainer get() = (applicationContext as PorciaApp).container
