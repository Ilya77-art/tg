package app.porcia.domain.advice

import app.porcia.domain.Sex
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt

/** Откуда взята норма — показывается под советом, полный список — внизу экрана. */
enum class NormSource(val short: String, val full: String) {
    WHO_BMI("ВОЗ", "ВОЗ: классификация индекса массы тела у взрослых (доклад 894, 2000)"),
    WHO_WAIST("ВОЗ, 2008", "ВОЗ: окружность талии и отношение талии к бёдрам, консультация экспертов 2008"),
    NICE_WHTR("NICE, 2022", "NICE (Великобритания): отношение талии к росту ниже 0,5, руководство по ожирению, 2022"),
    NICE_WEIGHT("NICE", "NICE: снижать вес на 0,5–1 кг в неделю; польза для здоровья — уже от 5–10%"),
    ACE_FAT("ACE", "Американский совет по физическим упражнениям (ACE): категории процента жира"),
    WHO_ACTIVITY("ВОЗ, 2020", "ВОЗ: рекомендации по физической активности и сидячему образу жизни, 2020"),
    ACSM_WEIGHT("ACSM, 2009", "Американский колледж спортивной медицины (ACSM): активность при снижении и удержании веса, 2009"),
    STEPS("Lancet, 2022", "Paluch и др., Lancet Public Health, 2022: шаги в день и продолжительность жизни"),
    ISSN_PROTEIN("ISSN, 2017", "Международное общество спортивного питания (ISSN): позиция по белку, 2017"),
    EFSA("EFSA", "EFSA (Европейское агентство по безопасности пищевых продуктов): нормы жиров, углеводов, клетчатки и воды"),
    WHO_DIET("ВОЗ", "ВОЗ: здоровое питание — овощи и фрукты, соль, свободные сахара, жиры"),
    SLEEP("AASM, 2015", "Американская академия медицины сна и Общество исследований сна: сон взрослых, 2015"),
    SELF_MONITORING("Обзоры исследований", "Систематические обзоры: регулярные взвешивания и записи еды помогают снижать и удерживать вес"),
    ENERGY_BALANCE("Энергобаланс", "Расход = потребление − изменение запасов (≈7700 ккал на 1 кг); состав потерь — модель Форбса"),
}

/** Насколько показатель в норме. Цвет в интерфейсе всегда дублируется словом. */
enum class Level(val label: String) {
    GOOD("норма"),
    WATCH("внимание"),
    RISK("риск"),
    HIGH_RISK("высокий риск"),
}

/** Показатель и его оценка по норме. */
data class Indicator(
    val name: String,
    val value: String,
    val verdict: String,
    val level: Level,
    val norm: String,
    val source: NormSource,
)

/** Пороги международных норм. */
object Norms {
    /** ИМТ показывают с одним знаком; класс считаем по тому же числу, чтобы «25» не звалось нормой. */
    fun roundBmi(bmi: Double): Double = Math.round(bmi * 10) / 10.0

    /** Классы ИМТ ВОЗ. */
    fun bmiClass(raw: Double): Pair<String, Level> {
        val bmi = roundBmi(raw)
        return when {
            bmi < 16.0 -> "Выраженный дефицит массы" to Level.HIGH_RISK
            bmi < 18.5 -> "Недостаток веса" to Level.RISK
            bmi < 25.0 -> "Нормальный вес" to Level.GOOD
            bmi < 30.0 -> "Избыточный вес" to Level.WATCH
            bmi < 35.0 -> "Ожирение I степени" to Level.RISK
            bmi < 40.0 -> "Ожирение II степени" to Level.HIGH_RISK
            else -> "Ожирение III степени" to Level.HIGH_RISK
        }
    }

    /** Окружность талии, ВОЗ: повышенный и существенно повышенный риск. */
    fun waistLimits(sex: Sex): Pair<Double, Double> = if (sex == Sex.MALE) 94.0 to 102.0 else 80.0 to 88.0

    fun waistLevel(sex: Sex, waistCm: Double): Level {
        val (raised, high) = waistLimits(sex)
        return when {
            waistCm >= high -> Level.HIGH_RISK
            waistCm >= raised -> Level.RISK
            else -> Level.GOOD
        }
    }

    /** Отношение талии к росту, NICE: от 0,5 — повышенный риск, от 0,6 — высокий. */
    fun whtrLevel(ratio: Double): Level = when {
        ratio >= 0.6 -> Level.HIGH_RISK
        ratio >= 0.5 -> Level.RISK
        else -> Level.GOOD
    }

    /** Безопасный темп снижения — до 1% веса в неделю. */
    const val MAX_LOSS_SHARE_PER_WEEK = 0.01

    /** EFSA: жиры 20–35% калорий, углеводы 45–60%. */
    val FAT_SHARE = 20.0..35.0
    val CARB_SHARE = 45.0..60.0

    /** EFSA: адекватное потребление воды из всех источников, л; около 20% даёт еда. */
    fun totalWaterLiters(sex: Sex) = if (sex == Sex.MALE) 2.5 else 2.0
    fun drinksLiters(sex: Sex) = totalWaterLiters(sex) * 0.8
}

/** Числа в тексте советов: запятая, пробел между разрядами. */
internal object Ru {
    private val symbols = DecimalFormatSymbols(Locale.forLanguageTag("ru-RU")).apply {
        groupingSeparator = ' '
        decimalSeparator = ','
    }
    private val one = DecimalFormat("#,##0.#", symbols)
    private val two = DecimalFormat("0.00", symbols)
    private val int = DecimalFormat("#,##0", symbols)

    fun n1(v: Double): String = one.format(v)
    fun n2(v: Double): String = two.format(v)
    fun int(v: Number): String = int.format(v.toDouble().roundToInt())

    fun plural(n: Int, one: String, few: String, many: String): String {
        val m10 = n % 10
        val m100 = n % 100
        return when {
            m10 == 1 && m100 != 11 -> one
            m10 in 2..4 && m100 !in 12..14 -> few
            else -> many
        }
    }

    fun days(n: Int) = "$n ${plural(n, "день", "дня", "дней")}"
}
