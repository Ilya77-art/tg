package app.porcia.domain.food

import java.util.Locale
import kotlin.math.roundToInt

/** Итог по шкале вредности 1–100: чем больше, тем вреднее. */
enum class HarmBand(val range: IntRange, val title: String, val verdict: String) {
    EXCELLENT(1..20, "Низкий балл", "В известных данных мало факторов, которые повышают оценку."),
    GOOD(21..40, "Невысокий балл", "Подробный расчёт можно посмотреть ниже."),
    MODERATE(41..60, "Средний балл", "Сопоставьте состав с вашими целями на день."),
    POOR(61..80, "Повышенный балл", "Посмотрите, что сильнее всего повлияло на оценку."),
    BAD(81..100, "Высокий балл", "Можно сравнить состав и порцию с похожими продуктами."),
    ;

    companion object {
        fun of(value: Int): HarmBand = entries.firstOrNull { value in it.range } ?: if (value < 1) EXCELLENT else BAD
    }
}

/** Из чего складывается оценка; [max] — сколько баллов вредности может дать часть. */
enum class HarmPart(val title: String, val max: Int) {
    NUTRITION("Пищевая ценность", 55),
    PROCESSING("Степень обработки", 20),
    ADDITIVES("Добавки", 30),
    INGREDIENTS("Особые ингредиенты", 40),
}

enum class FactorKind { BAD, GOOD, INFO }

/** Одна причина оценки — для списка «почему так». [points] — сколько баллов вредности она дала. */
data class HarmFactor(
    val part: HarmPart,
    val kind: FactorKind,
    val title: String,
    val detail: String,
    val points: Int? = null,
    val additive: Additive? = null,
)

data class HarmScore(
    val value: Int,
    val band: HarmBand,
    val parts: Map<HarmPart, Int>,
    val factors: List<HarmFactor>,
    val nutri: NutriResult?,
    val nutriFromSource: Boolean,
    val nova: Int?,
    val novaEstimated: Boolean,
    val additives: List<Additive>,
    /** Чего не хватило для полной оценки — показываем честно. */
    val missing: List<String>,
) {
    val complete: Boolean get() = missing.isEmpty()
}

/** Продукт для оценки: пищевая ценность на 100 г, нутриенты, состав. */
data class HarmInput(
    val name: String,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val nutrients: Nutrients,
    val composition: ProductComposition?,
)

/**
 * Оценка вредности продукта 1–100. Складывается из четырёх частей:
 *
 * 1. Пищевая ценность (до 55) — Nutri-Score 2023: сахара, насыщенные жиры, соль и калории против
 *    белка, клетчатки, овощей и фруктов. Готовый балл Open Food Facts, если он есть.
 * 2. Степень обработки (до 20) — группа NOVA: ультраобработанные продукты (NOVA 4) в обзоре 45
 *    метаанализов (BMJ, 2024) связаны с болезнями сердца, диабетом 2 типа, тревогой и депрессией.
 * 3. Добавки (до 30) — по справочнику: высокий риск 14 баллов, умеренный 5, низкий 1.
 * 4. Особые ингредиенты — трансжиры, переработанное мясо, алкоголь, подсластители, пальмовое масло,
 *    глюкозно-фруктозный сироп, много кофеина.
 *
 * Добавка высокого риска не даёт оценке быть лучше «умеренно» (41), а переработанное мясо,
 * трансжиры и алкоголь — лучше «плохо» (61).
 */
object HarmScoring {

    private const val HIGH_RISK_POINTS = 14
    private const val MODERATE_RISK_POINTS = 5
    private const val LOW_RISK_POINTS = 1

    private val WATER = setOf("en:waters", "en:mineral-waters", "en:spring-waters", "en:natural-mineral-waters", "en:unsweetened-waters")
    private val BEVERAGES = setOf("en:beverages", "en:drinks", "en:carbonated-drinks", "en:juices", "en:sodas", "en:teas", "en:plant-based-beverages")
    private val FATS = setOf("en:fats", "en:vegetable-oils", "en:olive-oils", "en:vegetable-fats", "en:butters", "en:margarines", "en:nuts", "en:seeds", "en:nut-butters", "en:animal-fats")
    private val PROCESSED_MEAT = setOf(
        "en:prepared-meats", "en:sausages", "en:hams", "en:bacon", "en:salamis", "en:cured-meats", "en:frankfurters",
        "en:cooked-sausages", "en:dry-sausages", "en:smoked-sausages", "en:sliced-hams", "en:pates",
    )
    private val RED_MEAT = setOf("en:beef", "en:pork", "en:lamb", "en:veal", "en:beef-meat", "en:pork-meat")

