package app.porcia.domain.advice

import app.porcia.domain.BodyFatCalculator
import app.porcia.domain.DatedValue
import app.porcia.domain.DayIntake
import app.porcia.domain.Forecast
import app.porcia.domain.GoalType
import app.porcia.domain.KCAL_PER_KG_FAT
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.domain.RealExpenditure
import app.porcia.domain.Sex
import app.porcia.domain.UserProfile
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Где совет уместен. Отдельной вкладки советов нет: каждый показывается там, где о нём думают, —
 * про тело и талию на «Теле», про темп и взвешивания на «Прогрессе», про питание за неделю — в итоге дня.
 */
enum class AdvicePlace { BODY, PROGRESS, DIARY }

/** Порядок важности: сначала то, что сильнее всего влияет на здоровье и результат. */
enum class Priority { HIGH, MEDIUM, LOW }

/** Куда отправить человека, чтобы выполнить совет. */
enum class AdviceAction(val label: String) {
    WEIGH("Взвеситься"),
    MEASURE("Сделать замер"),
    LOG_FOOD("Открыть дневник"),
    CALIBRATE("Уточнить норму"),
    PROFILE("Изменить цель"),
}

data class Advice(
    val id: String,
    val place: AdvicePlace,
    val priority: Priority,
    val title: String,
    val text: String,
    val source: NormSource,
    val action: AdviceAction? = null,
)

data class AdviceReport(
    val indicators: List<Indicator>,
    /** Только то, что относится к вашей ситуации сейчас; общих «полезно знать» здесь нет. */
    val advice: List<Advice>,
    /** Средние за последние 7 дней с записями — для подписи «по данным за …». */
    val week: WeekStats?,
) {
    fun at(place: AdvicePlace): List<Advice> = advice.filter { it.place == place }
}

/** Питание за последние 7 полных дней (сегодняшний не закончен). */
data class WeekStats(
    val loggedDays: Int,
    val availableDays: Int,
    val avgKcal: Double,
    val avgProtein: Double,
    val fatShare: Double,
    val carbShare: Double,
)

data class AdviceInput(
    val today: LocalDate,
    val profile: UserProfile,
    val plan: NutritionPlan,
    /** День, с которого человек пользуется приложением. */
    val startDate: LocalDate,
    val startWeightKg: Double,
    val weights: List<DatedValue>,
    val intake: List<DayIntake>,
    /** Последний замер талии. */
    val waist: DatedValue?,
    val lastMeasurement: LocalDate?,
    val expenditure: RealExpenditure?,
    val calibratedOn: LocalDate?,
)

/**
 * Советы по международным нормам (ВОЗ, EFSA, NICE, ISSN) — только когда к ним есть повод в ваших данных:
 * ИМТ и талия, темп по взвешиваниям, питание по дневнику за неделю, давно не было замеров.
 * Правила простые и проверяемые — каждое опирается на норму, указанную в [Advice.source].
 */
object Recommendations {

    fun build(input: AdviceInput): AdviceReport {
        val week = weekStats(input)
        val advice = buildList {
            addAll(health(input))
            addAll(pace(input, week))
            addAll(food(input, week))
            addAll(tracking(input))
        }.sortedBy { it.priority.ordinal }
        return AdviceReport(indicators(input), advice, week)
    }

    fun indicators(input: AdviceInput): List<Indicator> {
        val p = input.profile
        val list = mutableListOf<Indicator>()
        val (bmiTitle, bmiLevel) = Norms.bmiClass(p.bmi)
        val h2 = (p.heightCm / 100) * (p.heightCm / 100)
        list += Indicator(
            "Индекс массы тела", Ru.n1(Norms.roundBmi(p.bmi)), bmiTitle, bmiLevel,
            "18,5–24,9 · для вашего роста ${Ru.n1(18.5 * h2)}–${Ru.n1(24.9 * h2)} кг", NormSource.WHO_BMI,
        )
        input.waist?.let { w ->
            val (raised, high) = Norms.waistLimits(p.sex)
            val level = Norms.waistLevel(p.sex, w.value)
            list += Indicator(
                "Талия", "${Ru.n1(w.value)} см",
                when (level) {
                    Level.GOOD -> "В норме"
                    Level.RISK -> "Риск повышен"
                    else -> "Риск существенно повышен"
                },
                level, "меньше ${Ru.int(raised)} см; от ${Ru.int(high)} см — высокий риск", NormSource.WHO_WAIST,
            )
            val ratio = w.value / p.heightCm
            val whtr = Norms.whtrLevel(ratio)
            list += Indicator(
                "Талия к росту", Ru.n2(ratio),
                when (whtr) {
                    Level.GOOD -> "В норме"
                    Level.RISK -> "Риск повышен"
                    else -> "Высокий риск"
                },
                whtr, "меньше 0,5 · талия до ${Ru.int(p.heightCm / 2)} см", NormSource.NICE_WHTR,
            )
        }
        p.bodyFatPercent?.let { bf ->
            val c = BodyFatCalculator.category(p.sex, bf)
            val level = when (c.title) {
                "Минимальный" -> Level.WATCH
                "Повышенный" -> Level.RISK
                else -> Level.GOOD
            }
            list += Indicator("Процент жира", "${Ru.n1(bf)} %", c.title, level, "категория «${c.title}»: ${c.range}", NormSource.ACE_FAT)
        }
        return list
    }

