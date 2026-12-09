package app.porcia.domain.food

import app.porcia.domain.Eaten
import app.porcia.domain.FoodKinds
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Какой приём пищи впереди. */
enum class Slot { BREAKFAST, LUNCH, DINNER, SNACK }

/** Что блюдо может делать в приёме пищи. */
enum class Role {
    /** Белковое горячее — с гарниром или овощами. */
    MAIN,
    SIDE,
    VEG,
    SOUP,

    /** Готовый обед целиком: поке, плов, голубцы. */
    DISH,
    BREAKFAST,
    SNACK,
    FRUIT,
}

/** Еда, из которой собираются варианты: блюдо справочника или своё (то, что человек ест и записывал). */
data class IdeaFood(
    val key: String,
    val name: String,
    val kcal100: Double,
    val protein100: Double,
    val fat100: Double,
    val carbs100: Double,
    val portion: Double,
    val roles: Set<Role>,
    /** Своё: из дневника или из сохранённых продуктов. */
    val mine: Boolean = false,
    /** Для своего — в какие приёмы пищи его записывали. */
    val slots: Set<Slot> = emptySet(),
    /** Нутриенты на 100 г ([Nutrients.encode]). */
    val micros100: String? = null,
    val barcode: String? = null,
    /** Штучное (яйцо, батончик): порция — целым числом штук такого веса. */
    val unit: Double? = null,
    /** Насколько примерны цифры ([Spread]). */
    val spread: Double = 0.0,
    /** Есть дома — в кладовой лежит то, из чего это делается ([PantryMatch]). */
    val atHome: Boolean = false,
) {
    fun kcal(g: Double) = kcal100 * g / 100
    fun protein(g: Double) = protein100 * g / 100
}

data class IdeaPart(val food: IdeaFood, val grams: Double) {
    val kcal: Double get() = food.kcal100 * grams / 100
    val protein: Double get() = food.protein100 * grams / 100
    val fat: Double get() = food.fat100 * grams / 100
    val carbs: Double get() = food.carbs100 * grams / 100
}

data class MealIdea(val parts: List<IdeaPart>) {
    val kcal: Double get() = parts.sumOf { it.kcal }
    val protein: Double get() = parts.sumOf { it.protein }
    val fat: Double get() = parts.sumOf { it.fat }
    val carbs: Double get() = parts.sumOf { it.carbs }
    val mine: Boolean get() = parts.any { it.food.mine }
    val atHome: Boolean get() = parts.any { it.food.atHome }
}

/** Сколько осталось на сегодня (может быть отрицательным — перебор). */
data class Leftover(val kcal: Double, val protein: Double, val fat: Double, val carbs: Double)

/** Сколько отвести на ближайший приём пищи и что туда предложить. */
data class IdeasPlan(val slot: Slot, val kcal: Double, val protein: Double, val ideas: List<MealIdea>)

/**
 * «Что съесть на оставшееся»: три варианта на ближайший приём пищи, которые укладываются в остаток
 * калорий и добирают белок. Один вариант — из своего (что человек уже ел), остальные — из справочника,
 * с разным источником белка. Порции подгоняются под остаток в разумных пределах (0,6–1,6 обычной).
 */
object MealIdeas {
    /** Меньше этого остатка предлагать нечего: норма почти набрана. */
    const val MIN_KCAL = 120.0

    /** Больше этого за один приём не предлагаем, даже если остаток большой. */
    private const val MAX_MEAL = 800.0

    /** Сколько основных приёмов ещё впереди: завтрак до 11, обед до 16, ужин до 22 — если в них ещё пусто. */
    fun mealsLeft(hour: Int, eaten: Set<Slot>): List<Slot> = buildList {
        if (hour < 11 && Slot.BREAKFAST !in eaten) add(Slot.BREAKFAST)
        if (hour < 16 && Slot.LUNCH !in eaten) add(Slot.LUNCH)
        if (hour < 22 && Slot.DINNER !in eaten) add(Slot.DINNER)
    }

    fun plan(left: Leftover, hour: Int, eaten: Set<Slot>, catalog: List<IdeaFood>, mine: List<IdeaFood>, count: Int = 3): IdeasPlan? {
        if (left.kcal < MIN_KCAL) return null
        val ahead = mealsLeft(hour, eaten)
        val slot = ahead.firstOrNull() ?: Slot.SNACK
        // Остаток делим на оставшиеся приёмы; ближайшему — не больше 60 %, если впереди ещё есть.
        val share = when {
            ahead.size <= 1 -> 1.0
            ahead.size == 2 -> 0.45
            else -> 0.3
        }
        val kcal = (left.kcal * share).coerceIn(minOf(left.kcal, 200.0), MAX_MEAL)
        val small = kcal < 300 || slot == Slot.SNACK
        val effSlot = if (small && slot != Slot.BREAKFAST) Slot.SNACK else slot
        val protein = max(0.0, left.protein * share)
        val ideas = suggest(left, effSlot, kcal, protein, catalog, mine, count)
        return IdeasPlan(effSlot, kcal, protein, ideas)
    }

