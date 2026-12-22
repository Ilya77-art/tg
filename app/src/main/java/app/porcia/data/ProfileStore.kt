package app.porcia.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Challenge
import app.porcia.domain.ChallengeKind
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
    /** Поправка расхода по реальным данным и день, когда её сделали (0 — не уточняли). */
    val tdeeCalibration: Double = 1.0,
    val calibratedEpochDay: Long = 0L,
)

/** Оформление: «Авто» — как в системе, или всегда светлое, или всегда тёмное. */
enum class ThemeMode(val title: String) {
    SYSTEM("Авто"),
    LIGHT("Светлая"),
    DARK("Тёмная"),
}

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
        val calibration = doublePreferencesKey("tdee_calibration")
        val calibratedDay = longPreferencesKey("calibrated_day")
        val theme = stringPreferencesKey("theme")
        val focus = stringPreferencesKey("focus_nutrient")
        val eveningSummary = booleanPreferencesKey("evening_summary")
        val ringSummary = booleanPreferencesKey("ring_summary")
        val heroEaten = booleanPreferencesKey("hero_eaten")
        val challenges = stringPreferencesKey("challenges")
        val challengesDone = stringPreferencesKey("challenges_done")
    }

    val focusNutrient: Flow<String?> = context.dataStore.data.map { it[Keys.focus] }
    suspend fun focus(key: String?) {
        context.dataStore.edit { p -> if (key == null) p.remove(Keys.focus) else p[Keys.focus] = key }
    }

    /** Начатые челленджи (идущие и законченные, пока их не убрали с экрана). */
    val challenges: Flow<List<Challenge>> = context.dataStore.data.map { Challenge.decode(it[Keys.challenges]) }

    /** Сколько челленджей пройдено целиком — для строки «Пройдено: 3». */
    val challengesCompleted: Flow<Int> = context.dataStore.data.map { it[Keys.challengesDone]?.toIntOrNull() ?: 0 }

    suspend fun startChallenge(c: Challenge) {
        context.dataStore.edit { p ->
            val list = Challenge.decode(p[Keys.challenges]).filter { it.kind != c.kind }
            p[Keys.challenges] = Challenge.encode(list + c)
        }
    }

    /** Убрать челлендж; [completed] — он пройден, засчитать. */
    suspend fun removeChallenge(kind: ChallengeKind, completed: Boolean) {
        context.dataStore.edit { p ->
            p[Keys.challenges] = Challenge.encode(Challenge.decode(p[Keys.challenges]).filter { it.kind != kind })
            if (completed) p[Keys.challengesDone] = ((p[Keys.challengesDone]?.toIntOrNull() ?: 0) + 1).toString()
        }
    }

    /** Присылать итог дня уведомлением в 21:00. По умолчанию выключено: уведомления — только по согласию. */
    val eveningSummary: Flow<Boolean> = context.dataStore.data.map { it[Keys.eveningSummary] ?: false }

    suspend fun setEveningSummary(on: Boolean) {
        context.dataStore.edit { it[Keys.eveningSummary] = on }
    }

    val ringSummary: Flow<Boolean> = context.dataStore.data.map { it[Keys.ringSummary] ?: true }

    suspend fun setRingSummary(on: Boolean) {
        context.dataStore.edit { it[Keys.ringSummary] = on }
    }

    /** По нажатию на сводку показываем съеденное вместо остатка. */
    val heroEaten: Flow<Boolean> = context.dataStore.data.map { it[Keys.heroEaten] ?: false }

    suspend fun setHeroEaten(on: Boolean) {
        context.dataStore.edit { it[Keys.heroEaten] = on }
    }

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { p ->
        p[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.theme] = mode.name }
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
            tdeeCalibration = p[Keys.calibration] ?: 1.0,
            calibratedEpochDay = p[Keys.calibratedDay] ?: 0L,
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
            p[Keys.calibration] = profile.tdeeCalibration
            p[Keys.calibratedDay] = profile.calibratedEpochDay
            p.remove(stringPreferencesKey("anthropic_api_key")) // ключ облачного распознавания из версии 1.0 больше не нужен
        }
    }

    /** Уточнить расход по реальным данным; 1.0 — вернуть расчёт по формуле. */
    suspend fun setCalibration(value: Double, epochDay: Long) {
        context.dataStore.edit { p ->
            p[Keys.calibration] = value
            p[Keys.calibratedDay] = if (value == 1.0) 0L else epochDay
        }
    }

    /** Стереть анкету — приложение снова покажет знакомство. Оформление остаётся. */
    suspend fun clear() {
        context.dataStore.edit { p ->
            val theme = p[Keys.theme]
            p.clear()
            theme?.let { p[Keys.theme] = it }
        }
    }
}
