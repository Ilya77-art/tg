package app.porcia.data

import app.porcia.data.db.FoodEntryEntity
import app.porcia.domain.NutritionPlan
import app.porcia.domain.Sex
import app.porcia.domain.UserProfile
import app.porcia.domain.advice.Advice
import app.porcia.domain.advice.DayReview
import app.porcia.domain.advice.EatenFood
import app.porcia.domain.advice.SituationalTips
import app.porcia.domain.advice.Tip
import app.porcia.domain.food.NutrientAnalysis
import app.porcia.domain.food.NutrientIntake
import app.porcia.domain.food.NutrientNorms
import app.porcia.domain.food.NutrientReport
import app.porcia.domain.food.Nutrients
import java.time.LocalTime

fun FoodEntryEntity.eaten() = EatenFood(name, kcal, protein, fat, carbs, Nutrients.decode(micros))

/** Витамины и минералы за день по нормам для этого человека; null — записей нет. */
fun dayNutrients(entries: List<FoodEntryEntity>, profile: UserProfile?, plan: NutritionPlan?): NutrientReport? {
    if (entries.isEmpty()) return null
    return NutrientAnalysis.report(
        entries.map { NutrientIntake(it.epochDay, it.kcal, it.micros) },
        NutrientNorms.forPerson(profile?.sex ?: Sex.FEMALE, profile?.age ?: 30, plan?.targetKcal?.toDouble() ?: 2000.0),
    )
}

/** Итог дня по записям: вердикт и до трёх шагов на завтра. */
fun dayReview(
    entries: List<FoodEntryEntity>,
    plan: NutritionPlan,
    nutrients: NutrientReport?,
    weekly: List<Advice>,
    isToday: Boolean,
): DayReview? = SituationalTips.dayReview(entries.map { it.eaten() }, plan, nutrients, weekly, isToday)

/**
 * Подсказка после записи [logged]: [dayEntries] — все записи за этот день, включая новые.
 * Несколько блюд с одного фото считаются одной едой.
 */
fun tipAfterLogging(
    logged: LoggedFood,
    dayEntries: List<FoodEntryEntity>,
    plan: NutritionPlan,
    now: LocalTime,
    skip: Set<String>,
): Tip? {
    val added = logged.entries.map { it.eaten() }
    if (added.isEmpty()) return null
    val combined = EatenFood(
        name = added.joinToString(", ") { it.name },
        kcal = added.sumOf { it.kcal },
        protein = added.sumOf { it.protein },
        fat = added.sumOf { it.fat },
        carbs = added.sumOf { it.carbs },
        micros = added.fold(Nutrients.EMPTY) { acc, e -> acc + e.micros },
    )
    val before = dayEntries.filter { it.id !in logged.ids }.map { it.eaten() }
    return SituationalTips.afterAdd(combined, before, plan, now, skip)
}