    fun suggest(left: Leftover, slot: Slot, kcal: Double, protein: Double, catalog: List<IdeaFood>, mine: List<IdeaFood>, count: Int = 3): List<MealIdea> {
        val scored = ArrayList<Pair<MealIdea, Double>>()
        fun consider(idea: MealIdea?) {
            idea ?: return
            if (idea.parts.any { it.grams <= 0 }) return
            if (idea.kcal > left.kcal + 40 || idea.kcal > kcal * 1.35 + 30) return
            if (idea.kcal < kcal * 0.55) return
            scored += idea to score(idea, left, kcal, protein)
        }
        val by = { r: Role -> catalog.filter { r in it.roles } }
        val singles: List<Role>
        val pairs: List<Triple<Role, Role, Double>>
        when (slot) {
            Slot.BREAKFAST -> {
                singles = listOf(Role.BREAKFAST)
                pairs = listOf(Triple(Role.BREAKFAST, Role.FRUIT, 0.72))
            }
            Slot.LUNCH -> {
                singles = listOf(Role.SOUP, Role.DISH, Role.MAIN)
                pairs = listOf(Triple(Role.MAIN, Role.SIDE, 0.58), Triple(Role.MAIN, Role.VEG, 0.75))
            }
            Slot.DINNER -> {
                singles = listOf(Role.DISH, Role.MAIN)
                pairs = listOf(Triple(Role.MAIN, Role.VEG, 0.75), Triple(Role.MAIN, Role.SIDE, 0.58))
            }
            Slot.SNACK -> {
                singles = listOf(Role.SNACK, Role.FRUIT)
                pairs = if (kcal >= 220) listOf(Triple(Role.SNACK, Role.FRUIT, 0.65)) else emptyList()
            }
        }
        singles.flatMap(by).distinct().forEach { f -> consider(single(f, kcal, 0.6, 1.6)) }
        pairs.forEach { (a, b, share) ->
            for (fa in by(a)) {
                if (a == Role.SNACK && fa.protein100 < 8) continue
                for (fb in by(b)) if (fb.key != fa.key) consider(pair(fa, fb, kcal, share))
            }
        }
        // Своё — только в те приёмы, куда это уже записывали (перекус подходит всему небольшому).
        mine.filter { slot in it.slots || (slot == Slot.SNACK && it.kcal(it.portion) <= 350) }
            .forEach { f -> consider(single(f, kcal, 0.7, 1.4)) }

        return pick(scored, count)
    }

    private fun single(f: IdeaFood, kcal: Double, lo: Double, hi: Double): MealIdea? {
        val base = f.kcal(f.portion)
        if (base <= 0) return null
        return MealIdea(listOf(IdeaPart(f, round(f, f.portion * (kcal / base).coerceIn(lo, hi)))))
    }

    private fun pair(a: IdeaFood, b: IdeaFood, kcal: Double, share: Double): MealIdea? {
        val ka = a.kcal(a.portion)
        val kb = b.kcal(b.portion)
        if (ka <= 0 || kb <= 0) return null
        val ga = round(a, a.portion * (kcal * share / ka).coerceIn(0.6, 1.35))
        val rest = kcal - a.kcal(ga)
        // Фрукт к завтраку или перекусу — не больше обычной штуки с небольшим запасом.
        val hi = if (Role.FRUIT in b.roles) 1.2 else 1.5
        val gb = round(b, b.portion * (rest / kb).coerceIn(0.5, hi))
        return MealIdea(listOf(IdeaPart(a, ga), IdeaPart(b, gb)))
    }

    /** Порции — круглыми числами: до 60 г — по 5 г, дальше — по 10 г. */
    private fun round(f: IdeaFood, g: Double): Double {
        f.unit?.let { u -> return max(1, (g / u).roundToInt()) * u }
        return if (g < 60) max(5.0, (g / 5).roundToInt() * 5.0) else (g / 10).roundToInt() * 10.0
    }

