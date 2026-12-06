package app.porcia

import android.app.Application
import android.content.Context
import app.porcia.data.BodyRepository
import app.porcia.data.DiaryRepository
import app.porcia.data.ProfileStore
import app.porcia.data.StoredProfile
import app.porcia.data.db.AppDatabase
import app.porcia.data.remote.ClaudeVision
import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.domain.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

class AppContainer(context: Context) {
    private val db = AppDatabase.create(context)
    val profileStore = ProfileStore(context)
    val diary = DiaryRepository(db.foodDao(), db.productDao(), OpenFoodFactsClient())
    val body = BodyRepository(db.bodyDao())
    val claude = ClaudeVision { profileStore.apiKey.first() }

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
)

class PorciaApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.container: AppContainer get() = (applicationContext as PorciaApp).container
