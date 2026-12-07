package app.porcia.domain.advice

import app.porcia.domain.NutritionPlan
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.NutrientReport
import app.porcia.domain.food.NutrientStatus
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.NutrientNorms
import java.time.LocalTime
import kotlin.math.ceil

/** Тон подсказки — от него цвет и значок. Смысл всегда в словах, цвет только помогает. */
enum class TipTone { GOOD, IDEA, CAUTION }

data class Tip(val id: String, val tone: TipTone, val title: String, val text: String)

/** Запись дневника — ровно то, что нужно подсказкам. */
data class EatenFood(
    val name: String,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val micros: Nutrients = Nutrients.EMPTY,
)

/** Итог дня: вердикт по калориям и до трёх конкретных шагов на завтра. */
data class DayReview(
    val tone: TipTone,
    val headline: String,
    val detail: String,
    val tips: List<Tip>,
)

/**
 * Подсказки к конкретной ситуации, а не список «что может пригодиться»:
 *  - [afterAdd] — сразу после записи еды, только если в ней или в итоге дня есть повод;
 *  - [dayReview] — вечером и для прошедших дней: как прошёл день и что сделать завтра.
 * Пороги — те же нормы ВОЗ и EFSA, что и в остальном приложении.
 */
object SituationalTips {

    /**
     * Одна подсказка после записи [added] за сегодня, или null, если сказать нечего. [before] — что
     * уже было записано за день. [skip] — подсказки, которые сегодня уже показывали: одно и то же
     * дважды за день не повторяем.
     */
    fun afterAdd(
        added: EatenFood,
        before: List<EatenFood>,
        plan: NutritionPlan,
        now: LocalTime,
        skip: Set<String> = emptySet(),
    ): Tip? {
        if (added.kcal <= 0) return null
        val target = plan.targetKcal.toDouble()
        val kcalBefore = before.sumOf { it.kcal }
        val kcalAfter = kcalBefore + added.kcal
        val proteinBefore = before.sumOf { it.protein }
        val proteinAfter = proteinBefore + added.protein
        val fatBefore = before.sumOf { it.fat }
        val fatAfter = fatBefore + added.fat
        val remaining = target - kcalAfter
        val m = added.micros

        val rules = sequence {
            if (target > 0 && kcalBefore <= target && kcalAfter > target) {
                val over = kcalAfter - target
                yield(
                    if (over <= 100) {
                        Tip(
                            "kcal_reached", TipTone.IDEA,
                            "Норма на сегодня набрана",
                            "${Ru.int(kcalAfter)} из ${Ru.int(target)} ккал. Если ещё захочется есть — овощи, кефир " +
                                "или чай без сахара: сытно и почти без калорий.",
                        )
                    } else {
                        Tip(
                            "kcal_over", TipTone.CAUTION,
                            "Сверх нормы на ${Ru.int(over)} ккал",
                            "Один такой день результат не испортит — считается среднее за неделю. Завтра просто " +
                                "вернитесь к норме, голодать не нужно.",
                        )
                    },
                )
            }

            val alcohol = m[Nutrient.ALCOHOL] ?: 0.0
            if (alcohol >= 10) {
                yield(
                    Tip(
                        "alcohol", TipTone.CAUTION,
                        "Алкоголь — ${Ru.int(alcohol * 7)} ккал без сытости",
                        "Он не насыщает и снижает контроль над едой — к нему легко добавляется закуска. ВОЗ: " +
                            "безопасного количества нет. Если будете ещё — чередуйте с водой.",
                    ),
                )
            }

            val sugar = m[Nutrient.SUGARS]
            val limit = Norms.freeSugarLimitG(plan.targetKcal)
            if (sugar != null && limit > 0 && sugar >= limit * 0.5 && looksLikeFreeSugar(added, sugar)) {
                val drink = added.fat < 1.5 && added.protein < 1.5 && sugar * 4 >= added.kcal * 0.8
                yield(
                    Tip(
                        "sugar", TipTone.CAUTION,
                        "${Ru.int(sugar)} г сахара — ${Ru.int(sugar / limit * 100)}% дневного предела",
                        if (drink) {
                            "Сладкие напитки дают калории, но не сытость. Вода, чай или напиток без сахара " +
                                "сэкономили бы ${Ru.int(added.kcal)} ккал."
                        } else {
                            "ВОЗ советует добавленного сахара меньше 10% калорий — при вашей норме до ${Ru.int(limit)} г " +
                                "в день. Сладкое лучше после основной еды, а не вместо неё."
                        },
                    ),
                )
            }

            val sodium = m[Nutrient.SODIUM]
            if (sodium != null && sodium >= 1000) {
                val salt = Norms.saltG(sodium)
                yield(
                    Tip(
                        "salt", TipTone.CAUTION,
                        "Соли ≈${Ru.n1(salt)} г из ${Ru.int(Norms.SALT_LIMIT_G)} г на день",
                        "Остальную еду сегодня — без досаливания и соусов, больше овощей и воды: калий из овощей " +
                            "смягчает действие соли на давление.",
                    ),
                )
            }

            if ((now.hour >= 21 || now.hour < 4) && added.kcal >= 450) {
                yield(
                    Tip(
                        "late_heavy", TipTone.IDEA,
                        "Плотная еда поздно вечером",
                        "${Ru.int(added.kcal)} ккал перед сном могут мешать спать и сбивать завтрак. Удобнее ужинать " +
                            "за 3 часа до сна, а поздно — что-то лёгкое: кефир, творог, овощи.",
                    ),
                )
            }

            if (plan.fatG > 0 && fatBefore <= plan.fatG && fatAfter > plan.fatG + 3 && remaining > 150) {
                yield(
                    Tip(
                        "fat_reached", TipTone.IDEA,
                        "Жиры на сегодня — ${Ru.int(fatAfter)} из ${plan.fatG} г",
                        "До конца дня лучше нежирное: курица, рыба, крупы, овощи, творог до 5%.",
                    ),
                )
            }

            val proteinGap = plan.proteinG - proteinAfter
            if (now.hour in 10..19 && remaining in 200.0..800.0 && proteinGap >= 25) {
                proteinIdeas(proteinGap, remaining)?.let { ideas ->
                    yield(
                        Tip(
                            "protein_plan", TipTone.IDEA,
                            "Белка не хватает ${Ru.int(proteinGap)} г, до нормы ${Ru.int(remaining)} ккал",
                            "Добрать без лишних калорий: $ideas.",
                        ),
                    )
                }
            }

            if (plan.proteinG > 0 && proteinBefore < plan.proteinG && proteinAfter >= plan.proteinG) {
                yield(
                    Tip(
                        "protein_done", TipTone.GOOD,
                        "Белок на сегодня набран — ${Ru.int(proteinAfter)} г",
                        "При дефиците калорий он сохраняет мышцы — уходит жир, а не они. И дольше держит сытость.",
                    ),
                )
            }

            val fiber = m[Nutrient.FIBER] ?: 0.0
            if (fiber >= 8) {
                yield(
                    Tip(
                        "fiber_rich", TipTone.GOOD,
                        "${Ru.int(fiber)} г клетчатки за раз",
                        "Это треть дневной нормы (от 25 г). Клетчатка дольше держит сытость и помогает кишечнику.",
                    ),
                )
            }
        }
        return rules.firstOrNull { it.id !in skip }
    }

