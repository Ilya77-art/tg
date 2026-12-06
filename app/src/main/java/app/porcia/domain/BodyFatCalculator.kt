package app.porcia.domain

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

enum class BodyFatMethod(val title: String, val weight: Double, val description: String) {
    NAVY(
        "Обхваты (метод ВМС США)",
        3.0,
        "Рост, шея, талия и бёдра. Погрешность около ±3–4%.",
    ),
    PHOTO(
        "Замер по фото",
        2.0,
        "Обхваты по силуэту на фото (считается на телефоне) → формулы RFM и ВМС. Погрешность ±4–5%.",
    ),
    BMI(
        "По ИМТ (Деуренберг)",
        1.0,
        "Только рост, вес и возраст. Грубая оценка, ±5% и больше.",
    ),
}

data class MethodEstimate(val method: BodyFatMethod, val percent: Double)

data class BodyFatEstimate(
    val percent: Double,
    val low: Double,
    val high: Double,
    val parts: List<MethodEstimate>,
    val category: BodyFatCategory,
    val fatMassKg: Double,
    val leanMassKg: Double,
)

data class BodyFatCategory(val title: String, val description: String, val range: String)

object BodyFatCalculator {

    /**
     * Формула ВМС США (Hodgdon & Beckett), сантиметры.
     * Для женщин нужен обхват бёдер. Возвращает null при неправдоподобных замерах.
     */
    fun navy(sex: Sex, heightCm: Double, neckCm: Double, waistCm: Double, hipCm: Double?): Double? {
        if (heightCm <= 0 || neckCm <= 0 || waistCm <= 0) return null
        val value = when (sex) {
            Sex.MALE -> {
                val d = waistCm - neckCm
                if (d <= 0) return null
                495.0 / (1.0324 - 0.19077 * log10(d) + 0.15456 * log10(heightCm)) - 450.0
            }
            Sex.FEMALE -> {
                val hip = hipCm ?: return null
                val d = waistCm + hip - neckCm
                if (d <= 0) return null
                495.0 / (1.29579 - 0.35004 * log10(d) + 0.22100 * log10(heightCm)) - 450.0
            }
        }
        return value.takeIf { it.isFinite() }?.coerceIn(2.0, 65.0)
    }

    /** Формула Деуренберга (1991) по ИМТ. */
    fun deurenberg(sex: Sex, age: Int, bmi: Double): Double {
        val s = if (sex == Sex.MALE) 1.0 else 0.0
        return (1.20 * bmi + 0.23 * age - 10.8 * s - 5.4).coerceIn(2.0, 65.0)
    }

    /**
     * Сводная оценка: взвешенное среднее доступных методов
     * (обхваты весомее фото, фото весомее ИМТ). Диапазон — разброс методов
     * плюс типичная погрешность самого точного из них.
     */
    fun combine(sex: Sex, weightKg: Double, parts: List<MethodEstimate>): BodyFatEstimate? {
        if (parts.isEmpty()) return null
        val totalWeight = parts.sumOf { it.method.weight }
        val value = parts.sumOf { it.percent * it.method.weight } / totalWeight
        val bestError = when {
            parts.any { it.method == BodyFatMethod.NAVY } -> 3.0
            parts.any { it.method == BodyFatMethod.PHOTO } -> 4.0
            else -> 5.0
        }
        val low = max(2.0, min(parts.minOf { it.percent }, value - bestError))
        val high = min(65.0, max(parts.maxOf { it.percent }, value + bestError))
        val fat = weightKg * value / 100.0
        return BodyFatEstimate(
            percent = value,
            low = low,
            high = high,
            parts = parts,
            category = category(sex, value),
            fatMassKg = fat,
            leanMassKg = weightKg - fat,
        )
    }

    /** Категории Американского совета по физическим упражнениям (ACE). */
    fun category(sex: Sex, percent: Double): BodyFatCategory {
        val male = sex == Sex.MALE
        return when {
            percent < (if (male) 6.0 else 14.0) -> BodyFatCategory(
                "Минимальный",
                "Уровень соревнующихся атлетов. Долго держать такой процент вредно для здоровья.",
                if (male) "2–5%" else "10–13%",
            )
            percent < (if (male) 14.0 else 21.0) -> BodyFatCategory(
                "Спортивный",
                "Хорошо видна мускулатура. Типично для регулярно тренирующихся.",
                if (male) "6–13%" else "14–20%",
            )
            percent < (if (male) 18.0 else 25.0) -> BodyFatCategory(
                "Подтянутый",
                "Здоровый уровень, фигура выглядит спортивной.",
                if (male) "14–17%" else "21–24%",
            )
            percent < (if (male) 25.0 else 32.0) -> BodyFatCategory(
                "Средний",
                "Типичный уровень. Снижение улучшит рельеф и здоровье.",
                if (male) "18–24%" else "25–31%",
            )
            else -> BodyFatCategory(
                "Повышенный",
                "Выше нормы — повышенный риск для сердца и обмена веществ. Снижение веса даст заметный эффект.",
                if (male) "25% и выше" else "32% и выше",
            )
        }
    }
}
