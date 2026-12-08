package app.porcia.domain

/**
 * Челленджи на 7–14 дней: одна понятная привычка, прогресс считается сам по записям дневника.
 * Цели — из рекомендаций ВОЗ и EFSA: 400 г овощей и фруктов в день, 25 г клетчатки, свободные сахара
 * (соки, газировка, сладкий чай) — не больше 10 % калорий, белок — по личной норме.
 */
enum class ChallengeKind(
    val title: String,
    /** Что сделать за день — одной строкой. */
    val rule: String,
    /** Зачем — коротко, с источником. */
    val why: String,
    val days: Int,
) {
    PROTEIN(
        "Белок каждый день",
        "Белка не меньше нормы",
        "Белок сохраняет мышцы при похудении и дольше держит сытость.",
        7,
    ),
    VEGGIES(
        "400 г овощей и фруктов",
        "Овощей, фруктов и ягод — от 400 г за день",
        "Минимум ВОЗ: клетчатка, калий, витамины — и меньше калорий на тарелке.",
        14,
    ),
    NO_SWEET_DRINKS(
        "Без сладких напитков",
        "Ни соков, ни газировки, ни сладкого чая и кофе",
        "Сладкие напитки — главный источник лишнего сахара: калории есть, сытости нет (ВОЗ).",
        14,
    ),
    FIBER(
        "25 г клетчатки",
        "Клетчатки — от 25 г за день",
        "Норма EFSA: овощи, бобовые, цельные крупы и ягоды. Считаем по продуктам, где клетчатка известна.",
        7,
    ),
    ON_TARGET(
        "Калории в норме",
        "Съесть от 90 до 105 % своей нормы калорий",
        "Ровный дефицит без срывов и голодных дней — так вес уходит стабильнее.",
        7,
    ),
}

/** Начатый челлендж: с какого дня ([startDay] — дни от 1970-01-01) и на сколько дней. */
data class Challenge(val kind: ChallengeKind, val startDay: Long, val days: Int = kind.days) {
    val lastDay: Long get() = startDay + days - 1

    companion object {
        /** «PROTEIN:20000:7;VEGGIES:20001:14» — так челленджи хранятся в настройках. */
        fun encode(list: List<Challenge>): String = list.joinToString(";") { "${it.kind.name}:${it.startDay}:${it.days}" }

        fun decode(s: String?): List<Challenge> = s.orEmpty().split(';').mapNotNull { part ->
            val f = part.split(':')
            if (f.size != 3) return@mapNotNull null
            val kind = ChallengeKind.entries.firstOrNull { it.name == f[0] } ?: return@mapNotNull null
            val start = f[1].toLongOrNull() ?: return@mapNotNull null
            val days = f[2].toIntOrNull()?.takeIf { it in 1..60 } ?: return@mapNotNull null
            Challenge(kind, start, days)
        }
    }
}

/** Запись дневника — то, что нужно челленджам. Клетчатка и сахара на всю запись, null — неизвестно. */
data class Eaten(
    val name: String,
    val grams: Double,
    val kcal: Double,
    val protein: Double,
    val fiber: Double? = null,
    val sugars: Double? = null,
)

enum class DayMark {
    /** Цель дня выполнена. */
    DONE,

    /** Не выполнена (или выпит сладкий напиток). */
    MISSED,

    /** День не записан — проверить нечем. */
    EMPTY,

    /** Сегодня, ещё не выполнено. */
    TODAY,

    /** Ещё впереди. */
    AHEAD,
}

data class ChallengeDay(val epochDay: Long, val mark: DayMark, val value: Double?)

data class ChallengeProgress(
    val challenge: Challenge,
    val days: List<ChallengeDay>,
    /** Цель на день (г или ккал); у «без сладких напитков» — null. */
    val goal: Double?,
    /** Сколько уже сегодня (для подписи «62 из 110 г»), null — нечего показать. */
    val today: Double?,
    /** Нарушение сегодня: что именно выпили (для «без сладких напитков»). */
    val slip: String?,
) {
    val done: Int get() = days.count { it.mark == DayMark.DONE }
    val finished: Boolean get() = days.none { it.mark == DayMark.TODAY || it.mark == DayMark.AHEAD }
    val perfect: Boolean get() = done == days.size

    /** Засчитан: выполнено не меньше 80 % дней — один пропуск за неделю не обнуляет привычку. */
    val passed: Boolean get() = done * 5 >= days.size * 4
    val fraction: Float get() = done.toFloat() / days.size.coerceAtLeast(1)

    /** Номер текущего дня челленджа (1…days), после конца — days. */
    val dayNumber: Int get() = days.indexOfFirst { it.mark == DayMark.TODAY || it.mark == DayMark.AHEAD }.let { if (it < 0) days.size else it + 1 }
}

