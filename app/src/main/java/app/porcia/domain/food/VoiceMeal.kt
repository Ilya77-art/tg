package app.porcia.domain.food

import kotlin.math.roundToInt

/**
 * Голосовой ввод: из сказанного вынимаются только нужные слова — блюда и сколько их, — а «я съел»,
 * «сегодня», «вкусный» отбрасываются. «На завтрак два яйца и кофе с молоком» → завтрак: яйцо × 2,
 * кофе с молоком. Части фразы делятся по «и», «ещё», «плюс», запятым и по второму количеству подряд
 * («гречка 200 грамм котлета 100 грамм» — два блюда, хотя запятых распознавание не ставит).
 */
object VoiceMeal {

    /** Названный приём пищи. */
    enum class MealWord { BREAKFAST, LUNCH, DINNER, SNACK }

    /** Роль слова в сказанном — для подсветки: что взяли в поиск, что поняли как количество. */
    enum class Role { FOOD, AMOUNT, MEAL }

    /** Слово сказанного и его роль: символы [start, end) исходной строки. */
    data class Mark(val start: Int, val end: Int, val role: Role)

    enum class Unit(val grams: Double?) {
        GRAM(1.0), KG(1000.0), ML(1.0), LITER(1000.0),
        TEASPOON(5.0), SPOON(15.0), GLASS(250.0), CUP(200.0), MUG(300.0), PLATE(300.0), BOTTLE(500.0), HANDFUL(30.0),

        /** Ломтик, кусок: у хлеба и сыра порция и есть ломтик, у остального — 30 г. */
        SLICE(null),

        /** Штуки и порции — по типичной порции блюда. */
        PIECE(null), PORTION(null),

        /** Просто число: «две котлеты» — штуки, «гречка 200» — граммы. */
        COUNT(null),
    }

    data class Amount(val value: Double, val unit: Unit)

    /** Слово блюда: нормализованное и где оно в строке. */
    data class Word(val norm: String, val start: Int, val end: Int)

    /** Одно блюдо из фразы: слова для поиска и количество. */
    data class Item(val words: List<Word>, val amount: Amount?)

    data class Parsed(val meal: MealWord?, val items: List<Item>, val marks: List<Mark>)

    /** Что искать в справочнике и своих продуктах. */
    data class Food(
        val name: String,
        val kcal100: Double,
        val protein100: Double,
        val fat100: Double,
        val carbs100: Double,
        val portionGrams: Double,
        /** Нутриенты на 100 г ([Nutrients.encode]); пусто — нет данных. */
        val micros100: String = "",
        val barcode: String? = null,
        val catalogId: String? = null,
        /** Насколько примерны цифры ([Spread]). */
        val spread: Double = 0.0,
    )

    /** Строка результата: что сказали, что нашли и сколько граммов. [food] null — не нашли. */
    data class Line(val phrase: String, val query: String, val food: Food?, val grams: Double)

    data class Result(val said: String, val meal: MealWord?, val lines: List<Line>, val marks: List<Mark>)

    /** Разобрать сказанное и найти блюда: сначала среди своих ([mine], чаще записанные — раньше), потом в справочнике. */
    fun understand(said: String, catalog: FoodCatalog, mine: List<Food> = emptyList()): Result {
        val parsed = parse(said)
        val marks = parsed.marks.toMutableList()
        val lines = ArrayList<Line>()
        for (item in parsed.items) {
            val found = match(item.words, catalog, mine)
            if (found.isEmpty()) {
                val phrase = said.substring(item.words.first().start, item.words.last().end)
                lines += Line(phrase, item.words.joinToString(" ") { it.norm }, null, item.amount?.let { gramsOf(it, null) } ?: 0.0)
                continue
            }
            for ((food, used) in found) {
                used.forEach { marks += Mark(it.start, it.end, Role.FOOD) }
                // Количество — к первому блюду («200 г кофе с сахаром»: 200 г — кофе, сахар — порцией).
                val amount = if (food === found.first().first) item.amount else null
                val phrase = said.substring(used.first().start, used.last().end)
                lines += Line(phrase, used.joinToString(" ") { it.norm }, food, amount?.let { gramsOf(it, food) } ?: food.portionGrams)
            }
        }
        return Result(said, parsed.meal, lines, marks.sortedBy { it.start })
    }

