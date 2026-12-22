package app.porcia.domain.food

import kotlin.math.roundToInt

/** Блюдо или продукт справочника: пищевая ценность на 100 г и типичная порция. */
data class CatalogFood(
    val id: String,
    val name: String,
    val kcal100: Double,
    val protein100: Double,
    val fat100: Double,
    val carbs100: Double,
    val portionGrams: Double,
    val keywords: String = "",
    /** Исходное название в базе (USDA, BLS) — для поиска латиницей и подсказки. */
    val nameEn: String = "",
    /** Витамины, минералы, жирные кислоты, кофеин на 100 г в формате [Nutrients.encode]; пусто — нет данных. */
    val micros: String = "",
    val template: Recipe? = null,
) {
    /** Общая категория («Суп», «Мясное блюдо»), а не конкретное блюдо. */
    val isGeneric: Boolean get() = id.startsWith(GENERIC_PREFIX)

    /** Запись из большой базы (USDA или BLS), а не из подобранного вручную списка. */
    val fromDatabase: Boolean get() = source != null

    val source: FoodDataSource? get() = when {
        USDA_ID.matches(id) -> FoodDataSource.USDA
        BLS_ID.matches(id) -> FoodDataSource.BLS
        else -> null
    }

    fun kcal(grams: Double) = kcal100 * grams / 100
    fun protein(grams: Double) = protein100 * grams / 100
    fun fat(grams: Double) = fat100 * grams / 100
    fun carbs(grams: Double) = carbs100 * grams / 100

    fun nutrients100(): Nutrients = Nutrients.decode(micros)

    companion object {
        const val GENERIC_PREFIX = "gen_"
        /** USDA: «u» и номер NDB из пяти цифр. Подобранные блюда («udon», «borscht») под это не подходят. */
        private val USDA_ID = Regex("^u\\d{5}$")

        /** BLS: «b» и код BLS — заглавная буква и шесть-семь знаков. */
        private val BLS_ID = Regex("^b[A-Z][0-9A-Z_]{6,7}$")
    }
}

enum class FoodDataSource(val short: String, val credit: String) {
    USDA("USDA", "USDA National Nutrient Database for Standard Reference, Legacy (2018) — общественное достояние"),
    BLS(
        "BLS",
        "Max Rubner-Institut (2025): Bundeslebensmittelschlüssel (BLS), версия 4.0, лицензия CC BY 4.0; " +
            "часть данных — Livsmedelsverket (Швеция), CC BY 4.0. Названия переведены машинным переводом, " +
            "энергия рассчитана по коэффициентам ЕС. Not published by the Max Rubner-Institut.",
    ),
}

/**
 * Справочник: подобранные вручную блюда из `assets/foods.tsv` (они же — ответы распознавания по фото)
 * и большая база `assets/fooddb.tsv` (USDA + BLS, витамины и минералы).
 */
class FoodCatalog(val foods: List<CatalogFood>) {

    private val byId = foods.associateBy { it.id }

    /** Слова для поиска считаем один раз: на 15 тысяч записей нормализация на каждый символ запроса заметна. */
    private val index: List<Indexed> by lazy { foods.mapIndexed { i, f -> Indexed.of(f, i) } }

    operator fun get(id: String): CatalogFood? = byId[id]

    /** Тот же справочник плюс другие записи (подобранные блюда идут первыми, повторы id отбрасываются). */
    fun plus(other: List<CatalogFood>): FoodCatalog = FoodCatalog(foods + other.filter { it.id !in byId })

    /**
     * Поиск по названию, синонимам и английскому названию. Каждое слово запроса должно найтись
     * хотя бы по основе («курица» находит «куриная», «гречка» — «гречневая»).
     * Выше — точные совпадения слов, совпадение в начале названия, подобранные вручную блюда и короткие названия.
     */
    fun search(query: String, limit: Int = 30): List<CatalogFood> = find(query, limit).foods

    /**
     * Поиск, который прощает ошибки: английская раскладка («ujhxrf» — «гречка»), опечатки («малако»),
     * разговорные и уменьшительные слова («курочка», «макарошки») и общие слова («фрукты», «газировка»).
     */
    fun find(query: String, limit: Int = 30): CatalogHits {
        val tokens = tokensOf(query)
        if (tokens.isEmpty()) return CatalogHits.EMPTY
        val converted = KeyboardLayout.toCyrillic(query)
        // Латиница: сначала как есть (английские названия базы), не нашлось — как русские буквы.
        val direct = findTokens(tokens, limit, fuzzy = converted == null)
        if (direct.foods.isNotEmpty() || converted == null) return direct
        val viaLayout = findTokens(tokensOf(converted), limit, fuzzy = true)
        return if (viaLayout.foods.isEmpty()) direct else viaLayout.copy(shownFor = viaLayout.shownFor ?: converted)
    }