    /** Меньше — лучше: попадание в калории, добор белка, не перебрать жиры; своё и простое — чуть выше. */
    private fun score(idea: MealIdea, left: Leftover, kcal: Double, protein: Double): Double {
        val kErr = abs(idea.kcal - kcal) / kcal
        val pGap = if (protein > 5) max(0.0, protein - idea.protein) / max(protein, 12.0) else 0.0
        val fatRoom = max(left.fat, 0.0) + 5
        val fatOver = max(0.0, idea.fat - fatRoom) / 30
        // Сладкое и жирное — не то, что стоит советовать: белок на 100 ккал как мера «сытости».
        val density = idea.protein * 100 / max(idea.kcal, 1.0)
        val lowProtein = if (protein > 10 && density < 4) 0.25 else 0.0
        // Из того, что дома, — заметно выше: не надо идти в магазин.
        val home = idea.parts.count { it.food.atHome }.toDouble() / idea.parts.size
        return kErr + 1.1 * pGap + 0.6 * fatOver + lowProtein +
            (if (idea.mine) -0.12 else 0.0) + (if (idea.parts.size > 1) 0.04 else 0.0) - 0.18 * home
    }

    /** Лучшие варианты, но разные: одно своё (если подходит), разные источники белка, без повторов. */
    private fun pick(scored: List<Pair<MealIdea, Double>>, count: Int): List<MealIdea> {
        val sorted = scored.sortedBy { it.second }
        if (sorted.isEmpty()) return emptyList()
        val out = ArrayList<MealIdea>()
        val best = sorted.first().second
        sorted.firstOrNull { it.first.mine && it.second <= best + 0.35 }?.let { out += it.first }
        fun family(i: MealIdea) = familyOf(i.parts.first().food.name)
        fun usedKeys() = out.flatMap { o -> o.parts.map { it.food.key } }.toSet()
        // Сначала — с другим источником белка, потом — хотя бы с другим блюдом.
        for (strict in listOf(true, false)) {
            for ((idea, _) in sorted) {
                if (out.size >= count) break
                if (idea in out || (idea.mine && out.any { it.mine })) continue
                val keys = idea.parts.map { it.food.key }
                if (keys.first() in usedKeys()) continue
                if (strict && (family(idea) in out.map(::family) || keys.any { it in usedKeys() })) continue
                out += idea
            }
        }
        return out.take(count)
    }

    private val FAMILIES = listOf(
        "птица" to Regex("кур|цыпл|индей|утк"),
        "рыба" to Regex("рыб|лосос|сёмг|семг|треск|минта|тунец|тунц|горбуш|хек|скумбр|кревет|кальмар|уха|морепр|поке|нисуаз|сельд|сардин"),
        "яйца" to Regex("яйц|яич|омлет"),
        "молочное" to Regex("творог|творож|сырник|йогурт|кефир|ряженк|сыр\\b|сыр |адыгей|моцарел|молок"),
        "мясо" to Regex("говя|свин|гуляш|бефстр|котлет|шашлык|стейк|голубц|тефтел|фарш|печень|чили|плов|перец фарш"),
        "бобовые" to Regex("чечев|фасол|нут|лобио|дал |горох|тофу|хумус"),
        "крупы" to Regex("каш|овсян|гречк|рис|мюсли|гранол"),
        "фрукты" to Regex("яблок|банан|апельсин|груш|мандарин|киви|клубник|черник|голубик|малин|персик"),
    )

    fun familyOf(name: String): String {
        val n = name.lowercase()
        return FAMILIES.firstOrNull { it.second.containsMatchIn(n) }?.first ?: n.substringBefore(' ')
    }

    /**
     * Какие блюда справочника (assets/foods.tsv) годятся в совет и в какой роли. Список ручной:
     * в справочнике есть и масло, и торты, и пиво — советовать их на остаток калорий незачем.
     */
    val CATALOG_ROLES: Map<String, Set<Role>> = buildMap {
        fun put(role: Role, vararg ids: String) = ids.forEach { merge(it, setOf(role)) { a, b -> a + b } }
        put(
            Role.MAIN, "chicken_breast", "baked_chicken", "kotleta_chicken", "chicken_paprika", "chicken_curry", "steak", "goulash",
            "stroganoff", "teftely", "shashlik", "baked_fish", "fish_cakes", "shrimp", "squid", "p_pink_salmon", "p_cod",
            "p_chicken_thigh_roast", "p_beef_boiled", "omelette", "liver", "p_tuna_canned",
        )
        put(
            Role.SIDE, "buckwheat", "rice", "p_rice_brown", "p_bulgur", "p_quinoa", "pasta", "boiled_potato", "mashed_potato",
            "couscous", "p_lentils", "p_barley", "p_sweet_potato",
        )
        put(Role.VEG, "veg_salad", "greek_salad", "coleslaw", "vinegret", "veg_stew", "broccoli", "cauliflower", "p_green_beans")
        put(
            Role.SOUP, "borscht", "shchi", "chicken_soup", "ukha", "pea_soup", "rassolnik", "okroshka", "minestrone",
            "goulash_soup", "lagman", "kharcho", "tom_yum",
        )
        put(Role.DISH, "poke", "nicoise", "caesar", "pilaf", "golubtsy", "stuffed_pepper", "chili", "dal", "lobio", "paella", "noodles")
        put(
            Role.BREAKFAST, "oatmeal", "p_oatmeal_water", "p_buckwheat_milk", "millet", "omelette", "fried_eggs", "scrambled",
            "syrniki", "tvorog_casserole", "tvorog", "p_cottage_2", "p_greek_yogurt", "muesli",
        )
        put(
            Role.SNACK, "tvorog", "p_cottage_2", "p_cottage_grain", "p_greek_yogurt", "yogurt", "kefir", "p_kefir_1", "p_ryazhenka",
            "boiled_egg", "cheese", "p_adyghe", "nuts", "p_almond", "p_protein_bar", "hummus", "veg_salad",
        )
        put(
            Role.FRUIT, "apple", "banana", "orange", "p_pear", "p_tangerine", "p_kiwi", "strawberry", "p_blueberry",
            "p_raspberry", "p_peach",
        )
    }

