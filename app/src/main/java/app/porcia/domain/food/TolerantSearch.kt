package app.porcia.domain.food

/**
 * Набрано в английской раскладке: «ujhxrf» → «гречка», «[kt,» → «хлеб». Только если в строке нет
 * кириллицы и есть латинские буквы; иначе null.
 */
object KeyboardLayout {
    private const val EN = "qwertyuiop[]asdfghjkl;'zxcvbnm,.`QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>~"
    private const val RU = "йцукенгшщзхъфывапролджэячсмитьбюёЙЦУКЕНГШЩЗХЪФЫВАПРОЛДЖЭЯЧСМИТЬБЮЁ"

    fun toCyrillic(s: String): String? {
        if (s.none { it in 'a'..'z' || it in 'A'..'Z' }) return null
        if (s.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }) return null
        return buildString(s.length) {
            for (ch in s) {
                val i = EN.indexOf(ch)
                append(if (i >= 0) RU[i] else ch)
            }
        }.lowercase()
    }
}

/** Опечатки: расстояние Дамерау — Левенштейна (перестановка соседних букв — одна ошибка). */
object Typos {
    /** Сколько ошибок прощаем в слове такой длины: до 3 букв — ни одной, до 5 — одну, дальше — две. */
    fun allowed(length: Int): Int = when {
        length < 4 -> 0
        length < 6 -> 1
        else -> 2
    }

    /** Расстояние, но не больше [max] + 1: дальше считать незачем. */
    fun distance(a: String, b: String, max: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        if (a == b) return 0
        val n = a.length
        val m = b.length
        var prev2 = IntArray(m + 1)
        var prev = IntArray(m + 1) { it }
        var cur = IntArray(m + 1)
        for (i in 1..n) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, prev2[j - 2] + 1)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return max + 1
            val t = prev2
            prev2 = prev
            prev = cur
            cur = t
        }
        return minOf(prev[m], max + 1)
    }
}

/**
 * Близкое по смыслу без интернета: разговорные и уменьшительные слова («курочка», «макарошки»,
 * «картоха») сводятся к словам справочника, а общие слова («фрукты», «сладкое», «газировка»)
 * раскрываются в то, что в них входит. Слова — после [FoodCatalog.normalize].
 */
object FoodWords {
    /** Разговорное начало слова → основы, по которым искать. */
    private val SLANG: List<Pair<String, List<String>>> = listOf(
        "картох" to listOf("картоф", "картош"),
        "картошеч" to listOf("картоф", "картош"),
        "шаверм" to listOf("шаурм"),
        "шаварм" to listOf("шаурм"),
        "бутер" to listOf("бутерброд"),
        "макарох" to listOf("макарон"),
        "морожк" to listOf("морожен"),
        "мороженк" to listOf("морожен"),
        "сгух" to listOf("сгущ"),
        "чаек" to listOf("чай"),
        "чаю" to listOf("чай"),
        "кофеек" to listOf("кофе"),
        "кофейк" to listOf("кофе"),
        "яичк" to listOf("яйц", "яичн"),
        "яйк" to listOf("яйц"),
        "курочк" to listOf("куриц", "курин"),
        "курятин" to listOf("куриц", "курин"),
        "куриц" to listOf("куриц", "курин"),
        "говяжь" to listOf("говяд"),
        "энергетик" to listOf("энергетич"),
        "протеинк" to listOf("протеин"),
        "пивк" to listOf("пиво"),
        "пивас" to listOf("пиво"),
        "винишк" to listOf("вино"),
        "сосисон" to listOf("сосиск"),
        "оливьешк" to listOf("оливье"),
        "борщец" to listOf("борщ"),
        "борщик" to listOf("борщ"),
        "супчик" to listOf("суп"),
        "салатик" to listOf("салат"),
        "творожок" to listOf("творог", "творож", "сырок"),
        "сырник" to listOf("сырник"),
        "колбаск" to listOf("колбас"),
        "сосисочк" to listOf("сосиск"),
        "пельмеш" to listOf("пельмен"),
        "макарош" to listOf("макарон"),
        "вареничк" to listOf("варени"),
        "печеньк" to listOf("печенье"),
        "конфетк" to listOf("конфет"),
        "шоколадк" to listOf("шоколад"),
        "огурчик" to listOf("огур"),
        "помидорк" to listOf("помидор", "томат"),
        "помидорчик" to listOf("помидор", "томат"),
        "рыбк" to listOf("рыба", "рыбн"),
        "хлебушек" to listOf("хлеб"),
        "хлебушк" to listOf("хлеб"),
        "блинчик" to listOf("блин"),
        "оладушк" to listOf("олад"),
        "кашк" to listOf("каша"),
        "кефирчик" to listOf("кефир"),
        "молочк" to listOf("молок", "молочн"),
        "сметанк" to listOf("сметан"),
        "маслиц" to listOf("масло", "масля"),
        "сырок" to listOf("сырок", "сыр"),
        "яблочк" to listOf("яблок", "яблочн"),
        "бананчик" to listOf("банан"),
        "мандаринк" to listOf("мандарин"),
        "арбузик" to listOf("арбуз"),
        "орешк" to listOf("орех"),
        "семечк" to listOf("семеч", "семен", "подсолнеч"),
        "булочк" to listOf("булоч", "булка"),
        "пирожок" to listOf("пирож"),
        "пирожк" to listOf("пирож"),
        "тортик" to listOf("торт"),
        "компотик" to listOf("компот"),
        "сочок" to listOf("сок"),
        "водичк" to listOf("вода"),
    )