    private fun weekStats(input: AdviceInput): WeekStats? {
        val from = maxOf(input.today.minusDays(7), input.startDate)
        val available = ChronoUnit.DAYS.between(from, input.today).toInt()
        if (available < 1) return null
        val days = input.intake.filter { it.kcal > 0 && !it.date.isBefore(from) && it.date.isBefore(input.today) }
        if (days.isEmpty()) return WeekStats(0, available, 0.0, 0.0, 0.0, 0.0)
        val kcal = days.sumOf { it.kcal }
        val share = { grams: Double, perGram: Int -> if (kcal > 0) grams * perGram / kcal * 100 else 0.0 }
        return WeekStats(
            loggedDays = days.size,
            availableDays = available,
            avgKcal = kcal / days.size,
            avgProtein = days.sumOf { it.protein } / days.size,
            fatShare = share(days.sumOf { it.fat }, 9),
            carbShare = share(days.sumOf { it.carbs }, 4),
        )
    }

    private fun health(input: AdviceInput): List<Advice> {
        val p = input.profile
        val out = mutableListOf<Advice>()
        val bmi = Norms.roundBmi(p.bmi)
        if (bmi >= 30) {
            val w5 = input.startWeightKg * 0.95
            val w10 = input.startWeightKg * 0.90
            out += Advice(
                "health_obesity", AdvicePlace.BODY, Priority.HIGH,
                "Первая цель — минус 5–10% веса",
                "ИМТ ${Ru.n1(bmi)} — ${Norms.bmiClass(bmi).first.lowercase()}. Уже −5% (до ${Ru.n1(w5)} кг) снижают давление, " +
                    "сахар крови и нагрузку на суставы, −10% (${Ru.n1(w10)} кг) — заметно сильнее. Двигайтесь к этому по 0,5–1 кг в неделю." +
                    if (input.plan.goal != GoalType.LOSE) " Сейчас в профиле цель не на снижение — поменяйте её." else "",
                NormSource.NICE_WEIGHT, if (input.plan.goal != GoalType.LOSE) AdviceAction.PROFILE else null,
            )
        }
        if (bmi >= 35 || (bmi >= 30 && p.age >= 65)) {
            out += Advice(
                "health_doctor", AdvicePlace.BODY, Priority.HIGH,
                "Покажитесь терапевту",
                "При ИМТ ${Ru.n1(bmi)}${if (p.age >= 65) " и в ${p.age} лет" else ""} стоит проверить давление, сахар и холестерин: " +
                    "от этого зависит, какие нагрузки безопасны и не нужна ли помощь врача в снижении веса.",
                NormSource.NICE_WEIGHT,
            )
        }
        if (bmi < 18.5) {
            out += Advice(
                "health_underweight", AdvicePlace.BODY, Priority.HIGH,
                "Вес ниже нормы — худеть не нужно",
                "ИМТ ${Ru.n1(bmi)} ниже границы ВОЗ 18,5. Держите питание не ниже расхода и добавьте силовые. " +
                    "Если вес уходит сам, без причины, — обратитесь к врачу.",
                NormSource.WHO_BMI, if (input.plan.goal == GoalType.LOSE) AdviceAction.PROFILE else null,
            )
        }
        input.waist?.let { w ->
            val level = Norms.waistLevel(p.sex, w.value)
            val (raised, high) = Norms.waistLimits(p.sex)
            if (level != Level.GOOD) {
                val goalWaist = minOf(raised - 0.5, p.heightCm / 2)
                out += Advice(
                    "health_waist", AdvicePlace.BODY, if (level == Level.HIGH_RISK) Priority.HIGH else Priority.MEDIUM,
                    "Талия ${Ru.n1(w.value)} см — уберите опасный жир",
                    "По ВОЗ при талии от ${Ru.int(raised)} см риск болезней сердца и диабета 2 типа повышен, от ${Ru.int(high)} см — " +
                        "существенно. Жир на животе (висцеральный) уходит одним из первых при умеренном дефиците и регулярной ходьбе. " +
                        "Ориентир — талия меньше ${Ru.int(goalWaist)} см.",
                    NormSource.WHO_WAIST,
                )
            }
        }
        return out
    }

