package app.porcia.domain

enum class Sex(val title: String) {
    MALE("Мужской"),
    FEMALE("Женский"),
}

enum class ActivityLevel(val factor: Double, val title: String, val description: String) {
    SEDENTARY(1.2, "Минимальная", "Сидячая работа, почти без спорта"),
    LIGHT(1.375, "Лёгкая", "1–3 тренировки в неделю или много ходьбы"),
    MODERATE(1.55, "Средняя", "3–5 тренировок в неделю"),
    HIGH(1.725, "Высокая", "6–7 тренировок в неделю"),
    VERY_HIGH(1.9, "Очень высокая", "Физическая работа и ежедневные тренировки"),
}

enum class GoalType(val title: String) {
    LOSE("Снижение веса"),
    MAINTAIN("Поддержание веса"),
    GAIN("Набор веса"),
}

/**
 * Параметры пользователя. [weightKg] — текущий вес (последняя запись),
 * [bodyFatPercent] — последняя оценка процента жира, если она есть.
 */
data class UserProfile(
    val sex: Sex,
    val age: Int,
    val heightCm: Double,
    val weightKg: Double,
    val targetWeightKg: Double,
    val activity: ActivityLevel,
    val paceKgPerWeek: Double,
    val bodyFatPercent: Double? = null,
    /** Поправка к расходу по формуле — из реального расхода по записям (1.0 — без поправки). */
    val tdeeCalibration: Double = 1.0,
) {
    val bmi: Double get() = bmi(weightKg, heightCm)
}

fun bmi(weightKg: Double, heightCm: Double): Double {
    val m = heightCm / 100.0
    return weightKg / (m * m)
}

/** Допустимые темпы изменения веса, кг в неделю. */
val PACE_OPTIONS = listOf(0.25, 0.5, 0.75, 1.0)