    fun catalogFoods(catalog: FoodCatalog): List<IdeaFood> = CATALOG_ROLES.mapNotNull { (id, roles) ->
        val f = catalog[id] ?: return@mapNotNull null
        IdeaFood(
            id, f.name, f.kcal100, f.protein100, f.fat100, f.carbs100, f.portionGrams, roles,
            micros100 = f.micros.ifBlank { null }, unit = UNITS[id], spread = Spread.of(f),
        )
    }

    private val UNITS = mapOf("boiled_egg" to 55.0, "p_protein_bar" to 50.0)

    /** Запись дневника для [mineFromDiary]. */
    data class Logged(
        val name: String,
        val grams: Double,
        val kcal: Double,
        val protein: Double,
        val fat: Double,
        val carbs: Double,
        val slot: Slot,
        val micros: String? = null,
        val spread: Double = 0.0,
    )

    /**
     * Своё из дневника: то, что записывали хотя бы [minTimes] раза. Калорийность на 100 г — средняя
     * по записям, порция — обычная для человека (медиана), приёмы пищи — где это ели.
     */
    fun mineFromDiary(history: List<Logged>, minTimes: Int = 2, limit: Int = 40): List<IdeaFood> =
        history
            .filter { suitable(it.name, it.grams, it.kcal, Nutrients.decode(it.micros)[Nutrient.SUGARS]) }
            .groupBy { it.name.trim().lowercase().replace('ё', 'е') }
            .filterValues { it.size >= minTimes }
            .values
            .sortedByDescending { it.size }
            .take(limit)
            .map { list ->
                val grams = list.sumOf { it.grams }
                val last = list.last()
                val portions = list.map { it.grams }.sorted()
                IdeaFood(
                    key = "mine:" + last.name.trim().lowercase(),
                    name = last.name.trim(),
                    kcal100 = list.sumOf { it.kcal } * 100 / grams,
                    protein100 = list.sumOf { it.protein } * 100 / grams,
                    fat100 = list.sumOf { it.fat } * 100 / grams,
                    carbs100 = list.sumOf { it.carbs } * 100 / grams,
                    portion = portions[portions.size / 2],
                    roles = emptySet(),
                    mine = true,
                    slots = list.map { it.slot }.toSet(),
                    micros100 = last.micros?.let { Nutrients.decode(it).scaled(100 / last.grams).encode() },
                    spread = last.spread,
                )
            }

    /** Сладкое, выпечка, алкоголь, соусы и напитки без калорий — из своего не советуем. */
    private val NOT_IDEA = Regex(
        "торт|пирожн|конфет|шоколад|мороже|печень[ея]|вафл|пончик|кекс|маффин|круассан|булоч|сырок|зефир|мармелад|пастил|халв|" +
            "пахлав|варень|джем|мёд|мед\\b|сахар|сироп|чипс|сухарик|попкорн|пиво|вино|водк|коньяк|виски|ром\\b|сидр|шампан|ликёр|" +
            "соус|майонез|кетчуп|масло|чай|кофе|капучино|латте|вода|энергетик|кола|лимонад",
        RegexOption.IGNORE_CASE,
    )

    /** Подходит ли своё в совет: не сладкий напиток, не десерт и не алкоголь, и порция — не глоток. */
    fun suitable(name: String, grams: Double, kcal: Double, sugars: Double?): Boolean {
        if (grams <= 0 || kcal < 60) return false
        if (NOT_IDEA.containsMatchIn(name)) return false
        return !FoodKinds.sweetDrink(Eaten(name, grams, kcal, 0.0, null, sugars))
    }
}