    private val NAME_DRINK = Regex("(^|\\s)(напиток|сок|нектар|лимонад|газировка|кола|морс|квас|компот|энергетик|вода|чай|кофе|кефир|молоко|йогурт питьевой)", RegexOption.IGNORE_CASE)
    private val NAME_FAT = Regex("(^|\\s)(масло|маргарин|спред|сало|орех|орехи|семечки|миндаль|фундук|кешью|арахис|фисташки)", RegexOption.IGNORE_CASE)
    private val NAME_CHEESE = Regex("(^|\\s)сыр(\\s|$)", RegexOption.IGNORE_CASE)
    private val NAME_PROCESSED_MEAT = Regex("колбас|сосиск|сардельк|ветчин|бекон|салями|шпикачк|карбонад|буженин|сервелат|балык|хамон|пепперони|паштет мяс|грудинка копч", RegexOption.IGNORE_CASE)

    fun score(input: HarmInput, book: AdditiveBook): HarmScore {
        val c = input.composition ?: ProductComposition()
        val text = c.ingredients.orEmpty()
        val lowerText = text.lowercase(Locale.ROOT)
        val factors = ArrayList<HarmFactor>()
        val missing = ArrayList<String>()
        val hasIngredients = text.isNotBlank() || c.ingredientTags.isNotEmpty()

        // Добавки: из меток базы и из текста состава.
        val additives = LinkedHashMap<String, Additive>()
        c.additives.forEach { code -> book.find(code)?.let { additives.putIfAbsent(it.key, it) } }
        if (text.isNotBlank()) book.findInText(text).forEach { additives.putIfAbsent(it.key, it) }
        val additiveList = book.specific(additives.values.toList())
        val unknown = book.unrecognized(text, c.additives)
        if (unknown.isNotEmpty()) missing += "нет в справочнике — " + unknown.joinToString()
        if (additiveList.any { it.risk == AdditiveRisk.UNRATED }) missing += "для части добавок известна только функция"

        // 1. Пищевая ценность
        val sugars = input.nutrients[Nutrient.SUGARS]
        val satFat = input.nutrients[Nutrient.SAT_FAT]
        val salt = input.nutrients[Nutrient.SODIUM]?.let { it * 2.5 / 1000 }
        val fiber = input.nutrients[Nutrient.FIBER]
        val kind = kindOf(input, c)
        val sweetened = additiveList.any { it.isNonNutritiveSweetener } ||
            c.ingredientTags.any { it == "en:sweetener" || it == "en:artificial-sweetener" }
        val nutriInput = NutriInput(input.kcal, sugars, satFat, input.fat, salt, fiber, input.protein, c.fruitsVeg, sweetened)
        val own = NutriScore.compute(nutriInput, kind)
        val sourceGrade = c.nutriScore?.lowercase()?.firstOrNull()?.takeIf { it in 'a'..'e' }?.uppercaseChar()
        val nutriFromSource = sourceGrade != null
        val nutri = if (sourceGrade != null) {
            val value = c.nutriScoreValue
            own.copy(score = value ?: own.score, grade = sourceGrade)
        } else {
            own
        }
        if (sugars == null || satFat == null || salt == null) {
            missing += listOfNotNull(
                "сахара".takeIf { sugars == null },
                "насыщенные жиры".takeIf { satFat == null },
                "соль".takeIf { salt == null },
            ).joinToString(", ", prefix = "в карточке нет: ")
        }
        val nutritionPoints = when {
            sourceGrade != null && c.nutriScoreValue == null -> gradeMidpoint(sourceGrade)
            sourceGrade != null -> {
                // Open Food Facts знает категорию точнее нас: берём ту шкалу, в которой его балл даёт его же букву.
                val value = nutri.score
                val scale = listOf(kind, NutriKind.FOOD, NutriKind.BEVERAGE, NutriKind.FAT)
                    .firstOrNull { it != NutriKind.WATER && NutriScore.grade(value, it) == sourceGrade } ?: kind
                nutritionHarm(value, scale)
            }
            else -> nutritionHarm(nutri.score, kind)
        }
        factors += nutrientFactors(input, kind, sugars, satFat, salt, fiber)

        // 2. Обработка
        var nova = c.nova?.takeIf { it in 1..4 }
        var novaEstimated = false
        if (nova == null && hasIngredients) {
            nova = estimateNova(lowerText, c, additiveList)
            novaEstimated = nova != null
        }
        val processingPoints = when (nova) {
            1 -> 0
            2 -> 2
            3 -> 7
            4 -> 20
            else -> 0
        }
        if (nova == null) missing += "нет состава — не оценить обработку и добавки"
        nova?.let { factors += novaFactor(it, novaEstimated, c.novaMarkers, book) }

        // 3. Добавки
        var additivePoints = 0
        for (a in additiveList) {
            val p = when (a.risk) {
                AdditiveRisk.HIGH -> HIGH_RISK_POINTS
                AdditiveRisk.MODERATE -> MODERATE_RISK_POINTS
                AdditiveRisk.LOW -> LOW_RISK_POINTS
                AdditiveRisk.SAFE, AdditiveRisk.UNRATED -> 0
            }
            additivePoints += p
            if (a.risk == AdditiveRisk.MODERATE || a.risk == AdditiveRisk.HIGH) {
                factors += HarmFactor(
                    HarmPart.ADDITIVES, FactorKind.BAD, "${a.code} ${a.name}",
                    a.risk.title + (a.tagList.firstOrNull()?.let { " · ${it.badge.lowercase()}" } ?: ""),
                    p, a,
                )
            }
        }
        additivePoints = additivePoints.coerceAtMost(HarmPart.ADDITIVES.max)
        if (text.isNotBlank() && additiveList.isEmpty() && unknown.isEmpty()) {
            factors += HarmFactor(HarmPart.ADDITIVES, FactorKind.INFO, "Совпадений нет", "В доступном тексте не удалось распознать добавки. Проверьте этикетку.")
        }

        // 4. Особые ингредиенты
        var special = 0
        var floor = 1
        fun add(points: Int, title: String, detail: String, floorTo: Int = 1) {
            special += points
            floor = maxOf(floor, floorTo)
            factors += HarmFactor(HarmPart.INGREDIENTS, FactorKind.BAD, title, detail, points)
        }
        val tags = c.ingredientTags
        val partiallyHydrogenated = c.transFat?.let { it >= 0.5 } == true ||
            tags.any { "partially-hydrogenated" in it } || "частично гидрогенизир" in lowerText
        val hydrogenated = !partiallyHydrogenated && (
            tags.any { "hydrogenated" in it && "non-hydrogenated" !in it } ||
                "гидрогенизир" in lowerText || "заменитель молочного жира" in lowerText
            )
        if (partiallyHydrogenated) {
            add(12, "Трансжиры", "Частично гидрогенизированные жиры — источник трансжиров. ВОЗ призывает полностью убрать промышленные трансжиры из еды: они повышают риск инфаркта.", floorTo = 61)
        } else if (hydrogenated) {
            add(5, "Гидрогенизированные жиры", "Твёрдые растительные жиры (в том числе заменитель молочного жира) могут содержать трансжиры и много насыщенных жиров.")
        }
        val processedMeat = c.categories.any { it in PROCESSED_MEAT } || NAME_PROCESSED_MEAT.containsMatchIn(input.name)
        if (processedMeat) {
            // Нитрит уже посчитан среди добавок — здесь только остальной вред переработки мяса.
            val nitrite = additiveList.any { AdditiveTag.NITRO in it.tagList }
            add(if (nitrite) 4 else 10, "Переработанное мясо", "Колбасы, сосиски, ветчину МАИР относит к доказанным канцерогенам (группа 1): каждые 50 г в день повышают риск рака кишечника примерно на 18%.", floorTo = 61)
        }
        val alcohol = input.nutrients[Nutrient.ALCOHOL]
        if (alcohol != null && alcohol >= 0.5) {
            add(15, "Алкоголь", "Алкоголь — канцероген группы 1 по МАИР; безопасной дозы ВОЗ не называет.", floorTo = 61)
        }
        if (sweetened && kind != NutriKind.BEVERAGE) {
            add(4, "Подсластители", "ВОЗ (2023) не рекомендует подсластители для контроля веса: долгосрочной пользы нет, возможен рост риска диабета 2 типа и болезней сердца.")
        }
        val palm = c.analysis.any { it == "en:palm-oil" } || tags.any { it.startsWith("en:palm") } ||
            additiveList.any { it.palm == "yes" } || "пальмов" in lowerText
        if (palm) {
            add(3, "Пальмовое масло", "Много насыщенных жиров; при рафинации образуются глицидиловые эфиры — EFSA (2016) считает их генотоксичными канцерогенами.")
        }
        val hfcs = tags.any { it == "en:glucose-fructose-syrup" || it == "en:fructose-glucose-syrup" || it == "en:high-fructose-corn-syrup" } ||
            Regex("глюкозно-?\\s?фруктозн|фруктозно-?\\s?глюкозн").containsMatchIn(lowerText)
        if (hfcs) {
            add(3, "Глюкозно-фруктозный сироп", "Дешёвый добавленный сахар, признак ультраобработанного продукта.")
        }
        val caffeine = input.nutrients[Nutrient.CAFFEINE]
        if ((caffeine != null && caffeine > 15) || c.categories.contains("en:energy-drinks")) {
            add(5, "Много кофеина", "Больше 150 мг на литр: в ЕС такие напитки маркируют «не рекомендуется детям и беременным».")
        }

        val parts = linkedMapOf(
            HarmPart.NUTRITION to nutritionPoints,
            HarmPart.PROCESSING to processingPoints,
            HarmPart.ADDITIVES to additivePoints,
            HarmPart.INGREDIENTS to special.coerceAtMost(HarmPart.INGREDIENTS.max),
        )
        if (additiveList.any { it.risk == AdditiveRisk.HIGH }) floor = maxOf(floor, 41)
        val value = maxOf(parts.values.sum(), floor).coerceIn(1, 100)
        val ordered = factors.sortedWith(
            compareBy<HarmFactor> { it.kind.ordinal }.thenByDescending { it.points ?: 0 },
        )
        return HarmScore(
            value = value,
            band = HarmBand.of(value),
            parts = parts,
            factors = ordered,
            nutri = nutri,
            nutriFromSource = nutriFromSource,
            nova = nova,
            novaEstimated = novaEstimated,
            additives = additiveList,
            missing = missing,
        )
    }