    private fun tokensOf(query: String) = normalize(query).split(' ').filter { it.isNotBlank() }

    private fun findTokens(tokens: List<String>, limit: Int, fuzzy: Boolean): CatalogHits {
        val stems = tokens.map { stem(it) }
        val alts = tokens.map { FoodWords.alternatives(it) }
        val scored = LinkedHashMap<Indexed, Int>()
        for (item in index) {
            var score = 0
            var ok = true
            for (i in tokens.indices) {
                val s = item.match(tokens[i], stems[i], alts[i])
                if (s == 0) {
                    ok = false
                    break
                }
                score += s
            }
            if (!ok) continue
            if (item.nameWords.firstOrNull()?.startsWith(stems[0]) == true) score += 3
            scored[item] = score + bonus(item)
        }
        // Общее слово («фрукты») — ещё и то, что в него входит; подобранные блюда — выше случайных совпадений базы.
        // Ищут общее слово — значит, выбирают из того, что в него входит: такие блюда выше случайных совпадений
        // базы («Фрукты страсти»), но ниже точного названия из подобранных блюд.
        val concept = FoodWords.concept(tokens)
        if (concept != null) {
            for (item in index) {
                if (item.nameWords.any { w -> concept.any { w.startsWith(it) } }) {
                    scored[item] = maxOf(scored[item] ?: 0, 15 + bonus(item))
                }
            }
        }
        var terms = tokens + stems + alts.flatten() + concept.orEmpty()
        var shownFor: String? = null
        if (fuzzy && scored.size < 3) {
            val fixes = tokens.map { corrections(it) }
            if (fixes.any { it.isNotEmpty() }) {
                for (item in index) {
                    if (item in scored) continue
                    var score = 0
                    var ok = true
                    for (i in tokens.indices) {
                        // Самое частое исправление весомее остальных: «малако» — скорее «молоко», чем «малая».
                        val s = item.match(tokens[i], stems[i], alts[i]).takeIf { it > 0 }
                            ?: fixes[i].firstOrNull()?.let { item.match("", "", listOf(it)) }?.takeIf { it > 0 }?.let { it + 1 }
                            ?: item.match("", "", fixes[i]).takeIf { it > 0 }?.let { 1 }
                            ?: 0
                        if (s == 0) {
                            ok = false
                            break
                        }
                        score += s
                    }
                    if (ok) scored[item] = score + bonus(item)
                }
                terms = terms + fixes.flatten()
                shownFor = tokens.indices.joinToString(" ") { fixes[it].firstOrNull() ?: tokens[it] }
            }
        }
        val foods = scored.entries
            .sortedWith(
                compareByDescending<Map.Entry<Indexed, Int>> { it.value }.thenBy { it.key.food.name.length }.thenBy { it.key.order },
            )
            .take(limit)
            .map { it.key.food }
        return CatalogHits(foods, terms.filter { it.length >= 2 }.distinct(), shownFor.takeIf { foods.isNotEmpty() })
    }

    private fun bonus(item: Indexed): Int = (if (!item.food.fromDatabase) 3 else 0) - (if (item.food.isGeneric) 4 else 0)

    /** Все слова справочника и сколько раз они встречаются — для исправления опечаток. */
    private val vocabulary: Map<String, Int> by lazy {
        val m = HashMap<String, Int>()
        for (item in index) for (w in item.nameWords + item.otherWords) {
            if (w.length >= 3 && w.first() in 'а'..'я') m[w] = (m[w] ?: 0) + 1
        }
        m
    }

    /**
     * Как, вероятно, хотели написать слово: ближайшие слова справочника (и начала слов — пока его набирают).
     * Пусто, если слово и так находится или ошибок слишком много.
     */
    internal fun corrections(token: String): List<String> {
        val max = Typos.allowed(token.length)
        if (max == 0 || token.first() !in 'а'..'я') return emptyList()
        if (vocabulary.keys.any { it.startsWith(token) }) return emptyList()
        // Сначала целые слова («малако» → «молоко»); нет таких — начала слов: слово ещё набирают («гречь» → «гречка»).
        return closest(token, max) { it }.ifEmpty {
            closest(token, max) { w -> if (w.length > token.length) w.substring(0, token.length) else w }
        }
    }

