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
    /** Классы моделей: «f:Borscht» (AIY food), «i:banana» (ImageNet). */
    val labels: List<String> = emptyList(),
    val keywords: String = "",
    /** Исходное название в базе (USDA, BLS) — для поиска латиницей и подсказки. */
    val nameEn: String = "",
    /** Витамины, минералы, жирные кислоты, кофеин на 100 г в формате [Nutrients.encode]; пусто — нет данных. */
    val micros: String = "",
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
    private val byLabel: Map<String, CatalogFood> = buildMap {
        foods.forEach { f -> f.labels.forEach { putIfAbsent(it, f) } }
    }

    /** Слова для поиска считаем один раз: на 15 тысяч записей нормализация на каждый символ запроса заметна. */
    private val index: List<Indexed> by lazy { foods.map { Indexed.of(it) } }

    operator fun get(id: String): CatalogFood? = byId[id]

    /** Блюдо по метке модели, например «f:Borscht» или «i:banana». */
    fun forLabel(key: String): CatalogFood? = byLabel[key]

    /** Тот же справочник плюс другие записи (подобранные блюда идут первыми, повторы id отбрасываются). */
    fun plus(other: List<CatalogFood>): FoodCatalog = FoodCatalog(foods + other.filter { it.id !in byId })

    /**
     * Поиск по названию, синонимам и английскому названию. Каждое слово запроса должно найтись
     * хотя бы по основе («курица» находит «куриная», «гречка» — «гречневая»).
     * Выше — точные совпадения слов, совпадение в начале названия, подобранные вручную блюда и короткие названия.
     */
    fun search(query: String, limit: Int = 30): List<CatalogFood> {
        val tokens = normalize(query).split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val stems = tokens.map { stem(it) }
        val scored = ArrayList<Pair<Indexed, Int>>()
        for (item in index) {
            var score = 0
            var ok = true
            for (i in tokens.indices) {
                val s = item.match(tokens[i], stems[i])
                if (s == 0) {
                    ok = false
                    break
                }
                score += s
            }
            if (!ok) continue
            if (item.nameWords.firstOrNull()?.startsWith(stems[0]) == true) score += 3
            if (!item.food.fromDatabase) score += 3
            if (item.food.isGeneric) score -= 4
            scored += item to score
        }
        return scored
            .sortedWith(compareByDescending<Pair<Indexed, Int>> { it.second }.thenBy { it.first.food.name.length })
            .take(limit)
            .map { it.first.food }
    }

    private class Indexed(val food: CatalogFood, val nameWords: List<String>, val otherWords: List<String>) {
        /** 0 — слово не найдено; иначе вес совпадения: точное слово в названии выше основы в синонимах. */
        fun match(token: String, stem: String): Int {
            var best = 0
            for (w in nameWords) {
                val x = weight(w, token, stem)
                if (x > 0) best = maxOf(best, x + 1) // в названии весомее, чем в синонимах
            }
            for (w in otherWords) best = maxOf(best, weight(w, token, stem))
            return best
        }

        private fun weight(word: String, token: String, stem: String) = when {
            word == token -> 6
            word.startsWith(token) -> 4
            word.startsWith(stem) -> 2
            else -> 0
        }

        companion object {
            fun of(f: CatalogFood) = Indexed(
                f,
                words(f.name),
                words(f.keywords) + words(f.nameEn),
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
                        labels = c.getOrNull(7).orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() },
                        keywords = c.getOrNull(8).orEmpty().trim(),
                        micros = c.getOrNull(9).orEmpty().trim(),
                    )
                }
                .toList()
            return FoodCatalog(foods)
        }

        /**
         * Большая база `fooddb.tsv`: id, название, английское название, ккал, Б, Ж, У, порция, нутриенты.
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