    fun kindOf(input: HarmInput, c: ProductComposition): NutriKind {
        val cats = c.categories
        val sugars = input.nutrients[Nutrient.SUGARS] ?: 0.0
        return when {
            cats.any { it in WATER } && input.kcal < 1 && sugars <= 0.1 -> NutriKind.WATER
            cats.any { it in BEVERAGES } -> NutriKind.BEVERAGE
            cats.contains("en:cheeses") -> NutriKind.CHEESE
            cats.any { it in FATS } -> NutriKind.FAT
            cats.any { it in RED_MEAT } -> NutriKind.RED_MEAT
            cats.isNotEmpty() -> NutriKind.FOOD
            NAME_CHEESE.containsMatchIn(input.name) -> NutriKind.CHEESE
            NAME_FAT.containsMatchIn(input.name) && input.fat >= 40 -> NutriKind.FAT
            NAME_DRINK.containsMatchIn(input.name) && input.kcal < 80 -> NutriKind.BEVERAGE
            else -> NutriKind.FOOD
        }
    }

    /** Баллы вредности за пищевую ценность: точки — границы букв Nutri-Score, между ними линейно. */
    fun nutritionHarm(score: Int, kind: NutriKind): Int {
        val knots = when (kind) {
            NutriKind.WATER -> return 0
            NutriKind.BEVERAGE -> listOf(-10 to 4, 2 to 14, 6 to 30, 9 to 45, 20 to 55)
            NutriKind.FAT -> listOf(-15 to 0, -6 to 8, 2 to 14, 10 to 30, 18 to 45, 30 to 55)
            else -> listOf(-15 to 0, 0 to 8, 2 to 14, 10 to 30, 18 to 45, 30 to 55)
        }
        if (score <= knots.first().first) return knots.first().second
        if (score >= knots.last().first) return knots.last().second
        val i = knots.indexOfLast { it.first <= score }
        val (x0, y0) = knots[i]
        val (x1, y1) = knots[i + 1]
        return (y0 + (y1 - y0) * (score - x0).toDouble() / (x1 - x0)).roundToInt()
    }

