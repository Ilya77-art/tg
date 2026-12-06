package app.porcia.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "profile")

/** То, что пользователь вводит один раз; текущий вес и % жира берутся из журнала. */
data class StoredProfile(
    val sex: Sex,
    val age: Int,
    val heightCm: Double,
    val targetWeightKg: Double,
    val activity: ActivityLevel,
    val paceKgPerWeek: Double,
    val startWeightKg: Double,
    val startEpochDay: Long,
)

class ProfileStore(private val context: Context) {

    private object Keys {
        val sex = stringPreferencesKey("sex")
        val age = intPreferencesKey("age")
        val height = doublePreferencesKey("height")
        val target = doublePreferencesKey("target")
        val activity = stringPreferencesKey("activity")
        val pace = doublePreferencesKey("pace")
        val startWeight = doublePreferencesKey("start_weight")
        val startDay = longPreferencesKey("start_day")
    }

    /** null — анкета ещё не заполнена. */
    val profile: Flow<StoredProfile?> = context.dataStore.data.map { p ->
        val sex = p[Keys.sex] ?: return@map null
        StoredProfile(
            sex = Sex.valueOf(sex),
            age = p[Keys.age] ?: 30,
            heightCm = p[Keys.height] ?: 170.0,
            targetWeightKg = p[Keys.target] ?: 70.0,
            activity = p[Keys.activity]?.let { ActivityLevel.valueOf(it) } ?: ActivityLevel.LIGHT,
            paceKgPerWeek = p[Keys.pace] ?: 0.5,
            startWeightKg = p[Keys.startWeight] ?: 70.0,
            startEpochDay = p[Keys.startDay] ?: 0L,
        )
    }

    suspend fun save(profile: StoredProfile) {
        context.dataStore.edit { p ->
            p[Keys.sex] = profile.sex.name
            p[Keys.age] = profile.age
            p[Keys.height] = profile.heightCm
            p[Keys.target] = profile.targetWeightKg
            p[Keys.activity] = profile.activity.name
            p[Keys.pace] = profile.paceKgPerWeek
            p[Keys.startWeight] = profile.startWeightKg
            p[Keys.startDay] = profile.startEpochDay
            p.remove(stringPreferencesKey("anthropic_api_key")) // ключ облачного распознавания из версии 1.0 больше не нужен
        }
    }

    /** Стереть анкету — приложение снова покажет знакомство. */
    suspend fun clear() {
        context.dataStore.edit { it.clear() }
    }
}
