package app.porcia.domain

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Энергия, запасённая в 1 кг жировой ткани, ккал. */
const val KCAL_PER_KG_FAT = 7700.0

/** Дефицит не больше этой доли от расхода — так худеют без потери мышц и срывов. */
const val MAX_DEFICIT_SHARE = 0.25

/** Профицит при наборе — не больше этой доли от расхода. */
const val MAX_SURPLUS_SHARE = 0.15

enum class BmrMethod(val title: String, val description: String) {
    MIFFLIN(
        "Миффлин — Сан Жеор",
        "Считает по полу, возрасту, росту и весу. Точность ±10%.",
    ),
    KATCH(
        "Кетч — МакАрдл",
        "Учитывает сухую массу тела из вашего процента жира — точнее для вас.",
    ),
}

data class NutritionPlan(
    val goal: GoalType,
    val bmr: Int,
    val bmrMethod: BmrMethod,
    /** Расход с учётом поправки по реальным данным. */
    val tdee: Int,
    /** Расход по формуле, без поправки. */
    val formulaTdee: Int,
    val targetKcal: Int,
    /** Положительное значение — дефицит, отрицательное — профицит. */
    val dailyDelta: Int,
    val actualPaceKgPerWeek: Double,
    val proteinG: Int,
    val fatG: Int,
    val carbsG: Int,
    val weeksToGoal: Int?,
    val goalDate: LocalDate?,
    val notes: List<String>,
)

object NutritionCalculator {

    fun mifflinStJeor(sex: Sex, age: Int, heightCm: Double, weightKg: Double): Double {
        val base = 10.0 * weightKg + 6.25 * heightCm - 5.0 * age
        return if (sex == Sex.MALE) base + 5.0 else base - 161.0
    }

    fun katchMcArdle(weightKg: Double, bodyFatPercent: Double): Double {
        val leanMass = weightKg * (1.0 - bodyFatPercent / 100.0)
        return 370.0 + 21.6 * leanMass
    }

    fun minimumKcal(sex: Sex): Int = if (sex == Sex.MALE) 1500 else 1200

    fun goalType(weightKg: Double, targetKg: Double): GoalType = when {
        weightKg - targetKg > 0.5 -> GoalType.LOSE
        targetKg - weightKg > 0.5 -> GoalType.GAIN
        else -> GoalType.MAINTAIN
    }

    fun plan(profile: UserProfile, today: LocalDate = LocalDate.now()): NutritionPlan {
        val notes = mutableListOf<String>()
        val bf = profile.bodyFatPercent?.takeIf { it in 3.0..60.0 }

        val method = if (bf != null) BmrMethod.KATCH else BmrMethod.MIFFLIN
        val bmr = if (bf != null) {
            katchMcArdle(profile.weightKg, bf)
        } else {
            mifflinStJeor(profile.sex, profile.age, profile.heightCm, profile.weightKg)
        }
        val formulaTdee = bmr * profile.activity.factor
        val calibration = profile.tdeeCalibration.coerceIn(Forecast.MIN_CALIBRATION, Forecast.MAX_CALIBRATION)
        val tdee = formulaTdee * calibration
        if (abs(calibration - 1.0) >= 0.01) {
            val pct = ((calibration - 1.0) * 100).roundToInt()
            notes += "Расход уточнён по вашим записям еды и взвешиваниям: ${if (pct > 0) "+" else "−"}${abs(pct)}% к формуле."
        }
        val goal = goalType(profile.weightKg, profile.targetWeightKg)
        val floor = minimumKcal(profile.sex).toDouble()

        var kcal: Double
        var delta: Double
        when (goal) {
            GoalType.LOSE -> {
                val requested = profile.paceKgPerWeek * KCAL_PER_KG_FAT / 7.0
                val maxDeficit = tdee * MAX_DEFICIT_SHARE
                delta = min(requested, maxDeficit)
                if (requested > maxDeficit + 1) {
                    notes += "Темп снижен: дефицит ограничен 25% от расхода, чтобы худеть за счёт жира, а не мышц."
                }
                kcal = tdee - delta
                if (kcal < floor) {
                    kcal = floor
                    delta = max(0.0, tdee - floor)
                    notes += "Калорийность не опускается ниже ${floor.toInt()} ккал — это безопасный минимум. " +
                        "Чтобы худеть быстрее, добавьте активности."
                }
            }
            GoalType.GAIN -> {
                val requested = profile.paceKgPerWeek * KCAL_PER_KG_FAT / 7.0
                val maxSurplus = tdee * MAX_SURPLUS_SHARE
                val surplus = min(requested, maxSurplus)
                if (requested > maxSurplus + 1) {
                    notes += "Профицит ограничен 15% от расхода, чтобы набирать меньше жира."
                }
                delta = -surplus
                kcal = tdee + surplus
            }
            GoalType.MAINTAIN -> {
                delta = 0.0
                kcal = tdee
            }
        }

        val targetKcal = roundTo10(kcal)
        val actualPace = abs(delta) * 7.0 / KCAL_PER_KG_FAT

        // Белок: от сухой массы, если знаем % жира; иначе от веса,
        // при избыточном весе — от веса при ИМТ 25, чтобы не завышать.
        val heightM = profile.heightCm / 100.0
        val referenceWeight = if (profile.bmi > 27.0) 25.0 * heightM * heightM else profile.weightKg
        val proteinG = when {
            bf != null -> 2.2 * profile.weightKg * (1 - bf / 100.0)
            goal == GoalType.LOSE -> 1.8 * referenceWeight
            else -> 1.6 * referenceWeight
        }
        val fatG = max(targetKcal * 0.28 / 9.0, 0.6 * referenceWeight)
        val carbsG = max(0.0, (targetKcal - proteinG * 4 - fatG * 9) / 4.0)

        val diff = abs(profile.weightKg - profile.targetWeightKg)
        val weeks = if (goal != GoalType.MAINTAIN && actualPace > 0.01) {
            ceil(diff / actualPace).toInt()
        } else {
            null
        }

        val targetBmi = bmi(profile.targetWeightKg, profile.heightCm)
        if (targetBmi < 18.5) {
            notes += "Целевой вес соответствует ИМТ ${"%.1f".format(targetBmi)} — это ниже нормы (18,5). " +
                "Обсудите цель с врачом."
        }
        if (goal == GoalType.LOSE && delta <= 0.0) {
            notes += "При текущей активности дефицит не получается — увеличьте активность."
        }

        return NutritionPlan(
            goal = goal,
            bmr = bmr.roundToInt(),
            bmrMethod = method,
            tdee = tdee.roundToInt(),
            formulaTdee = formulaTdee.roundToInt(),
            targetKcal = targetKcal,
            dailyDelta = delta.roundToInt(),
            actualPaceKgPerWeek = actualPace,
            proteinG = proteinG.roundToInt(),
            fatG = fatG.roundToInt(),
            carbsG = carbsG.roundToInt(),
            weeksToGoal = weeks,
            goalDate = weeks?.let { today.plusWeeks(it.toLong()) },
            notes = notes,
        )
    }

    private fun roundTo10(v: Double): Int = ((v / 10.0).roundToInt()) * 10
}