    /** Если известна только буква Nutri-Score. */
    private fun gradeMidpoint(g: Char): Int = when (g) {
        'A' -> 5
        'B' -> 11
        'C' -> 22
        'D' -> 38
        else -> 50
    }

    /**
     * Ультраобработанный (NOVA 4), если в составе есть то, чего нет на домашней кухне: ароматизаторы,
     * красители, усилители вкуса, подсластители, эмульгаторы, загустители, глюкозно-фруктозный сироп,
     * гидрогенизированные жиры, изоляты белка, мальтодекстрин. Иначе — переработанный (NOVA 3),
     * если ингредиентов несколько; один ингредиент — не гадаем.
     */
    fun estimateNova(lowerText: String, c: ProductComposition, additives: List<Additive>): Int? {
        val cosmetic = setOf("Краситель", "Усилитель вкуса", "Подсластитель", "Эмульгатор", "Загуститель", "Стабилизатор", "Глазирователь", "Пенообразователь", "Модифицированный крахмал")
        val markers = Regex("ароматизатор|глюкозно|фруктозно|гидрогенизир|изолят|мальтодекстрин|модифицированн|заменитель|сухое молоко|сыворотк|инвертн")
        val upf = additives.any { a -> a.functions.any { it in cosmetic } } ||
            markers.containsMatchIn(lowerText) ||
            c.ingredientTags.any { it == "en:flavouring" || it == "en:glucose-fructose-syrup" || it == "en:maltodextrins" || "hydrogenated" in it }
        if (upf) return 4
        val items = lowerText.split(',', ';').count { it.isNotBlank() }
        return if (additives.isNotEmpty() || items >= 3) 3 else null
    }