    private fun pace(input: AdviceInput, week: WeekStats?): List<Advice> {
        val out = mutableListOf<Advice>()
        val p = input.profile
        val trend = Forecast.trend(input.weights, p.targetWeightKg, input.today) ?: return goalReached(input)
        val rate = trend.kgPerWeek
        val goal = input.plan.goal
        val span = input.weights.filter { ChronoUnit.DAYS.between(it.date, input.today) <= 28 }
            .let { w -> if (w.isEmpty()) 0 else ChronoUnit.DAYS.between(w.minOf { it.date }, w.maxOf { it.date }) }
        val maxLoss = p.weightKg * Norms.MAX_LOSS_SHARE_PER_WEEK
        when {
            goal == GoalType.LOSE && span >= 14 && -rate > maxLoss -> {
                val extra = ((-rate - maxLoss * 0.8) * KCAL_PER_KG_FAT / 7 / 10).roundToInt() * 10
                out += Advice(
                    "pace_fast", AdvicePlace.PROGRESS, Priority.HIGH,
                    "Слишком быстро: ${Ru.n1(-rate)} кг в неделю",
                    "Безопасно — до 1% веса в неделю (у вас до ${Ru.n1(maxLoss)} кг). Быстрее уходят мышцы и вода, а вес чаще " +
                        "возвращается. Добавьте около ${Ru.int(extra)} ккал в день — лучше белком и крупами.",
                    NormSource.NICE_WEIGHT, AdviceAction.LOG_FOOD,
                )
            }
            goal == GoalType.LOSE && span >= 14 && rate > 0.1 -> out += Advice(
                "pace_up", AdvicePlace.PROGRESS, Priority.HIGH,
                "Вес растёт: +${Ru.n1(rate)} кг в неделю",
                "Цель — снижение, а линия веса за 4 недели идёт вверх. Проверьте, всё ли записано: напитки, масло при готовке, " +
                    "перекусы. Держите норму ${Ru.int(input.plan.targetKcal)} ккал.",
                NormSource.SELF_MONITORING, AdviceAction.LOG_FOOD,
            )
            goal == GoalType.LOSE && span >= 21 && abs(rate) < 0.1 &&
                week != null && week.loggedDays >= 5 && week.avgKcal <= input.plan.targetKcal * 1.05 -> out += Advice(
                "pace_plateau", AdvicePlace.PROGRESS, Priority.MEDIUM,
                "Плато: вес стоит 3+ недели",
                "Вы едите в норме, а вес не меняется — значит, реальный расход ниже расчётного. Так бывает: расход падает вместе с весом. " +
                    "Уточните норму по своим данным или добавьте 2–3 тысячи шагов в день.",
                NormSource.ENERGY_BALANCE, AdviceAction.CALIBRATE,
            )
            goal == GoalType.LOSE && span >= 14 && -rate in 0.2..maxLoss -> out += Advice(
                "pace_good", AdvicePlace.PROGRESS, Priority.LOW,
                "Хороший темп: −${Ru.n1(-rate)} кг в неделю",
                "Это в безопасных пределах 0,5–1% веса в неделю. Так жир уходит, а мышцы остаются. Продолжайте в том же режиме.",
                NormSource.NICE_WEIGHT,
            )
        }
        input.expenditure?.let { e ->
            val off = abs(e.calibration - (input.profile.tdeeCalibration))
            if (off >= 0.05 && out.none { it.action == AdviceAction.CALIBRATE }) {
                out += Advice(
                    "calibrate", AdvicePlace.PROGRESS, Priority.MEDIUM,
                    "Ваш реальный расход — около ${Ru.int(e.kcal)} ккал",
                    "По записям за ${Ru.days(e.days)} и взвешиваниям расход отличается от формулы (${Ru.int(e.formulaKcal)} ккал). " +
                        "Уточните норму — прогноз и темп станут точнее.",
                    NormSource.ENERGY_BALANCE, AdviceAction.CALIBRATE,
                )
            }
        }
        return out + goalReached(input)
    }

