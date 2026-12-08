package app.porcia.domain.food

import kotlin.math.abs
import kotlin.math.roundToInt

/** Что Gemini Nano увидела на фото: название по-английски и по-русски и масса порции на глаз. */
data class NanoItem(val english: String, val russian: String?, val grams: Double?)

/**
 * Ответ Gemini Nano. [notFood] — модель сказала, что еды на снимке нет.
 * [caption] — вместо списка блюд модель описала фото словами (запасной путь для телефонов,
 * где Prompt API не принимает картинки); блюда из описания находит [NanoMatcher.fromCaption].
 */
data class NanoAnswer(val items: List<NanoItem>, val notFood: Boolean = false, val caption: String? = null)

/**
 * Блюдо из ответа, сопоставленное со справочником. [food] == null — в справочнике не нашлось:
 * человеку предлагаем поиск по [NanoItem.russian] или [NanoItem.english].
 */
data class NanoPick(val item: NanoItem, val food: CatalogFood?, val grams: Double) {
    /** Что подставить в поиск, если блюдо не нашлось. */
    val query: String get() = item.russian ?: item.english
}

/**
 * Вопрос к Gemini Nano и разбор ответа.
 *
 * Небольшая модель на телефоне лучше всего понимает английский и надёжнее держит простой построчный
 * формат, чем вложенный JSON, поэтому просим строки «название | по-русски | граммы» и разбираем
 * их терпимо: маркеры списка, лишние пояснения, «~200 g», «150–200 г» и пропущенные поля.
 */
object NanoFood {
    const val PROMPT = """Look at the photo and list every food and drink you can see.
Reply with one line per item, in this exact format:
<dish name in English> | <dish name in Russian> | <estimated weight in grams>
Use short common dish names. Estimate the weight of the portion on the plate.
Do not add anything else. If there is no food in the photo, reply with the single word: none"""

    const val MAX_ITEMS = 6

    fun parse(text: String): NanoAnswer {
        val clean = text.replace("**", "").replace("`", "").trim()
        val first = clean.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.lowercase().orEmpty()
        if (first.isEmpty() || NONE.matches(first)) return NanoAnswer(emptyList(), notFood = first.isNotEmpty())
        val lines = clean.lines().map { it.replace(BULLET, "").trim() }.filter { it.isNotEmpty() }
        // Если модель держит формат, строки без «|» — пояснения («Here is the list:»), их пропускаем.
        val formatted = lines.any { '|' in it }
        val items = lines
            .filter { !formatted || '|' in it }
            .mapNotNull { if ('|' in it) columns(it) else freeLine(it) }
            .distinctBy { it.english.lowercase() }
            .take(MAX_ITEMS)
        return NanoAnswer(items, notFood = false)
    }

    /** «borscht | борщ | 300 g»; колонки могут быть пропущены или переставлены. */
    private fun columns(raw: String): NanoItem? {
        if (HEADER.containsMatchIn(raw.lowercase())) return null
        val parts = raw.split('|').map { it.trim().trim('<', '>', '"', '«', '»', '.').trim() }.filter { it.isNotEmpty() }
        val nameAt = parts.indexOfFirst { p -> p.any(Char::isLetter) && !GRAMS_ONLY.matches(p) }
        if (nameAt < 0) return null
        val name = strip(parts[nameAt]).takeIf { it.any(Char::isLetter) } ?: return null
        val rest = parts.drop(nameAt + 1)
        val russian = rest.firstOrNull(::hasCyrillic)?.let(::strip)?.takeIf { it.isNotEmpty() }
            ?: name.takeIf(::hasCyrillic)
        val grams = (rest.filter { GRAMS_ONLY.matches(it) } + rest + parts[nameAt]).firstNotNullOfOrNull(::gramsIn)
        return NanoItem(name, russian, grams)
    }