    private fun novaFactor(nova: Int, estimated: Boolean, markers: List<String>, book: AdditiveBook): HarmFactor {
        val how = if (estimated) " (определили по составу)" else ""
        return when (nova) {
            4 -> {
                val why = markers.take(4).mapNotNull { m ->
                    book.find(m)?.let { "${it.code} ${it.name.lowercase()}" } ?: markerTitle(m)
                }.distinct()
                HarmFactor(
                    HarmPart.PROCESSING, FactorKind.BAD, "Ультраобработанный продукт$how",
                    "NOVA 4: промышленная рецептура из переработанных ингредиентов и добавок. Такие продукты связаны с болезнями сердца, диабетом 2 типа и депрессией (обзор в BMJ, 2024)." +
                        if (why.isNotEmpty()) " Признаки: ${why.joinToString(", ")}." else "",
                    20,
                )
            }
            3 -> HarmFactor(HarmPart.PROCESSING, FactorKind.INFO, "Переработанный продукт$how", "NOVA 3: продукт с солью, сахаром или маслом — консервы, сыры, хлеб.", 7)
            2 -> HarmFactor(HarmPart.PROCESSING, FactorKind.INFO, "Кулинарный ингредиент", "NOVA 2: масло, сахар, соль, мука — используются в готовке.", 2)
            else -> HarmFactor(HarmPart.PROCESSING, FactorKind.GOOD, "Натуральный продукт", "NOVA 1: не обработан или обработан минимально.", 0)
        }
    }

    private fun markerTitle(tag: String): String? = when (tag.removePrefix("en:")) {
        "flavouring", "flavourings" -> "ароматизатор"
        "natural-flavouring" -> "натуральный ароматизатор"
        "glucose-fructose-syrup", "fructose-glucose-syrup" -> "глюкозно-фруктозный сироп"
        "glucose-syrup", "glucose" -> "глюкозный сироп"
        "maltodextrins", "maltodextrin" -> "мальтодекстрин"
        "dextrose" -> "декстроза"
        "milk-proteins", "whey-protein", "whey" -> "сывороточный белок"
        "soy-protein-isolate", "soy-protein" -> "соевый белок"
        "hydrogenated-vegetable-oil", "partially-hydrogenated-vegetable-oil" -> "гидрогенизированный жир"
        "modified-starch" -> "модифицированный крахмал"
        "invert-sugar", "invert-sugar-syrup" -> "инвертный сироп"
        "sweetener" -> "подсластитель"
        else -> null
    }