    private fun goalReached(input: AdviceInput): List<Advice> {
        val p = input.profile
        if (input.plan.goal != GoalType.MAINTAIN || input.startWeightKg - p.targetWeightKg < 2) return emptyList()
        return listOf(
            Advice(
                "goal_reached", AdvicePlace.PROGRESS, Priority.MEDIUM,
                "Цель достигнута — теперь удержание",
                "Норма пересчитана на поддержание: ${Ru.int(input.plan.targetKcal)} ккал. Удерживать вес помогают ежедневные взвешивания " +
                    "и 200–300 минут активности в неделю. Если вес вырастет на 1–2 кг — вернитесь к небольшому дефициту.",
                NormSource.ACSM_WEIGHT,
            ),
        )
    }

    private fun food(input: AdviceInput, week: WeekStats?): List<Advice> {
        val out = mutableListOf<Advice>()
        val plan = input.plan
        val p = input.profile
        week ?: return out
        if (week.availableDays >= 2 && week.loggedDays < minOf(4, week.availableDays)) {
            out += Advice(
                "log_more", AdvicePlace.DIARY, if (week.loggedDays <= 1) Priority.HIGH else Priority.MEDIUM,
                "Записано ${week.loggedDays} из ${Ru.days(week.availableDays)}",
                "Без записей не видно, откуда лишние калории, и прогноз неточен. Записывайте сразу после еды — фото или штрихкод занимают " +
                    "несколько секунд. Люди, которые ведут дневник, худеют заметно успешнее.",
                NormSource.SELF_MONITORING, AdviceAction.LOG_FOOD,
            )
        }
        if (week.loggedDays < 3) return out

        val floor = NutritionCalculator.minimumKcal(p.sex)
        when {
            week.loggedDays >= 5 && week.avgKcal < floor -> out += Advice(
                "kcal_too_low", AdvicePlace.DIARY, Priority.HIGH,
                "Слишком мало: ${Ru.int(week.avgKcal)} ккал в день",
                "Это ниже безопасного минимума $floor ккал. Так уходят мышцы, падает расход и растёт риск срыва. " +
                    "Если записываете не всё — добавляйте перекусы и напитки; если всё — ешьте ближе к норме ${Ru.int(plan.targetKcal)} ккал.",
                NormSource.NICE_WEIGHT,
            )
            plan.goal == GoalType.LOSE && week.avgKcal > plan.targetKcal * 1.1 -> {
                // Если реальный расход известен — темп считаем по нему. Худеете в плане и так — значит,
                // ошибается формула, а не вы: тогда хватит совета уточнить норму.
                val tdee = input.expenditure?.kcal?.toDouble() ?: plan.tdee.toDouble()
                val pace = (tdee - week.avgKcal) * 7 / KCAL_PER_KG_FAT
                if (input.expenditure == null || pace < plan.actualPaceKgPerWeek * 0.8) out += Advice(
                    "kcal_over", AdvicePlace.DIARY, Priority.MEDIUM,
                    "В среднем +${Ru.int(week.avgKcal - plan.targetKcal)} ккал к норме",
                    "За неделю — ${Ru.int(week.avgKcal)} ккал в день при норме ${Ru.int(plan.targetKcal)}. " +
                        (if (pace > 0.05) "Темп будет около ${Ru.n1(pace)} кг в неделю вместо ${Ru.n1(plan.actualPaceKgPerWeek)}. " else "Вес при этом почти не снижается. ") +
                        "Проще всего убрать сладкие напитки, перекусы на ходу и лишнее масло.",
                    NormSource.ENERGY_BALANCE,
                )
            }
            plan.goal == GoalType.LOSE && week.loggedDays >= 5 && week.avgKcal < plan.targetKcal * 0.85 -> out += Advice(
                "kcal_under", AdvicePlace.DIARY, Priority.MEDIUM,
                "Едите заметно меньше нормы",
                "${Ru.int(week.avgKcal)} ккал в день при норме ${Ru.int(plan.targetKcal)} — норма уже с дефицитом. " +
                    "Больший дефицит ускоряет потерю мышц и чаще приводит к срывам.",
                NormSource.NICE_WEIGHT,
            )
        }

        if (week.avgProtein < plan.proteinG * 0.8) {
            out += Advice(
                "protein", AdvicePlace.DIARY, if (week.avgProtein < plan.proteinG * 0.6) Priority.HIGH else Priority.MEDIUM,
                "Белка ${Ru.int(week.avgProtein)} г из ${plan.proteinG} г",
                "Белок сохраняет мышцы при дефиците и дольше держит сытость. ISSN советует 1,4–2,0 г на кг веса, " +
                    "по 25–40 г за приём: творог, яйца, курица, рыба, бобовые, греческий йогурт.",
                NormSource.ISSN_PROTEIN,
            )
        }
        if (week.fatShare > Norms.FAT_SHARE.endInclusive) {
            out += Advice(
                "fat_high", AdvicePlace.DIARY, Priority.MEDIUM,
                "Жиров ${Ru.int(week.fatShare)}% калорий",
                "EFSA советует 20–35% калорий из жиров, ВОЗ — до 30%, насыщенных — до 10%. Меньше колбас, жирного мяса, выпечки " +
                    "и масла; больше рыбы, орехов (горсть) и растительного масла в меру.",
                NormSource.EFSA,
            )
        } else if (week.fatShare in 1.0..Norms.FAT_SHARE.start) {
            out += Advice(
                "fat_low", AdvicePlace.DIARY, Priority.LOW,
                "Жиров мало: ${Ru.int(week.fatShare)}% калорий",
                "Меньше 20% — хуже усваиваются витамины A, D, E, K и страдает гормональный фон. Добавьте рыбу, орехи, растительное масло.",
                NormSource.EFSA,
            )
        }
        if (week.carbShare > Norms.CARB_SHARE.endInclusive) {
            out += Advice(
                "carbs_high", AdvicePlace.DIARY, Priority.LOW,
                "Углеводов ${Ru.int(week.carbShare)}% калорий",
                "Норма EFSA — 45–60%. Замените часть сладкого и белого хлеба на крупы, овощи и бобовые: они сытнее при тех же калориях.",
                NormSource.EFSA,
            )
        }
        return out
    }