object Challenges {
    const val FIBER_GOAL = 25.0
    const val VEGGIES_GOAL = 400.0
    private const val KCAL_LOW = 0.9
    private const val KCAL_HIGH = 1.05

    fun progress(c: Challenge, byDay: Map<Long, List<Eaten>>, today: Long, kcalTarget: Int?, proteinTarget: Int?): ChallengeProgress {
        val goal = when (c.kind) {
            ChallengeKind.PROTEIN -> proteinTarget?.toDouble() ?: 90.0
            ChallengeKind.VEGGIES -> VEGGIES_GOAL
            ChallengeKind.FIBER -> FIBER_GOAL
            ChallengeKind.ON_TARGET -> kcalTarget?.toDouble() ?: 2000.0
            ChallengeKind.NO_SWEET_DRINKS -> null
        }
        val days = (c.startDay..c.lastDay).map { day ->
            val eaten = byDay[day].orEmpty()
            val value = value(c.kind, eaten)
            val met = met(c.kind, eaten, value, goal)
            val mark = when {
                day > today -> DayMark.AHEAD
                day == today -> when {
                    c.kind == ChallengeKind.NO_SWEET_DRINKS && met == false -> DayMark.MISSED
                    // Калории в норме видно только к концу дня, напитки — тоже: сегодня ещё в процессе.
                    met == true && c.kind != ChallengeKind.ON_TARGET && c.kind != ChallengeKind.NO_SWEET_DRINKS -> DayMark.DONE
                    else -> DayMark.TODAY
                }
                eaten.isEmpty() -> DayMark.EMPTY
                met == true -> DayMark.DONE
                else -> DayMark.MISSED
            }
            ChallengeDay(day, mark, value)
        }
        val todayEaten = byDay[today].orEmpty()
        return ChallengeProgress(
            challenge = c,
            days = days,
            goal = goal,
            today = if (today in c.startDay..c.lastDay) value(c.kind, todayEaten) else null,
            slip = if (c.kind == ChallengeKind.NO_SWEET_DRINKS) todayEaten.firstOrNull { FoodKinds.sweetDrink(it) }?.name else null,
        )
    }

    private fun value(kind: ChallengeKind, eaten: List<Eaten>): Double? = when (kind) {
        ChallengeKind.PROTEIN -> eaten.sumOf { it.protein }
        ChallengeKind.VEGGIES -> eaten.sumOf { FoodKinds.produceGrams(it.name, it.grams) }
        ChallengeKind.FIBER -> eaten.sumOf { it.fiber ?: 0.0 }
        ChallengeKind.ON_TARGET -> eaten.sumOf { it.kcal }
        ChallengeKind.NO_SWEET_DRINKS -> eaten.count { FoodKinds.sweetDrink(it) }.toDouble()
    }

    /** Выполнено ли за день; null — судить не по чему (ничего не записано). */
    private fun met(kind: ChallengeKind, eaten: List<Eaten>, value: Double?, goal: Double?): Boolean? {
        if (eaten.isEmpty()) return null
        val v = value ?: return null
        return when (kind) {
            ChallengeKind.NO_SWEET_DRINKS -> v == 0.0
            ChallengeKind.ON_TARGET -> goal != null && v >= goal * KCAL_LOW && v <= goal * KCAL_HIGH
            else -> goal != null && v >= goal
        }
    }
}

/**
 * Что за еда по названию записи: овощи и фрукты (для 400 г) и сладкие напитки. Картофель, соки,
 * варенье и выпечка с ягодами к овощам и фруктам не относятся (так считает ВОЗ); в салатах и супах
 * засчитываем только долю овощей.
 */
object FoodKinds {
    private fun roots(vararg r: String) = Regex("(?<!\\p{L})(${r.joinToString("|")})", RegexOption.IGNORE_CASE)

    private val PRODUCE = roots(
        "огур", "помидор", "томат(?!н)", "черри", "капуст", "морков", "свекл", "свёкл", "кабач", "цукини", "баклажан",
        "перец\\s+(сладк|болгарск)", "перц", "брокколи", "шпинат", "салат(?!ь)", "руккол", "айсберг", "редис", "редьк",
        "лук(?!ум)", "чеснок", "тыкв", "сельдере", "спарж", "стручков", "горош(ек|ка)", "кукуруз", "зелень", "укроп",
        "петрушк", "авокадо", "гриб", "шампиньон", "вешенк", "фасол", "чечевиц", "нут(?!\\p{L})", "овощ",
        "яблок", "яблоч", "груш", "банан", "апельсин", "мандарин", "грейпфрут", "лимон(?!ад)", "киви", "ананас", "манго",
        "персик", "абрикос", "слив(а|ы|у|ой|е|ами)?(?!\\p{L})", "виноград", "вишн", "черешн", "клубник", "земляник",
        "малин", "черник", "голубик", "смородин", "крыжовн", "арбуз", "дын", "хурм", "гранат", "инжир", "ягод",
        "фрукт", "нектарин", "помело", "фейхоа", "облепих", "брусник", "клюкв", "ежевик", "мушмул", "айва", "папай",
    )