    /**
     * Нутриенты против ориентиров на 100 г (светофор Агентства пищевых стандартов Великобритании)
     * и доля дневного предела ВОЗ: сахара 50 г, соль 5 г, насыщенные жиры ~22 г (10% энергии при 2000 ккал).
     */
    private fun nutrientFactors(
        input: HarmInput,
        kind: NutriKind,
        sugars: Double?,
        satFat: Double?,
        salt: Double?,
        fiber: Double?,
    ): List<HarmFactor> {
        if (kind == NutriKind.WATER) return listOf(HarmFactor(HarmPart.NUTRITION, FactorKind.GOOD, "Вода", "Без калорий, сахара и соли."))
        val drink = kind == NutriKind.BEVERAGE
        val per = if (drink) "100\u00A0мл" else "100\u00A0г"
        val out = ArrayList<HarmFactor>()
        fun level(v: Double, low: Double, high: Double) = when {
            v > high -> FactorKind.BAD
            v <= low -> FactorKind.GOOD
            else -> FactorKind.INFO
        }
        fun pct(v: Double, limit: Double) = (v / limit * 100).roundToInt()
        sugars?.let { s ->
            val k = level(s, if (drink) 2.5 else 5.0, if (drink) 11.25 else 22.5)
            if (k != FactorKind.INFO) {
                out += HarmFactor(
                    HarmPart.NUTRITION, k, if (k == FactorKind.BAD) "Много сахара" else "Мало сахара",
                    "${g(s)}\u00A0г на $per" + if (k == FactorKind.BAD) " — ${pct(s, 50.0)}% дневного предела ВОЗ (50\u00A0г)." else ".",
                )
            } else if (s > (if (drink) 5.0 else 12.5)) {
                out += HarmFactor(HarmPart.NUTRITION, FactorKind.INFO, "Заметно сахара", "${g(s)}\u00A0г на $per — ${pct(s, 50.0)}% дневного предела ВОЗ (50\u00A0г).")
            }
        }
        satFat?.let { s ->
            val k = level(s, if (drink) 0.75 else 1.5, if (drink) 2.5 else 5.0)
            if (k == FactorKind.BAD) {
                out += HarmFactor(HarmPart.NUTRITION, k, "Много насыщенных жиров", "${g(s)}\u00A0г на $per — ${pct(s, 22.0)}% дневного предела ВОЗ (около 22\u00A0г).")
            } else if (k == FactorKind.GOOD && input.fat > 3) {
                out += HarmFactor(HarmPart.NUTRITION, k, "Мало насыщенных жиров", "${g(s)}\u00A0г на $per.")
            }
        }
        salt?.let { s ->
            val k = level(s, 0.3, if (drink) 0.75 else 1.5)
            if (k == FactorKind.BAD) {
                out += HarmFactor(HarmPart.NUTRITION, k, "Много соли", "${g(s)}\u00A0г на $per — ${pct(s, 5.0)}% дневного предела ВОЗ (5\u00A0г).")
            } else if (k == FactorKind.GOOD && !drink) {
                out += HarmFactor(HarmPart.NUTRITION, k, "Мало соли", "${g(s)}\u00A0г на $per.")
            }
        }
        if (!drink && input.kcal > 400) {
            out += HarmFactor(HarmPart.NUTRITION, FactorKind.INFO, "Калорийный", "${input.kcal.roundToInt()}\u00A0ккал на 100\u00A0г.")
        }
        fiber?.let { f ->
            if (f >= 6) out += HarmFactor(HarmPart.NUTRITION, FactorKind.GOOD, "Много клетчатки", "${g(f)}\u00A0г на $per: «высокое содержание» по нормам ЕС — от 6\u00A0г.")
            else if (f >= 3) out += HarmFactor(HarmPart.NUTRITION, FactorKind.GOOD, "Есть клетчатка", "${g(f)}\u00A0г на $per: «источник клетчатки» по нормам ЕС — от 3\u00A0г.")
        }
        if (input.kcal > 0) {
            val share = input.protein * 4 / input.kcal
            if (share >= 0.2 && input.protein >= 5) {
                out += HarmFactor(HarmPart.NUTRITION, FactorKind.GOOD, "Много белка", "${g(input.protein)}\u00A0г на $per — ${(share * 100).roundToInt()}% калорий.")
            }
        }
        return out
    }

    private fun g(v: Double): String =
        if (v >= 10) v.roundToInt().toString() else String.format(Locale.forLanguageTag("ru"), "%.1f", v).replace(".0", "").replace(",0", "")
}
