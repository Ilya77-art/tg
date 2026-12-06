package app.porcia.domain.food

/** Ответ одной модели: метка («f:Borscht», «i:banana») и вероятность 0..1. */
data class LabelScore(val key: String, val score: Float)

/**
 * Кандидат «что на фото»: блюдо справочника, общая уверенность и класс модели, по которому оно найдено
 * (для общей категории — исходное название блюда, например «Miso soup»).
 */
data class FoodCandidate(val food: CatalogFood, val score: Float, val modelLabel: String, val personal: Boolean = false)

/**
 * Сведение ответов по нескольким видам одного снимка. Кадр и зеркальная копия усредняются
 * (случайный всплеск одной метки гасится), центр берётся по максимуму, четверти — с понижением:
 * они нужны, чтобы второе блюдо на тарелке попало в кандидаты, а не чтобы перебить главное.
 */
object FoodViews {
    private const val PART_FACTOR = 0.8f

    fun combine(full: List<LabelScore>, mirrored: List<LabelScore>, center: List<LabelScore>, parts: List<LabelScore>): List<LabelScore> {
        fun best(list: List<LabelScore>) = list.groupBy { it.key }.mapValues { (_, v) -> v.maxOf { it.score } }
        val f = best(full)
        val m = best(mirrored)
        val c = best(center)
        val p = best(parts)
        val keys = f.keys + m.keys + c.keys + p.keys
        return keys.map { k ->
            val main = ((f[k] ?: 0f) + (m[k] ?: 0f)) / 2
            LabelScore(k, maxOf(main, c[k] ?: 0f, (p[k] ?: 0f) * PART_FACTOR))
        }
    }
}

/**
 * Сводит ответы двух моделей в список блюд справочника.
 *
 * - AIY food_V1 знает ~2000 готовых блюд, ImageNet — фрукты, овощи, напитки и немного фастфуда.
 * - Несколько классов могут вести к одному блюду (Hamburger и Veggie burger → «Бургер»): их вероятности
 *   складываются внутри модели. Между моделями берётся максимум — шкалы у них разные.
 * - Класс AIY без записи в справочнике относится к общей категории по названию («… soup» → «Суп»)
 *   с понижающим коэффициентом: конкретное блюдо полезнее категории.
 */
object FoodRanking {

    /** Ниже этого порога кандидата не показываем. */
    const val MIN_SCORE = 0.04f

    /** Если лучший кандидат ниже — честно говорим, что не узнали. */
    const val CONFIDENT_SCORE = 0.12f

    private const val GENERIC_FACTOR = 0.7f

    /** Посуда без еды узнаётся моделью уверенно, но говорит о содержимом мало. */
    private val weakImageNet = mapOf("i:cup" to 0.5f, "i:coffee mug" to 0.5f)

    /**
     * [personal] — что человек раньше выбирал при этих метках: метка → (id блюда → сколько раз).
     * Выбор поднимает блюдо до уровня уверенности метки: после двух-трёх исправлений оно выходит первым.
     */
    fun rank(
        scores: List<LabelScore>,
        catalog: FoodCatalog,
        limit: Int = 6,
        personal: Map<String, Map<String, Int>> = emptyMap(),
    ): List<FoodCandidate> {
        // model → foodId → (сумма, лучшая метка)
        val perModel = HashMap<Char, HashMap<String, Pair<Float, LabelScore>>>()
        for (s in scores) {
            if (s.key.length < 3 || s.score <= 0f) continue
            val model = s.key[0]
            val (food, factor) = resolve(s.key, catalog) ?: continue
            val weighted = s.score * factor * (weakImageNet[s.key] ?: 1f)
            val bucket = perModel.getOrPut(model) { HashMap() }
            val prev = bucket[food.id]
            bucket[food.id] = if (prev == null) {
                weighted to s
            } else {
                (prev.first + weighted) to (if (s.score > prev.second.score) s else prev.second)
            }
        }
        val merged = HashMap<String, FoodCandidate>()
        for ((_, foods) in perModel) {
            for ((id, pair) in foods) {
                val food = catalog[id] ?: continue
                val score = pair.first.coerceAtMost(1f)
                val label = pair.second.key.substringAfter(':')
                val prev = merged[id]
                if (prev == null || score > prev.score) merged[id] = FoodCandidate(food, score, label)
            }
        }
        if (personal.isNotEmpty()) {
            val byKey = scores.groupBy { it.key }.mapValues { (_, v) -> v.maxOf { it.score } }
            for ((label, foods) in personal) {
                val labelScore = byKey[label] ?: continue
                for ((id, count) in foods) {
                    val food = catalog[id] ?: continue
                    val boost = (labelScore * minOf(1.1f, 0.7f + 0.15f * count)).coerceAtMost(1f)
                    val prev = merged[id]
                    if (prev == null || boost > prev.score) {
                        merged[id] = FoodCandidate(food, boost, prev?.modelLabel ?: label.substringAfter(':'), personal = true)
                    }
                }
            }
        }
        return merged.values
            .filter { it.score >= MIN_SCORE }
            .sortedByDescending { it.score }
            .take(limit)
    }