    /**
     * Итог дня [day]. [nutrients] — состав за этот день, [weekly] — советы по питанию за неделю
     * (место [AdvicePlace.DIARY]); из них берём один, если день сам по себе не дал трёх шагов.
     * [isToday] — день ещё идёт, недобор калорий может быть просто несъеденным ужином.
     */
    fun dayReview(
        day: List<EatenFood>,
        plan: NutritionPlan,
        nutrients: NutrientReport?,
        weekly: List<Advice> = emptyList(),
        isToday: Boolean = false,
    ): DayReview? {
        if (day.isEmpty() || plan.targetKcal <= 0) return null
        val target = plan.targetKcal.toDouble()
        val kcal = day.sumOf { it.kcal }
        val protein = day.sumOf { it.protein }
        val ratio = kcal / target

        val (tone, headline, detail) = when {
            ratio > 1.1 -> Triple(
                TipTone.CAUTION,
                "Сверх нормы на ${Ru.int(kcal - target)} ккал",
                "Один день не страшен — важно среднее за неделю. Завтра без голодовки: просто вернитесь к норме.",
            )
            ratio > 1.0 -> Triple(
                TipTone.GOOD,
                "Чуть больше нормы: +${Ru.int(kcal - target)} ккал",
                "В пределах 10% — это по плану: точнее калории всё равно не посчитать.",
            )
            ratio >= 0.9 -> Triple(
                TipTone.GOOD,
                "В норме: ${Ru.int(kcal)} из ${Ru.int(target)} ккал",
                "Ровно по плану — из таких дней и складывается результат.",
            )
            ratio >= 0.75 -> Triple(
                TipTone.GOOD,
                "Чуть меньше нормы: ${Ru.int(kcal)} из ${Ru.int(target)} ккал",
                "Небольшой недобор не страшен, главное — чтобы хватило белка.",
            )
            isToday -> Triple(
                TipTone.IDEA,
                "Пока ${Ru.int(kcal)} из ${Ru.int(target)} ккал",
                "Если ужин ещё впереди — оставьте в нём место для белка и овощей. Если записано всё — это " +
                    "слишком мало: при большом дефиците уходят мышцы, а голод копится.",
            )
            else -> Triple(
                TipTone.IDEA,
                "Меньше нормы на ${Ru.int(target - kcal)} ккал",
                "Если записано всё — это слишком мало: при большом дефиците уходят мышцы, а голод копится " +
                    "к следующему дню.",
            )
        }

        val tips = mutableListOf<Tip>()
        if (plan.proteinG > 0 && protein < plan.proteinG * 0.8) {
            val gap = plan.proteinG - protein
            tips += Tip(
                "day_protein", TipTone.IDEA,
                "Белка ${Ru.int(protein)} из ${plan.proteinG} г",
                "Завтра начните с белкового завтрака: ${proteinIdeas(gap, null)}. Белок в каждом приёме — " +
                    "меньше голода к вечеру.",
            )
        }
        val sugar = nutrients?.line(Nutrient.SUGARS)
        val sugarLimit = Norms.freeSugarLimitG(plan.targetKcal)
        if (sugar != null && sugar.enoughData && sugar.value > sugarLimit * 1.3) {
            tips += Tip(
                "day_sugar", TipTone.CAUTION,
                "Сахара ${Ru.int(sugar.value)} г",
                "Сюда входят и сахара фруктов и молока, но если были сладкие напитки, сладости или выпечка — " +
                    "начните с них. Предел ВОЗ для добавленного сахара при вашей норме — ${Ru.int(sugarLimit)} г.",
            )
        }
        nutrients?.line(Nutrient.SODIUM)?.takeIf { it.status == NutrientStatus.OVER }?.let { na ->
            tips += Tip(
                "day_salt", TipTone.CAUTION,
                "Соли ≈${Ru.n1(Norms.saltG(na.value))} г при норме до ${Ru.int(Norms.SALT_LIMIT_G)} г",
                "Больше всего соли в колбасе, сыре, хлебе, соусах и готовой еде. Завтра — меньше их и без досаливания.",
            )
        }
        nutrients?.line(Nutrient.SAT_FAT)?.takeIf { it.status == NutrientStatus.OVER }?.let { sfa ->
            tips += Tip(
                "day_sat_fat", TipTone.CAUTION,
                "Насыщенных жиров ${Ru.int(sfa.value)} из ${Ru.int(sfa.norm.amount ?: 0.0)} г",
                "Их много в колбасе, жирном мясе, сливочном масле, сыре и выпечке. Замените часть на рыбу, " +
                    "курицу и растительное масло.",
            )
        }
        nutrients?.line(Nutrient.FIBER)
            ?.takeIf { it.enoughData && (it.status == NutrientStatus.LOW || it.status == NutrientStatus.CLOSE) }
            ?.let { fib ->
                tips += Tip(
                    "day_fiber", TipTone.IDEA,
                    "Клетчатки ${Ru.int(fib.value)} из ${Ru.int(fib.norm.amount ?: 25.0)} г",
                    "Добавьте овощи к обеду и ужину, на завтрак — овсянку или цельнозерновой хлеб, на перекус — " +
                        "ягоды или яблоко.",
                )
            }
        nutrients?.gaps
            ?.firstOrNull { it.nutrient != Nutrient.FIBER && (it.fraction ?: 1.0) < 0.5 && NutrientNorms.sourcesOf[it.nutrient] != null }
            ?.let { gap ->
                tips += Tip(
                    "day_gap_${gap.nutrient.key}", TipTone.IDEA,
                    "${gap.nutrient.title} — ${Ru.int((gap.fraction ?: 0.0) * 100)}% нормы",
                    "Где взять: ${NutrientNorms.sourcesOf.getValue(gap.nutrient)}.",
                )
            }
        weekly.firstOrNull { w -> !(w.id == "protein" && tips.any { it.id == "day_protein" }) }?.let { w ->
            tips += Tip(
                "week_${w.id}",
                if (w.priority == Priority.HIGH) TipTone.CAUTION else TipTone.IDEA,
                "За неделю: ${w.title.replaceFirstChar { it.lowercase() }}",
                w.text,
            )
        }
        if (tips.isEmpty() && plan.proteinG > 0 && protein >= plan.proteinG * 0.95) {
            tips += Tip(
                "day_protein_ok", TipTone.GOOD,
                "Белок в норме — ${Ru.int(protein)} г",
                "Мышцы сохраняются, а сытость держится дольше. Так и продолжайте.",
            )
        }
        return DayReview(tone, headline, detail, tips.take(3))
    }