    /** Не овощи и фрукты, даже если в названии есть «яблоко» или «клубника». */
    private val NOT_PRODUCE = roots(
        "картоф", "картош", "фри", "чипс", "сок", "нектар", "морс", "компот", "варень", "джем", "повидл", "конфитюр",
        "пирог", "пирож", "торт", "мороже", "йогурт", "сырок", "вафл", "печень", "конфет", "батончик", "мармелад",
        "пастил", "зефир", "сухофрукт", "кураг", "изюм", "чернослив", "напит", "лимонад", "газиров", "кетчуп", "соус",
        "паст[аы]", "чай", "мюсли", "каш", "хлоп", "шоколад", "сироп", "крем", "десерт", "чизкейк", "штрудел", "шарлотк",
        "кекс", "маффин", "блин", "оладь", "вареник", "смузи", "коктейл", "масло", "уксус", "специ", "приправ", "мук", "хлеб",
        "крахмал", "пюре\\s+картоф",
    )
    private val LEAVES = roots("салат\\s+(листов|айсберг|ромэн|романо|латук|корн|фриз|рукол)", "листья\\s+салат", "микс\\s+салат")
    private val SALAD = roots("салат", "винегрет", "лечо", "рагу", "овощи\\s+(туш|гриль|запеч)", "соте")
    private val FILLING = roots(
        "кур", "мяс", "говя", "свин", "ветчин", "колбас", "сыр", "брынз", "фет", "моцарел", "яйц", "тун[еца]",
        "лосос", "сёмг", "семг", "кревет", "краб", "кальмар", "майонез", "сухарик", "крутон", "паст[аы]", "рис", "булгур", "киноа",
    )
    private val SOUP = roots("суп", "борщ", "щи", "окрошк", "свекольник", "рассольник", "солянк", "гаспачо")
    private val DISH = roots("пицц", "бургер", "шаурм", "шаверм", "ролл", "омлет", "запеканк", "голубц", "плов", "сэндвич", "бутерброд", "лаваш")
    private val HEAVY_SALAD = roots("оливье", "цезар", "мимоз", "крабов", "сельдь\\s+под", "шуб")

    /** Сколько граммов записи — овощи, фрукты, ягоды и бобовые. */
    fun produceGrams(name: String, grams: Double): Double {
        val n = name.lowercase()
        val factor = when {
            HEAVY_SALAD.containsMatchIn(n) -> 0.25
            LEAVES.containsMatchIn(n) -> 1.0
            SALAD.containsMatchIn(n) -> if (FILLING.containsMatchIn(n)) 0.5 else 0.8
            SOUP.containsMatchIn(n) -> 0.3
            DISH.containsMatchIn(n) -> if (PRODUCE.containsMatchIn(n)) 0.2 else 0.0
            NOT_PRODUCE.containsMatchIn(n) -> 0.0
            PRODUCE.containsMatchIn(n) -> 1.0
            else -> 0.0
        }
        return grams * factor
    }

    private val DRINK = roots(
        "сок", "нектар", "морс", "лимонад", "газиров", "кола", "cola", "coca", "пепси", "pepsi", "фанта", "fanta", "спрайт",
        "sprite", "энергетик", "энергетич", "red\\s*bull", "адреналин", "burn", "холодный\\s+чай", "ice\\s*tea", "айс\\s*ти",
        "компот", "квас", "милкшейк", "молочный\\s+коктейл", "сладк(ий|ая|ое)\\s+(чай|кофе|напит)", "чай\\s+с\\s+сахар",
        "кофе\\s+с\\s+сахар", "раф(?!\\p{L})", "фраппучино", "какао", "горяч(ий|ая)\\s+шоколад", "смузи", "тоник", "швепс", "schweppes",
    )
    private val NOT_SWEET = roots("без\\s+сахар", "zero", "зеро", "лайт", "light", "диет", "томат", "овощн(ой|ая)\\s+сок")

    /** Сладкий напиток: соки, газировка, морсы, компоты, сладкий чай и кофе. «Без сахара» и томатный сок — нет. */
    fun sweetDrink(e: Eaten): Boolean {
        val n = e.name.lowercase()
        if (!DRINK.containsMatchIn(n) || NOT_SWEET.containsMatchIn(n)) return false
        // Лимонный сок ложкой в салат — не напиток.
        if (n.contains("лимонн") && e.grams < 50) return false
        // Если сахара известны и их почти нет — это не сладкий напиток.
        val sugars = e.sugars
        if (sugars != null && e.grams > 0 && sugars / e.grams * 100 < 2.5) return false
        return true
    }
}