    private inline fun closest(token: String, max: Int, part: (String) -> String): List<String> {
        var best = max + 1
        val found = ArrayList<Pair<String, Int>>()
        for ((w, n) in vocabulary) {
            val d = Typos.distance(token, part(w), best)
            if (d < best) {
                best = d
                found.clear()
            }
            if (d == best && d <= max) found += w to n
        }
        return found.sortedByDescending { it.second }.take(8).map { it.first }
    }

    private class Indexed(val food: CatalogFood, val nameWords: List<String>, val otherWords: List<String>, val order: Int) {
        /** 0 — слово не найдено; иначе вес совпадения: точное слово в названии выше основы в синонимах. */
        fun match(token: String, stem: String, alts: List<String> = emptyList()): Int {
            var best = 0
            for (w in nameWords) {
                val x = weight(w, token, stem, alts)
                if (x > 0) best = maxOf(best, x + 1) // в названии весомее, чем в синонимах
            }
            for (w in otherWords) best = maxOf(best, weight(w, token, stem, alts))
            return best
        }

        private fun weight(word: String, token: String, stem: String, alts: List<String>) = when {
            token.isNotEmpty() && word == token -> 6
            token.isNotEmpty() && word.startsWith(token) -> 4
            stem.isNotEmpty() && word.startsWith(stem) -> 2
            alts.any { word.startsWith(it) } -> 2
            else -> 0
        }

        companion object {
            fun of(f: CatalogFood, order: Int) = Indexed(
                f,
                words(f.name),
                words(f.keywords) + words(f.nameEn),
                order,
            )

            private fun words(s: String) = if (s.isBlank()) emptyList() else normalize(s).split(' ').filter { it.isNotEmpty() }
        }
    }

    companion object {
        fun parse(tsv: String): FoodCatalog {
            val foods = tsv.lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { line ->
                    val c = line.split('\t')
                    require(c.size >= 7) { "Мало колонок: $line" }
                    CatalogFood(
                        id = c[0].trim(),
                        name = c[1].trim(),
                        kcal100 = c[2].trim().toDouble(),
                        protein100 = c[3].trim().toDouble(),
                        fat100 = c[4].trim().toDouble(),
                        carbs100 = c[5].trim().toDouble(),
                        portionGrams = c[6].trim().toDouble(),
                        keywords = c.getOrNull(7).orEmpty().trim(),
                        micros = c.getOrNull(8).orEmpty().trim(),
                    )
                }
                .toList()
            return FoodCatalog(foods)
        }

        /**
         * Большая база `fooddb.tsv`: id, название, английское название, ккал, Б, Ж, У, порция, нутриенты, необязательные синонимы.
         * Битые строки пропускаем: одна ошибка в данных не должна оставлять человека без поиска.
         */
        fun parseDatabase(lines: Sequence<String>): List<CatalogFood> = lines
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val c = line.split('\t')
                if (c.size < 8) return@mapNotNull null
                CatalogFood(
                    id = c[0],
                    name = c[1],
                    nameEn = c[2],
                    keywords = c.getOrNull(9).orEmpty(),
                    kcal100 = c[3].toDoubleOrNull() ?: return@mapNotNull null,
                    protein100 = c[4].toDoubleOrNull() ?: 0.0,
                    fat100 = c[5].toDoubleOrNull() ?: 0.0,
                    carbs100 = c[6].toDoubleOrNull() ?: 0.0,
                    portionGrams = c[7].toDoubleOrNull() ?: 100.0,
                    micros = c.getOrNull(8).orEmpty(),
                )
            }
            .toList()

        fun normalize(s: String) = s.lowercase().replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        /**
         * Грубая основа слова: отрезаем окончание, чтобы «курица» нашла «куриная», а «яйцо» — «яйца».
         * Короткие слова («рис», «суп») не трогаем.
         */
        fun stem(token: String): String = when {
            token.length <= 3 || token.any { it.isDigit() } -> token
            // «яйцо» → «яйц», «кофе» → «коф», но «борщ» и «торт» целиком: иначе «борщ» найдёт «бородинский».
            token.length <= 5 -> if (token.last() in ENDINGS) token.dropLast(1) else token
            else -> token.dropLast(2)
        }

        private const val ENDINGS = "аеёиоуыэюяьйaeiouy"

    }
}

/** Округление граммов порции до «человеческих» значений: 5 г до 100 г, дальше 10 г. */
fun roundPortion(grams: Double): Double {
    val step = if (grams < 100) 5.0 else 10.0
    return ((grams / step).roundToInt() * step).coerceAtLeast(step)
}
