package app.porcia.data

import app.porcia.AppContainer
import app.porcia.domain.DatedValue
import app.porcia.domain.Forecast
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.domain.RealExpenditure
import app.porcia.domain.TrendForecast
import app.porcia.domain.UserProfile
import app.porcia.domain.WeightProjection
import app.porcia.domain.advice.AdviceInput
import app.porcia.domain.advice.AdviceReport
import app.porcia.domain.advice.Recommendations
import app.porcia.ui.diaryToday
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate

/** Всё, что приложение выводит из ваших записей: норма, реальный расход, прогнозы и советы. */
data class Insights(
    val today: LocalDate,
    val stored: StoredProfile,
    val profile: UserProfile,
    val plan: NutritionPlan,
    val weights: List<DatedValue>,
    val expenditure: RealExpenditure?,
    val trend: TrendForecast?,
    val projection: WeightProjection,
    val report: AdviceReport,
) {
    val startDate: LocalDate get() = LocalDate.ofEpochDay(stored.startEpochDay)
    val calibratedOn: LocalDate? get() = stored.calibratedEpochDay.takeIf { it > 0 }?.let(LocalDate::ofEpochDay)
}

/** Первые 2 недели после начала уходят вода и гликоген — по ним расход не считаем. */
private const val WATER_WEEKS_DAYS = 14L

fun AppContainer.insights(today: LocalDate = diaryToday()): Flow<Insights?> = combine(
    profileStore.profile,
    userProfile,
    body.weights,
    body.measurements,
    diary.dailyNutrition(today.minusDays(35), today),
) { stored, profile, weightRows, measurements, intake ->
    if (stored == null || profile == null) return@combine null
    val weights = weightRows.map { DatedValue(LocalDate.ofEpochDay(it.epochDay), it.weightKg) }.sortedBy { it.date }
    val plan = NutritionCalculator.plan(profile, today)
    val startDate = LocalDate.ofEpochDay(stored.startEpochDay)
    val expenditure = Forecast.realExpenditure(
        today, weights, intake, plan.formulaTdee, notBefore = startDate.plusDays(WATER_WEEKS_DAYS),
    )
    val trend = Forecast.trend(weights, profile.targetWeightKg, today)
    val projection = Forecast.planProjection(profile, profile.weightKg, stored.startWeightKg, today)
    val sorted = measurements.sortedBy { it.epochDay }
    val waist = sorted.lastOrNull { it.waistCm != null }?.let { DatedValue(LocalDate.ofEpochDay(it.epochDay), it.waistCm!!) }
    val calibratedOn = stored.calibratedEpochDay.takeIf { it > 0 }?.let(LocalDate::ofEpochDay)
    val report = Recommendations.build(
        AdviceInput(
            today = today,
            profile = profile,
            plan = plan,
            startDate = startDate,
            startWeightKg = stored.startWeightKg,
            weights = weights,
            intake = intake,
            waist = waist,
            lastMeasurement = sorted.lastOrNull()?.let { LocalDate.ofEpochDay(it.epochDay) },
            expenditure = expenditure,
            calibratedOn = calibratedOn,
        ),
    )
    Insights(today, stored, profile, plan, weights, expenditure, trend, projection, report)
}