    private fun tracking(input: AdviceInput): List<Advice> {
        val out = mutableListOf<Advice>()
        val lastWeight = input.weights.maxOfOrNull { it.date }
        val sinceWeight = lastWeight?.let { ChronoUnit.DAYS.between(it, input.today).toInt() }
        when {
            sinceWeight == null || sinceWeight > 7 -> out += Advice(
                "weigh_now", AdvicePlace.PROGRESS, Priority.HIGH,
                if (sinceWeight == null) "Взвесьтесь" else "Последнее взвешивание — ${Ru.days(sinceWeight)} назад",
                "Без свежего веса норма и прогноз устаревают. Утром натощак, после туалета, в одной и той же одежде.",
                NormSource.SELF_MONITORING, AdviceAction.WEIGH,
            )
            input.weights.count { ChronoUnit.DAYS.between(it.date, input.today) < 14 } < 4 -> out += Advice(
                "weigh_more", AdvicePlace.PROGRESS, Priority.LOW,
                "Взвешивайтесь чаще",
                "Вес колеблется на 0,5–1,5 кг из-за воды. При ежедневных взвешиваниях среднее за неделю показывает настоящий темп, " +
                    "а прогноз становится точнее.",
                NormSource.SELF_MONITORING, AdviceAction.WEIGH,
            )
        }
        val sinceMeasure = input.lastMeasurement?.let { ChronoUnit.DAYS.between(it, input.today).toInt() }
        when {
            input.waist == null -> out += Advice(
                "measure_waist", AdvicePlace.BODY, Priority.MEDIUM,
                "Измерьте талию",
                "Талия показывает опасный жир на животе лучше, чем вес и ИМТ. Сантиметр — на уровне пупка, на спокойном выдохе. " +
                    "Или сделайте замер по фото на вкладке «Тело».",
                NormSource.WHO_WAIST, AdviceAction.MEASURE,
            )
            sinceMeasure != null && sinceMeasure > 21 -> out += Advice(
                "measure_again", AdvicePlace.BODY, Priority.LOW,
                "Обновите замеры: прошло ${Ru.days(sinceMeasure)}",
                "Талия и процент жира меняются медленнее веса — их видно раз в 2–4 недели. Замеряйте в одно время суток.",
                NormSource.SELF_MONITORING, AdviceAction.MEASURE,
            )
        }
        return out
    }

}