    /** Общее слово → что в него входит. Ключ — начало слова запроса из одного слова или фраза. */
    private val CONCEPTS: List<Pair<List<String>, List<String>>> = listOf(
        listOf("фрукт") to listOf(
            "яблок", "банан", "апельсин", "груш", "мандарин", "киви", "виноград", "персик", "абрикос", "слив",
            "гранат", "манго", "ананас", "хурм", "грейпфрут", "нектарин", "помело",
        ),
        listOf("овощ") to listOf(
            "огур", "помидор", "томат", "морков", "капуст", "перец", "кабач", "брокколи", "свекл", "баклажан",
            "тыкв", "редис", "шпинат", "цветная",
        ),
        listOf("ягод") to listOf("клубник", "малин", "черник", "голубик", "вишн", "черешн", "смородин", "брусник", "клюкв", "ежевик"),
        listOf("сладк") to SWEET,
        listOf("сладост") to SWEET,
        listOf("десерт") to SWEET,
        listOf("вкусняшк") to SWEET,
        listOf("газировк") to SODA,
        listOf("газвод") to SODA,
        listOf("газированн") to SODA,
        listOf("лимонад") to SODA,
        listOf("напит") to listOf("сок", "чай", "кофе", "компот", "морс", "кефир", "молок", "вода", "какао"),
        listOf("крупа") to GRAINS,
        listOf("крупы") to GRAINS,
        listOf("гарнир") to GRAINS + listOf("пюре", "картоф"),
        listOf("птиц") to listOf("куриц", "курин", "индейк", "утк", "гус"),
        listOf("красн", "рыб") to listOf("лосос", "семг", "форел", "горбуш", "кета", "нерк"),
        listOf("морепрод") to listOf("кревет", "кальмар", "мид", "краб", "осьмин", "гребеш"),
        listOf("молочк") to DAIRY,
        listOf("кисломолочн") to DAIRY,
        listOf("молочн", "продук") to DAIRY,
        listOf("выпечк") to listOf("булоч", "пирож", "круассан", "пирог", "ватрушк", "слойк", "кекс", "маффин", "плюшк"),
        listOf("фастфуд") to FAST,
        listOf("фаст", "фуд") to FAST,
        listOf("закуск") to listOf("чипс", "сухарик", "орех", "попкорн", "крекер"),
        listOf("снек") to listOf("чипс", "сухарик", "орех", "попкорн", "крекер", "батончик"),
        listOf("орех") to listOf("миндал", "грецк", "фундук", "кешью", "арахис", "фисташ", "кедров", "пекан"),
        listOf("завтрак") to listOf("каша", "омлет", "сырник", "яичниц", "мюсл", "гранол", "оладь", "блин", "тост"),
        listOf("перекус") to listOf("батончик", "йогурт", "орех", "яблок", "банан", "творож", "сырок", "хлебц"),
        listOf("алкогол") to ALCOHOL,
        listOf("выпивк") to ALCOHOL,
        listOf("спиртн") to ALCOHOL,
        listOf("зелень") to listOf("укроп", "петрушк", "кинз", "базилик", "шпинат", "руккол", "салат листов"),
        listOf("бобов") to listOf("фасол", "горох", "нут", "чечевиц", "соя", "эдамаме"),
        listOf("соус") to listOf("майонез", "кетчуп", "горчиц", "соус", "песто", "аджик"),
        listOf("заправк") to listOf("майонез", "масло", "сметан", "соус", "уксус"),
    )