    /** Граммы для количества: штуки и порции — по порции блюда, единицы — по своей массе. */
    fun gramsOf(amount: Amount, food: Food?): Double {
        val portion = food?.portionGrams ?: 100.0
        val v = amount.value
        val g = when (amount.unit) {
            Unit.COUNT -> if (v >= 20) v else v * portion
            Unit.PIECE, Unit.PORTION -> v * portion
            Unit.SLICE -> v * (if (portion <= 60) portion else 30.0)
            else -> v * amount.unit.grams!!
        }
        return if (amount.unit == Unit.GRAM || amount.unit == Unit.ML || (amount.unit == Unit.COUNT && v >= 20)) g else roundTo5(g)
    }

    private fun roundTo5(g: Double) = ((g / 5).roundToInt() * 5.0).coerceAtLeast(5.0)

    // ---------------------------------------------------------------- разбор фразы

    private class Tok(val norm: String, val start: Int, val end: Int)

    private val TOKEN = Regex("\\d+(?:[.,]\\d+)?|\\p{L}+|[,;]")

    fun parse(said: String): Parsed {
        val toks = TOKEN.findAll(said).map { Tok(it.value.lowercase().replace('ё', 'е'), it.range.first, it.range.last + 1) }.toList()
        val marks = ArrayList<Mark>()
        var meal: MealWord? = null
        val items = ArrayList<Item>()

        var pre = ArrayList<Word>()
        var post = ArrayList<Word>()
        var amount: Amount? = null
        fun close() {
            val words = pre + post
            if (words.isNotEmpty()) items += Item(words, amount)
            pre = ArrayList()
            post = ArrayList()
            amount = null
        }

        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            // Приём пищи: «на завтрак», «в обед», «за ужином» или просто «ужин».
            val m = mealOf(t.norm)
            if (m != null) {
                meal = meal ?: m
                val prep = i > 0 && toks[i - 1].norm in MEAL_PREPOSITIONS
                marks += Mark(if (prep) toks[i - 1].start else t.start, t.end, Role.MEAL)
                // Предлог перед приёмом уже мог уйти в слова блюда — убираем.
                if (prep) {
                    val s0 = toks[i - 1].start
                    if (post.lastOrNull()?.start == s0) post.removeAt(post.lastIndex)
                    else if (pre.lastOrNull()?.start == s0) pre.removeAt(pre.lastIndex)
                }
                i++
                continue
            }
            if (t.norm in SEPARATORS) {
                close()
                i++
                continue
            }
            // «Без сахара» — сахар не еда этой строки.
            if (t.norm == "без") {
                i += 2
                continue
            }
            val a = amountAt(toks, i)
            if (a != null) {
                val (value, used) = a
                if (amount != null) close()
                amount = value
                marks += Mark(toks[i].start, toks[i + used - 1].end, Role.AMOUNT)
                i += used
                continue
            }
            if (t.norm in FILLERS || t.norm.length == 1 && t.norm != "с" || t.norm.any { it.isDigit() }) {
                i++
                continue
            }
            val w = Word(if (t.norm == "со") "с" else t.norm, t.start, t.end)
            if (amount != null && pre.isNotEmpty()) close()
            if (amount != null) post += w else pre += w
            i++
        }
        close()
        // «С» в начале или в конце части — не связка, а обломок фразы.
        val clean = items.mapNotNull { item ->
            val w = item.words.dropWhile { it.norm == "с" }.dropLastWhile { it.norm == "с" }
            if (w.isEmpty()) null else item.copy(words = w)
        }
        return Parsed(meal, clean, marks)
    }

    /** Количество, начинающееся с токена [i]: значение и сколько токенов оно заняло. */
    private fun amountAt(toks: List<Tok>, i: Int): Pair<Amount, Int>? {
        var j = i
        var value: Double? = null
        // Число: цифрами или словами, словами — суммой («сто пятьдесят»), «два с половиной».
        val first = toks[j].norm
        if (first[0].isDigit()) {
            value = first.replace(',', '.').toDoubleOrNull()
            j++
        } else {
            var sum = 0.0
            var any = false
            while (j < toks.size) {
                val n = NUMBERS[toks[j].norm] ?: break
                sum += n
                any = true
                j++
            }
            if (any) {
                if (j + 1 < toks.size && toks[j].norm in setOf("с", "со") && toks[j + 1].norm.startsWith("половин")) {
                    sum += 0.5
                    j += 2
                }
                value = sum
            }
        }
        // «Полстакана», «полкило», «полтарелки».
        if (value == null && first.length > 4 && first.startsWith("пол")) {
            unitOf(first.substring(3))?.let { return Amount(0.5, it) to 1 }
        }
        // Уточнение ложки: «чайную ложку», «столовые ложки».
        var teaspoon = false
        if (j < toks.size && (toks[j].norm.startsWith("чайн") || toks[j].norm.startsWith("столов")) &&
            j + 1 < toks.size && unitOf(toks[j + 1].norm) == Unit.SPOON
        ) {
            teaspoon = toks[j].norm.startsWith("чайн")
            j++
        }
        val unit = if (j < toks.size) unitOf(toks[j].norm) else null
        // Без числа единица — сама количество («стакан молока»), но не «грамм» и не «г».
        if (unit != null && (value != null || unit !in BARE_NOT_AMOUNT && toks[j].norm.length > 1)) {
            j++
            val u = if (teaspoon || unit == Unit.SPOON && toks[j - 1].norm.startsWith("ложечк")) Unit.TEASPOON else unit
            return Amount(value ?: 1.0, u) to (j - i)
        }
        if (value != null) return Amount(value, Unit.COUNT) to (j - i)
        return null
    }

    private val BARE_NOT_AMOUNT = setOf(Unit.GRAM, Unit.ML)

    private fun unitOf(w: String): Unit? = UNITS.firstOrNull { (re, _) -> re.matches(w) }?.second

    private fun mealOf(w: String): MealWord? = MEALS.firstOrNull { (re, _) -> re.matches(w) }?.second

    private val MEALS = listOf(
        Regex("завтрак(а|ом|е|у)?") to MealWord.BREAKFAST,
        Regex("обед(а|ом|е|у)?") to MealWord.LUNCH,
        Regex("ужин(а|ом|е|у)?") to MealWord.DINNER,
        Regex("(перекус|полдник)(а|ом|е|у)?") to MealWord.SNACK,
    )
    private val MEAL_PREPOSITIONS = setOf("на", "в", "во", "за", "к")

    private val UNITS = listOf(
        Regex("г|гр|грамм(а|ов|ы)?") to Unit.GRAM,
        Regex("кг|кило|килограмм(а|ов)?") to Unit.KG,
        Regex("мл|миллилитр(а|ов)?") to Unit.ML,
        Regex("л|литр(а|ов)?") to Unit.LITER,
        Regex("шт|штук(а|и|у)?|штучк(а|и|у)") to Unit.PIECE,
        Regex("ложк(а|и|у|ой)?|ложек|ложечк(а|и|у)|ложечек") to Unit.SPOON,
        Regex("стакан(а|ов|чик|чика)?") to Unit.GLASS,
        Regex("чашк(а|и|у)|чашек|чашечк(а|и|у)") to Unit.CUP,
        Regex("кружк(а|и|у)|кружек") to Unit.MUG,
        Regex("тарел(ка|ки|ку|ок)|тарелочк(а|и|у)|миск(а|и|у)|мисок|мисочк(а|и|у)") to Unit.PLATE,
        Regex("кус(ок|ка|ков|ки|очек|очка|очков|очки)|ломтик(а|ов|и)?|ломоть|ломтя|дольк(а|и|у)|долек") to Unit.SLICE,
        Regex("порци(я|и|ю|й)") to Unit.PORTION,
        Regex("бутылк(а|и|у)|бутылок") to Unit.BOTTLE,
        Regex("горст(ь|и|очку|очка|очки)") to Unit.HANDFUL,
    )

    private val NUMBERS: Map<String, Double> = buildMap {
        listOf("один", "одна", "одно", "одну", "одного", "одной").forEach { put(it, 1.0) }
        listOf("два", "две", "двух", "пару", "пара", "парочку").forEach { put(it, 2.0) }
        listOf("три", "трех").forEach { put(it, 3.0) }
        listOf("четыре", "четырех").forEach { put(it, 4.0) }
        val rest = listOf(
            "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10,
            "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13, "четырнадцать" to 14, "пятнадцать" to 15,
            "шестнадцать" to 16, "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19,
            "двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50, "шестьдесят" to 60,
            "семьдесят" to 70, "восемьдесят" to 80, "девяносто" to 90,
            "сто" to 100, "двести" to 200, "триста" to 300, "четыреста" to 400, "пятьсот" to 500,
            "шестьсот" to 600, "семьсот" to 700, "восемьсот" to 800, "девятьсот" to 900, "тысяча" to 1000, "тысячу" to 1000,
        )
        rest.forEach { (w, n) -> put(w, n.toDouble()) }
        listOf("полтора", "полторы").forEach { put(it, 1.5) }
        listOf("пол", "половина", "половину", "половинку", "половинка").forEach { put(it, 0.5) }
    }

    private val SEPARATORS = setOf(",", ";", "и", "плюс", "еще", "потом", "затем", "также", "а", "да", "ну", "после")

    private val FILLERS = setOf(
        "я", "мы", "сегодня", "вчера", "только", "что", "сейчас", "добавь", "добавьте", "добавить", "запиши", "запишите", "записать",
        "съел", "съела", "съели", "съесть", "съем", "поел", "поела", "поели", "выпил", "выпила", "выпили", "выпить", "выпью",
        "скушал", "скушала", "скушали", "ел", "ела", "ели", "пил", "пила", "пили", "было", "был", "была", "были",
        "у", "меня", "мне", "на", "в", "во", "за", "к", "из", "для", "вот", "это", "этот", "эту", "так", "примерно", "около", "где", "то", "немного", "немножко",
        "чуть", "чуть-чуть", "большую", "большой", "большая", "маленькую", "маленький", "маленькая", "целую", "целый",
        "утром", "днем", "вечером", "ночью", "буду", "будет", "грамм", "хочу", "очень", "вкусный", "вкусную",
        "вкусная", "вкусное", "вкусные", "свежий", "свежую", "свежая", "свежие",
    )

    // ---------------------------------------------------------------- поиск блюда

    /**
     * Блюдо по словам: все слова → своё или справочник; не нашлось и есть «с» — каждая часть отдельно
     * («гречка с котлетой» → гречка, котлета); иначе — самый длинный набор слов, который находится
     * («вкусный домашний борщ» → «борщ»). Возвращает блюда и слова, по которым их нашли.
     */
    fun match(words: List<Word>, catalog: FoodCatalog, mine: List<Food>): List<Pair<Food, List<Word>>> {
        if (words.isEmpty()) return emptyList()
        find(words, catalog, mine)?.let { return listOf(it to words) }
        val joint = words.indexOfFirst { it.norm == "с" }
        if (joint > 0 && joint < words.lastIndex) {
            val left = words.subList(0, joint)
            val right = words.subList(joint + 1, words.size)
            val l = match(left, catalog, mine)
            val r = match(right, catalog, mine)
            if (l.isNotEmpty() || r.isNotEmpty()) return l + r
        }
        val content = words.filter { it.norm != "с" }
        for (k in content.size - 1 downTo 1) {
            // Главное слово в русском — обычно последнее («домашний борщ», «куриная грудка»): наборы с ним — первыми.
            val best = combinations(content, k)
                .sortedWith(compareByDescending<List<Word>> { it.last() === content.last() }.thenByDescending { c -> c.sumOf { it.norm.length } })
                .firstNotNullOfOrNull { c -> find(c, catalog, mine)?.let { it to c } }
            if (best != null) return listOf(best)
        }
        return emptyList()
    }

    private fun find(words: List<Word>, catalog: FoodCatalog, mine: List<Food>): Food? {
        val bases = words.map { base(it.norm) }
        // Своё — только если каждое слово совпало с началом слова названия почти целиком:
        // «сыр» не должен найти «Сырники», а «творога» — находит «Творог 5%».
        mine.firstOrNull { f ->
            val name = FoodCatalog.normalize(f.name).split(' ').filter { it.isNotEmpty() }
            bases.all { b ->
                val s = FoodCatalog.stem(b)
                name.any { w -> w == b || w.startsWith(s) && w.length - s.length <= 3 }
            }
        }?.let { return it }
        // В справочник — основы, а не сказанные формы: иначе «котлеты» дословно совпадут с «Рыбные котлеты»
        // и обойдут просто «Котлету».
        val c = catalog.search(bases.joinToString(" ") { FoodCatalog.stem(it) }, limit = 1).firstOrNull() ?: return null
        return Food(
            name = c.name, kcal100 = c.kcal100, protein100 = c.protein100, fat100 = c.fat100, carbs100 = c.carbs100,
            portionGrams = c.portionGrams, micros100 = c.micros, catalogId = c.id, spread = Spread.of(c),
        )
    }

    /**
     * Падежное окончание долой: после «с» блюда звучат в творительном («с сыром», «с мясом», «с рисом»),
     * а основа поиска справочника короткие слова не трогает.
     */
    internal fun base(w: String): String {
        if (w == "яиц") return "яйц"
        if (w.length < 5) return w
        for (e in CASE_ENDINGS) if (w.endsWith(e) && w.length - e.length >= 3) return w.dropLast(e.length)
        return w
    }

    private val CASE_ENDINGS = listOf("ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ом", "ем", "ой", "ей", "ам", "ям", "ах", "ях", "ов", "ев", "ую", "юю")

    private fun <T> combinations(list: List<T>, k: Int): List<List<T>> {
        if (k == 0) return listOf(emptyList())
        if (list.size < k) return emptyList()
        val head = list.first()
        val tail = list.drop(1)
        return combinations(tail, k - 1).map { listOf(head) + it } + combinations(tail, k)
    }
}