    private fun resolve(key: String, catalog: FoodCatalog): Pair<CatalogFood, Float>? {
        catalog.forLabel(key)?.let { return it to 1f }
        if (!key.startsWith("f:")) return null // классы ImageNet вне справочника — не еда
        val name = key.substring(2)
        if (name.startsWith("/") || name == "__background__") return null
        val id = genericFor(name) ?: return null
        return catalog[id]?.let { it to GENERIC_FACTOR }
    }

    private val rules: List<Pair<Regex, String>> = listOf(
        "curry|masala|korma|vindaloo" to "gen_curry",
        "soup|chowder|broth|bisque|consomm|potage|zuppa|sopa|caldo|chorba|ciorb|(^|[\\s-])(tang|guk)$|jjigae|ramen|pho\\b" to "gen_soup",
        "stew|ragout|goulash|tajine|tagine|casserole|chili|hot pot|nabe|jeongol|cassoulet" to "gen_stew",
        "salad|slaw" to "gen_salad",
        "burger" to "burger",
        "sandwich|po' boy|\\bsub\\b|panini|torta\\b|bocadillo" to "sandwich",
        "pizza" to "pizza",
        "hot dog|\\bdog\\b|wiener" to "hot_dog",
        "dumpling|jiaozi|wonton|manti|pierogi|gyoza|\\bbao\\b|baozi|momo|knödel|knedl|halušky|gnocchi|ravioli" to "gen_dumpling",
        "noodle|ramen|udon|soba|\\bmein\\b|pasta|spaghetti|macaroni|lasagn|fettuc|penne|tagliat|vermicelli|\\bmi\\b|\\bmee\\b|mie\\b" to "gen_pasta",
        "rice|biryani|pilaf|pilau|risotto|paella|congee|\\bbap\\b|nasi\\b|arroz" to "gen_rice",
        "ice cream|sundae|gelato|sorbet|kulfi|shave ice|shaved ice|frozen" to "ice_cream",
        "cake|torte|gateau|gâteau|brownie|cheesecake" to "gen_cake",
        "cookie|biscuit|macaron|wafer" to "cookies",
        "pudding|custard|flan|mousse|panna cotta|crème|creme|jelly|parfait|trifle|halwa|kheer" to "pudding",
        "pancake|crêpe|crepe|waffle|fritter|blin" to "oladi",
        "bread|loaf|\\broti\\b|naan|paratha|flatbread|\\bpita\\b|tortilla|bun\\b|roll\\b|bagel|pretzel" to "gen_bread",
        "pie\\b|tart\\b|pastry|strudel|börek|burek|croissant|danish|scone|muffin|pasty|empanada" to "gen_bakery",
        "candy|sweet|toffee|fudge|caramel|chocolate|halva|nougat|marzipan|praline" to "candy",
        "chicken|duck|turkey|\\bhen\\b|goose|quail|squab|pigeon" to "gen_poultry",
        "fish|salmon|tuna|\\bcod\\b|shrimp|prawn|crab|lobster|squid|octopus|oyster|clam|mussel|scallop|seafood|\\beel\\b|haddock|herring|anchov|sardine|cuttlefish|roe" to "gen_fish",
        "beef|pork|lamb|mutton|steak|kebab|kabob|meat|sausage|\\bham\\b|bacon|veal|ribs?\\b|brisket|\\box|bulgogi|galbi|goat|venison|rabbit|liver|tripe" to "gen_meat",
        "egg|omelet" to "gen_egg",
        "tofu|doufu|dōfu|dofu" to "gen_tofu",
        "potato|fries|chips|hash brown" to "gen_potato",
    ).map { (pattern, id) -> Regex(pattern, RegexOption.IGNORE_CASE) to id }

    /** Общая категория по английскому названию блюда; «Блюдо», если ничего не подошло. */
    fun genericFor(name: String): String = rules.firstOrNull { it.first.containsMatchIn(name) }?.second ?: "gen_dish"
}