    private val SWEET get() = listOf(
        "торт", "пирожн", "конфет", "шоколад", "морожен", "печенье", "зефир", "мармелад", "вафл", "пастил", "халв",
        "эклер", "чизкейк", "медовик", "наполеон", "пончик", "сгущ",
    )
    private val SODA get() = listOf("кола", "лимонад", "спрайт", "фанта", "тоник", "газированн", "швепс", "пепси")
    private val GRAINS get() = listOf("греч", "рис", "булгур", "перлов", "пшен", "овсян", "кускус", "киноа", "макарон", "спагетти")
    private val DAIRY get() = listOf("кефир", "ряженк", "йогурт", "творог", "молок", "простокваш", "айран", "варенец", "снежок")
    private val FAST get() = listOf("бургер", "чизбургер", "шаурм", "пицц", "фри", "наггетс", "хот", "сэндвич", "роллы")
    private val ALCOHOL get() = listOf("пиво", "вино", "водк", "коньяк", "виски", "сидр", "шампанск", "ром", "джин", "текил")

    /** Уменьшительные суффиксы: «супчик» → «суп», «печенька» → «печен», «колбаска» → «колбас». */
    private val DIMINUTIVE = listOf(
        "очками", "ечками", "очка", "очки", "очек", "ечка", "ечко", "ечки", "ушка", "юшка", "ушки", "чики", "чика", "чик",
        "шки", "шка", "ьки", "ька", "ики", "ик", "ок", "ек", "ко", "ка", "ки",
    )

    /** Чередование на конце основы: «творож» → «творог», «молоч» → «молок». */
    private val ALTERNATION = mapOf('ж' to "г", 'ч' to "к", 'ш' to "х", 'щ' to "ст")

    /** Основы, по которым ещё искать слово: разговорная замена и слово без уменьшительного суффикса. */
    fun alternatives(token: String): List<String> {
        val out = LinkedHashSet<String>()
        SLANG.forEach { (start, stems) -> if (token.startsWith(start)) out += stems }
        // Разговорное слово уже узнали — суффикс не отрезаем: «курочка» без него — «кур», а это и «курага».
        if (out.isEmpty() && token.length >= 5) {
            for (suffix in DIMINUTIVE) {
                if (!token.endsWith(suffix)) continue
                val base = token.dropLast(suffix.length)
                if (base.length < 3) continue
                out += base
                ALTERNATION[base.last()]?.let { out += base.dropLast(1) + it }
                break
            }
        }
        out.remove(token)
        return out.toList()
    }

    /** Что входит в общее слово запроса, или null. [tokens] — слова запроса после нормализации. */
    fun concept(tokens: List<String>): List<String>? = CONCEPTS.firstOrNull { (key, _) ->
        key.size == tokens.size && key.indices.all { tokens[it].startsWith(key[it]) }
    }?.second
}

/**
 * Найденное в справочнике. [terms] — основы, которые совпали, для подсветки букв в названиях;
 * [shownFor] — как поняли запрос, если исправили раскладку или опечатку («гречка»), иначе null.
 */
data class CatalogHits(
    val foods: List<CatalogFood>,
    val terms: List<String> = emptyList(),
    val shownFor: String? = null,
) {
    companion object {
        val EMPTY = CatalogHits(emptyList())
    }
}

/** Какие буквы названия совпали с запросом: начала слов по [terms]. Для выделения в списке. */
fun highlightRanges(name: String, terms: List<String>): List<IntRange> {
    if (terms.isEmpty()) return emptyList()
    val lower = name.lowercase().replace('ё', 'е')
    val out = ArrayList<IntRange>()
    var i = 0
    while (i < lower.length) {
        if (!lower[i].isLetterOrDigit()) {
            i++
            continue
        }
        var end = i
        while (end < lower.length && lower[end].isLetterOrDigit()) end++
        val word = lower.substring(i, end)
        val best = terms.filter { it.isNotEmpty() && word.startsWith(it) }.maxOfOrNull { it.length }
        if (best != null) out += i until i + best
        i = end
    }
    return out
}