    /** Строка без разделителей: «Borscht (about 300 g)», «Borscht / Борщ — 300 г». */
    private fun freeLine(raw: String): NanoItem? {
        if (raw.endsWith(':') || raw.length > 80 || raw.split(' ').size > 8) return null
        val grams = gramsIn(raw)
        val name = strip(raw)
        if (!name.any(Char::isLetter)) return null
        val halves = name.split('/', '—', '–').map { it.trim() }.filter { it.isNotEmpty() }
        val english = halves.firstOrNull { !hasCyrillic(it) } ?: halves.first()
        val russian = halves.firstOrNull(::hasCyrillic)
        return NanoItem(english, russian, grams)
    }

    private fun strip(s: String) = s.replace(GRAMS_IN_TEXT, "").replace(TRAILING_JUNK, "").replace(LEADING_JUNK, "").trim()

    private fun hasCyrillic(s: String) = s.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }

    private fun gramsIn(s: String): Double? = when {
        GRAMS_ONLY.matches(s) -> grams(s)
        else -> GRAMS_IN_TEXT.find(s)?.let { grams(it.value) }
    }

    /** «200», «~200 g», «150-200 г», «about 250 grams» → граммы; вне 5…2000 — не верим. */
    internal fun grams(s: String): Double? {
        val numbers = NUMBER.findAll(s).map { it.value.replace(',', '.').toDouble() }.toList()
        if (numbers.isEmpty()) return null
        val value = if (numbers.size >= 2 && RANGE.containsMatchIn(s)) (numbers[0] + numbers[1]) / 2 else numbers[0]
        val g = if (KILO.containsMatchIn(s)) value * 1000 else value
        return g.takeIf { it in 5.0..2000.0 }?.let { (it / 5).roundToInt() * 5.0 }
    }

    private val NONE = Regex("^(none|no food|nothing|нет|ничего)\\b.*")
    private val BULLET = Regex("^\\s*(?:[-*•–—>]+|\\d+[.)])\\s*")
    private val HEADER = Regex("dish name|english name|name in english|estimated weight|weight in grams")
    private val NUMBER = Regex("\\d+(?:[.,]\\d+)?")
    private val RANGE = Regex("\\d\\s*(?:-|–|—|to|до)\\s*\\d")
    private val KILO = Regex("\\d\\s*(?:kg|кг)\\b")
    private const val AMOUNT = "[~≈]?\\s*(?:about|approx\\.?|approximately|около|примерно)?\\s*\\d+(?:[.,]\\d+)?" +
        "(?:\\s*(?:-|–|—|to|до)\\s*\\d+(?:[.,]\\d+)?)?\\s*"
    private const val UNIT = "(?:grams|gram|gr|g|kg|гр|г|кг)"
    private val GRAMS_ONLY = Regex("^$AMOUNT$UNIT?\\.?$", RegexOption.IGNORE_CASE)
    private val GRAMS_IN_TEXT = Regex("[(,]?\\s*$AMOUNT$UNIT(?![\\p{L}])\\.?\\)?", RegexOption.IGNORE_CASE)
    private val TRAILING_JUNK = Regex("[\\s—–:,(-]+$")
    private val LEADING_JUNK = Regex("^[\\s—–:,-]+")
}

/**
 * Сопоставление названий из ответа Gemini Nano со справочником.
 *
 * 1. Английские описания блюд, которые знает распознавание по фото ([phrases], `food_prompts.tsv`):
 *    все слова ответа нашлись в описании — это оно; при равенстве выигрывает блюдо, которое и SigLIP
 *    считал вероятным на этом снимке ([prior]).
 * 2. Русское название — поиском по всему справочнику (≈15 тыс. записей), сначала всеми словами,
 *    потом без последних слов («гречка с маслом» → «гречка»).
 * 3. Английское название — поиском по исходным названиям USDA и BLS.
 */
class NanoMatcher(phrases: Map<String, List<String>>, private val catalog: FoodCatalog) {

    /** Для каждого блюда: слова описаний и «названия» — части до запятой и самого id («fried_eggs» → fried egg). */
    private class Dish(val id: String, val descriptions: List<Set<String>>, val names: List<Set<String>>)

