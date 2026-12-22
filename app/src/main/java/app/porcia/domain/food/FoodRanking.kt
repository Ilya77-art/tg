package app.porcia.domain.food

/**
 * Кандидат «что на фото».
 *
 * [score] — доля среди всех блюд справочника (0..1, в сумме ≈ 1): её и показываем в процентах.
 * [probability] — насколько снимок вообще похож на это блюдо по мнению модели (0..1, независимо от
 * других блюд). У незнакомого блюда или не еды все вероятности маленькие, даже если доля большая.
 * [personal] — кандидат поднят памятью: похожее фото или прошлые исправления.
 */
data class FoodCandidate(
    val food: CatalogFood,
    val score: Float,
    val probability: Float = score,
    val personal: Boolean = false,
)

/**
 * Сводит вероятности модели «картинка — текст» в список блюд справочника.
 *
 * - Общие категории («Суп», «Мясное блюдо») похожи на любое блюдо своего рода, поэтому их вероятность
 *   занижена: они выходят вперёд, только если ничего конкретного не подошло.
 * - Доля блюда — отношение его шансов p/(1−p) к сумме шансов всех блюд. Так видно, насколько ответ
 *   выделяется среди остальных: на проверке это различает верные и ошибочные ответы лучше, чем сама p.
 * - Личное: блюда с похожих прошлых фото ([memory]) и исправления ([choices]: что человек выбирал,
 *   когда первым ответом было блюдо X) поднимаются выше.
 *
 * Пороги подобраны на фото Food-101 с блюдами из справочника: уверенный ответ дают ≈82% снимков,
 * и первое блюдо в нём верно в 95–97% случаев (проверено и на фото, не участвовавших в подборе).
 */
object FoodRanking {

    /** Общая категория весит в пять раз меньше конкретного блюда. */
    const val GENERIC_FACTOR = 0.2f

    /** Служебная группа описаний «не еда». */
    const val NONFOOD = "_nonfood"

    /** Ниже этой вероятности блюдо не показываем вовсе: на фото его, скорее всего, нет. */
    const val MIN_PROBABILITY = 0.001f

    /** Совсем маловероятные кандидаты только отвлекают. */
    const val MIN_SHARE = 0.01f

    /** Уверенный ответ: блюдо заметно выделяется среди прочих… */
    const val CONFIDENT_SHARE = 0.6f

    /** …и снимок действительно на него похож. */
    const val CONFIDENT_PROBABILITY = 0.01f

    private const val MAX_PROBABILITY = 0.999f

    /** Ключ, под которым запоминаем выбор человека: первый ответ модели. */
    fun choiceKey(topId: String) = "z:$topId"

    /**
     * [probabilities] — id блюда → вероятность (см. [FoodTextIndex.probabilities]).
     * [choices] — ключ [choiceKey] → (id блюда → сколько раз выбрано).
     * [memory] — id блюда → вероятность по похожим прошлым фото ([PhotoMemory.boosts]).
     */
    fun rank(
        probabilities: Map<String, Float>,
        catalog: FoodCatalog,
        limit: Int = 6,
        choices: Map<String, Map<String, Int>> = emptyMap(),
        memory: Map<String, Float> = emptyMap(),
    ): List<FoodCandidate> {
        val p = HashMap<String, Float>()
        for ((id, value) in probabilities) {
            if (id.startsWith("_")) continue
            val food = catalog[id] ?: continue
            p[id] = if (food.isGeneric) value * GENERIC_FACTOR else value
        }
        val personal = HashSet<String>()
        fun lift(id: String, value: Float) {
            if (catalog[id] == null) return
            val v = value.coerceAtMost(MAX_PROBABILITY)
            if (v > (p[id] ?: 0f)) {
                p[id] = v
                personal += id
            }
        }
        for ((id, value) in memory) lift(id, value)
        // Исправления: если при первом ответе X человек выбирал Y, Y поднимается до уровня X —
        // после двух-трёх одинаковых исправлений Y выходит первым, одна случайная правка не перебивает.
        for ((key, foods) in choices) {
            val base = p[key.removePrefix("z:")] ?: continue
            for ((id, count) in foods) lift(id, base * minOf(1.1f, 0.7f + 0.15f * count))
        }
        if (p.isEmpty()) return emptyList()
        val odds = p.mapValues { (_, v) -> v.coerceIn(0f, MAX_PROBABILITY).let { it / (1 - it) } }
        val total = odds.values.sum().takeIf { it > 0f } ?: return emptyList()
        return p.entries
            .map { (id, v) -> FoodCandidate(catalog[id]!!, odds.getValue(id) / total, v, personal = id in personal) }
            .filter { it.score >= MIN_SHARE && it.probability >= MIN_PROBABILITY }
            .sortedByDescending { it.score }
            .take(limit)
    }

    /** Первое блюдо можно сразу положить на тарелку. */
    fun isConfident(candidates: List<FoodCandidate>): Boolean {
        val top = candidates.firstOrNull() ?: return false
        return top.score >= CONFIDENT_SHARE && top.probability >= CONFIDENT_PROBABILITY
    }

    /** Снимок больше похож на что-то несъедобное (кот, экран, документ), чем на любое блюдо. */
    fun looksLikeNotFood(probabilities: Map<String, Float>): Boolean {
        val other = probabilities[NONFOOD] ?: return false
        val food = probabilities.entries.filter { !it.key.startsWith("_") }.maxOfOrNull { it.value } ?: 0f
        return other > food && food < CONFIDENT_PROBABILITY
    }
}

/** Один уверенный фрагмент или согласие нескольких менее уверенных.
 * Перекрывающиеся фрагменты зависимы. Не складываем их оценки в «процент уверенности». */
data class RegionEvidence(val matches: List<FoodCandidate>, val repeated: Set<String>) {
    fun extraFor(whole: List<FoodCandidate>): List<FoodCandidate> {
        val known = whole.map { it.food.id }.toSet()
        return matches.filterNot { it.food.id in known }.take(3)
    }

    fun order(whole: List<FoodCandidate>): List<FoodCandidate> {
        if (FoodRanking.isConfident(whole) && whole.firstOrNull()?.food?.isGeneric == false) return whole
        return whole.sortedByDescending { it.food.id in repeated }
    }

    companion object {
        fun collect(parts: List<List<FoodCandidate>>): RegionEvidence {
            val groups = parts.mapNotNull { it.firstOrNull() }
                .filter { !it.food.isGeneric && it.score >= .32f && it.probability >= .025f }
                .groupBy { it.food.id }
            val repeated = groups.filterValues { it.size >= 2 }.keys
            val accepted = groups.mapNotNull { (id, hits) ->
                val best = hits.maxBy { it.probability }
                if (id in repeated || hits.any { it.probability >= .05f && it.score >= FoodRanking.CONFIDENT_SHARE }) best
                else null
            }.sortedWith(compareByDescending<FoodCandidate> { it.food.id in repeated }.thenByDescending { it.probability })
            return RegionEvidence(accepted, repeated)
        }
    }
}