    /**
     * Сахар похож на добавленный: клетчатки почти нет (у фруктов и ягод она есть) и мало белка
     * (у молока и йогуртов сахар свой, молочный). Сок по ВОЗ — тоже свободный сахар, и правило его ловит.
     */
    private fun looksLikeFreeSugar(food: EatenFood, sugar: Double): Boolean {
        val fiber = food.micros[Nutrient.FIBER] ?: 0.0
        val proteinShare = if (food.kcal > 0) food.protein * 4 / food.kcal else 0.0
        return fiber < sugar * 0.1 && proteinShare < 0.15
    }

    private class ProteinFood(val portion: (Int) -> String, val protein100: Double, val kcal100: Double, val min: Int, val max: Int)

    /** Продукты, где много белка на калорию; значения — средние по USDA и BLS. */
    private val proteinFoods = listOf(
        ProteinFood({ "$it г творога 5%" }, 17.0, 121.0, 100, 300),
        ProteinFood({ "$it г отварной куриной грудки" }, 30.0, 160.0, 100, 250),
        ProteinFood({ "$it г греческого йогурта" }, 10.0, 73.0, 150, 400),
    )

    /**
     * «150 г творога 5% (26 г белка, 180 ккал) или 100 г отварной куриной грудки (30 г, 160 ккал)» —
     * порции, которые закрывают [gap] (но не больше 40 г за раз). Если задан [kcalBudget], берём только
     * то, что в него помещается; null — если ничего не помещается.
     */
    internal fun proteinIdeas(gap: Double, kcalBudget: Double?): String? {
        val need = gap.coerceIn(15.0, 40.0)
        val options = proteinFoods.mapNotNull { f ->
            val grams = (ceil(need / f.protein100 * 100 / 50) * 50).toInt().coerceIn(f.min, f.max)
            val protein = f.protein100 * grams / 100
            val kcal = f.kcal100 * grams / 100
            if (kcalBudget != null && kcal > kcalBudget) null else Triple(f.portion(grams), protein, kcal)
        }.take(2)
        if (options.isEmpty()) return null
        return options.mapIndexed { i, (what, p, k) ->
            "$what (${Ru.int(p)} г${if (i == 0) " белка" else ""}, ${Ru.int(k)} ккал)"
        }.joinToString(" или ")
    }
}