    private val dishes: List<Dish> = phrases.mapNotNull { (id, list) ->
        if (id.startsWith("_")) return@mapNotNull null
        val idName = tokens(id.removePrefix(CatalogFood.GENERIC_PREFIX).removePrefix("p_").replace('_', ' '))
        Dish(
            id,
            list.map(::tokens) + listOf(idName),
            (list.map { tokens(it.substringBefore(',')) } + listOf(idName)).filter { it.isNotEmpty() },
        )
    }

    fun match(answer: NanoAnswer, prior: Map<String, Float> = emptyMap()): List<NanoPick> =
        answer.items.map { match(it, prior) }.distinctBy { it.food?.id ?: "?" + it.item.english.lowercase() }

    fun match(item: NanoItem, prior: Map<String, Float> = emptyMap()): NanoPick {
        val (dish, score) = byPhrase(item.english, prior)
        val exactRu = item.russian?.let { catalog.search(it, limit = 1).firstOrNull() }
        val food = when {
            dish != null && score >= 1.0 -> dish
            exactRu != null -> exactRu
            dish != null && score >= 0.5 -> dish
            else -> item.russian?.let(::relaxedSearch) ?: englishSearch(item.english)
        }
        val grams = item.grams ?: food?.portionGrams ?: 0.0
        return NanoPick(item, food, roundPortion(grams.coerceIn(10.0, 1500.0)))
    }

    /**
     * Лучшее блюдо по английским описаниям и его оценка: 1 — все слова ответа нашлись в описании;
     * +0,5 — ответ совпал с названием блюда, +0,25 — содержит его. Общие категории («суп») чуть ниже
     * конкретных блюд; согласие с основной моделью ([prior]) поднимает блюдо, если все слова совпали.
     */
    internal fun byPhrase(english: String, prior: Map<String, Float> = emptyMap()): Pair<CatalogFood?, Double> {
        val q = tokens(english)
        if (q.isEmpty()) return null to 0.0
        var best: CatalogFood? = null
        var bestScore = 0.0
        var bestPrecision = -1.0
        for (dish in dishes) {
            val food = catalog[dish.id] ?: continue
            var coverage = 0.0
            var precision = 0.0
            for (d in dish.descriptions) {
                if (d.isEmpty()) continue
                val hit = q.count { it in d }
                val c = hit.toDouble() / q.size
                val pr = hit.toDouble() / d.size
                if (c > coverage || (c == coverage && pr > precision)) {
                    coverage = c
                    precision = pr
                }
            }
            if (coverage == 0.0) continue
            val bonus = when {
                dish.names.any { it == q } -> 0.5
                dish.names.any { q.containsAll(it) } -> 0.25
                else -> 0.0
            }
            var score = coverage + bonus
            if (food.isGeneric) score -= 0.2
            if (coverage >= 1.0) score += 0.6 * (prior[dish.id] ?: 0f)
            if (score > bestScore + 1e-6 || (abs(score - bestScore) <= 1e-6 && precision > bestPrecision)) {
                best = food
                bestScore = score
                bestPrecision = precision
            }
        }
        return best to bestScore
    }

    /**
     * Блюда по описанию фото — для телефонов, где Gemini Nano не принимает картинки в Prompt API и
     * отвечает только описанием («A bowl of red beetroot soup with sour cream and rye bread»).
     *
     * Жадно: берём блюдо, чьё описание лучше всего объясняет слова подписи (редкие слова весят больше,
     * неполное совпадение штрафуется), вычёркиваем эти слова и ищем следующее — так «борщ со сметаной
     * и ржаным хлебом» даёт борщ и хлеб, а не крем-суп. До трёх блюд; граммы — типичная порция.
     */
    fun fromCaption(caption: String, prior: Map<String, Float> = emptyMap()): List<NanoPick> {
        // «tomato sauce» — соус, а не помидор.
        val words = tokens(caption.lowercase().replace(SAUCE, "$1")).toMutableSet()
        val item = NanoItem(caption, null, null)
        val picks = ArrayList<NanoPick>()
        while (picks.size < 3 && words.isNotEmpty()) {
            var best: CatalogFood? = null
            var bestScore = 0.0
            var bestHit: Set<String> = emptySet()
            for (dish in dishes) {
                val food = catalog[dish.id] ?: continue
                if (picks.any { it.food?.id == food.id }) continue
                for (d in dish.descriptions) {
                    val hit = d.filterTo(HashSet()) { it in words }
                    if (hit.isEmpty()) continue
                    val mass = hit.sumOf(::idf)
                    val recall = mass / d.sumOf(::idf)
                    val p = prior[dish.id] ?: 0f
                    // Подпись подтверждает догадку основной модели: «a bowl of soup» + её «щи» → щи.
                    val supported = p >= CAPTION_SUPPORT && mass >= 1.5
                    if (recall < CAPTION_RECALL && !supported) continue
                    val kind = when {
                        food.isGeneric -> 0.8
                        dish.id.startsWith("p_") -> 0.9
                        else -> 1.0
                    }
                    var score = mass * recall * recall * kind + CAPTION_PRIOR * p
                    if (supported) score = maxOf(score, CAPTION_MIN + p)
                    if (score > bestScore) {
                        best = food
                        bestScore = score
                        bestHit = hit
                    }
                }
            }
            if (best == null || bestScore < CAPTION_MIN) break
            picks += NanoPick(item, best, roundPortion(best.portionGrams))
            words.removeAll(bestHit)
        }
        return picks
    }

    /** Редкость слова среди описаний блюд: «soup» встречается часто и весит мало, «borscht» — много. */
    private val documentFrequency: Map<String, Int> by lazy {
        val df = HashMap<String, Int>()
        dishes.forEach { dish -> dish.descriptions.flatten().toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        df
    }

    private fun idf(word: String): Double = kotlin.math.ln(1.0 + dishes.size.toDouble() / (1 + (documentFrequency[word] ?: 0)))

    private fun relaxedSearch(russian: String): CatalogFood? {
        val words = russian.split(' ', ',').filter { it.isNotBlank() }
        for (n in words.size - 1 downTo 1) {
            val q = words.take(n).joinToString(" ")
            if (n == 1 && q.length < 4) break
            catalog.search(q, limit = 1).firstOrNull()?.let { return it }
        }
        return null
    }

    private fun englishSearch(english: String): CatalogFood? {
        val q = tokens(english)
        if (q.isEmpty()) return null
        return catalog.search(q.joinToString(" "), limit = 1).firstOrNull()
    }

    companion object {
        /**
         * Пороги для описания фото. Оценка — сумма редкости совпавших слов × полнота²; ниже [CAPTION_MIN]
         * подпись «не про наши блюда» (кошка на клавиатуре не находит ничего). Подобраны на наборе
         * типичных подписей Gemini Nano — см. NanoFoodTest.
         */
        private const val CAPTION_MIN = 3.0
        private const val CAPTION_RECALL = 0.6
        private const val CAPTION_PRIOR = 2.0
        private const val CAPTION_SUPPORT = 0.2f
        private val SAUCE = Regex("[a-z]+ (sauce|dressing)")

        /** `food_prompts.tsv`: id<TAB>описание|описание|… (строки с # — комментарии). */
        fun parsePhrases(tsv: String): Map<String, List<String>> = tsv.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1).split('|').map { it.trim() }.filter { it.isNotEmpty() }
            }
            .toMap()

        private val STOP = setOf(
            "a", "an", "the", "of", "with", "and", "in", "on", "or", "some", "bowl", "plate", "cup", "glass", "mug",
            "slice", "piece", "serving", "portion", "side", "dish", "fresh", "homemade", "small", "large", "big",
            "few", "topped", "served", "food", "style",
        )

        internal fun tokens(s: String): Set<String> = s.lowercase()
            .split(Regex("[^a-z]+"))
            .filter { it.length > 1 && it !in STOP }
            .map(::stem)
            .filter { it !in STOP }
            .toSet()

        private fun stem(w: String): String = when {
            w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
            w.length > 4 && w.endsWith("oes") -> w.dropLast(2)
            w.length > 4 && (w.endsWith("ches") || w.endsWith("shes")) -> w.dropLast(2)
            w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
            else -> w
        }
    }
}
