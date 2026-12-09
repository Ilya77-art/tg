package app.porcia.domain.food

/** Блюдо справочника, для которого дома есть главное, и что именно из кладовой пойдёт в дело. */
data class HomeDish(val food: IdeaFood, val uses: List<String>)

/**
 * Что можно сделать из того, что дома. Для блюд из советов ([MealIdeas.CATALOG_ROLES]) вручную
 * записано главное: каждая группа — хотя бы один продукт дома (для борща — свёкла и капуста; соль,
 * масло и специи считаем, что есть всегда). Совпадение — по корню слова в названии продукта.
 */
object PantryMatch {

    private fun rx(p: String) = Regex(p)

    // Корни слов. «(?<![а-я])» — начало слова: «рис», но не «ирис»; «сыр», но не «сырой».
    private val CHICKEN = rx("кур[иоя]|цыпл|бройлер")
    private val BEEF = rx("говя|телят")
    private val MINCE = rx("фарш")
    private val PORK = rx("свин|шашлык|баран")
    private val FISH = rx("(?<![а-я])рыб|треск|минта|хек(?![а-я])|судак|пикш|окун")
    private val SALMON = rx("горбуш|лосос|семг|кет[аы](?![а-я])|форел")
    private val TUNA = rx("тунец|тунц")
    private val EGGS = rx("яйц|яиц|яичн")
    private val BUCKWHEAT = rx("греч")
    private val RICE = rx("(?<![а-я])рис(?![а-я])|(?<![а-я])рисов")
    private val PASTA = rx("макарон|спагет|(?<![а-я])паст[аы](?![а-я])|лапш|вермиш|фузилл|пенне|рожки")
    private val POTATO = rx("картоф")
    private val CABBAGE = rx("капуст")
    private val BEET = rx("свекл|свёкл")
    private val CUCUMBER = rx("огурц|огурец")
    private val TOMATO = rx("томат(?!н)|помидор|черри")
    private val COTTAGE = rx("творог|творож")
    private val OATS = rx("овсян|геркулес|мюсли|гранол")
    private val KEFIR = rx("кефир")
    private val BEANS = rx("фасол")
    private val LENTILS = rx("чечевиц")
    private val PEPPER = rx("перец|перц")

    private val NEEDS: Map<String, List<Regex>> = buildMap {
        fun put(vararg ids: String, needs: List<Regex>) = ids.forEach { put(it, needs) }
        put(
            "chicken_breast", "baked_chicken", "kotleta_chicken", "chicken_paprika", "chicken_curry", "p_chicken_thigh_roast",
            "chicken_soup", "caesar", needs = listOf(CHICKEN),
        )
        put("steak", "goulash", "stroganoff", "p_beef_boiled", "goulash_soup", needs = listOf(BEEF))
        put("teftely", needs = listOf(MINCE))
        put("golubtsy", needs = listOf(MINCE, CABBAGE))
        put("stuffed_pepper", needs = listOf(MINCE, PEPPER))
        put("chili", needs = listOf(rx("фарш|говя"), BEANS))
        put("shashlik", needs = listOf(PORK))
        put("baked_fish", "fish_cakes", "p_cod", "ukha", needs = listOf(FISH))
        put("p_pink_salmon", needs = listOf(SALMON))
        put("shrimp", "tom_yum", needs = listOf(rx("кревет")))
        put("squid", needs = listOf(rx("кальмар")))
        put("p_tuna_canned", "nicoise", needs = listOf(TUNA))
        put("liver", needs = listOf(rx("печень(?!е)|печени|печенк|печёнк")))
        put("omelette", "fried_eggs", "scrambled", "boiled_egg", needs = listOf(EGGS))
        put("buckwheat", "p_buckwheat_milk", needs = listOf(BUCKWHEAT))
        put("rice", "p_rice_brown", "paella", needs = listOf(RICE))
        put("pilaf", needs = listOf(RICE, rx("говя|свин|баран|кур[иоя]|мяс")))
        put("kharcho", needs = listOf(RICE, BEEF))
        put("poke", needs = listOf(RICE, rx("лосос|семг|тунец|тунц|кревет")))
        put("p_bulgur", needs = listOf(rx("булгур")))
        put("p_quinoa", needs = listOf(rx("киноа")))
        put("couscous", needs = listOf(rx("кускус")))
        put("p_barley", needs = listOf(rx("перлов|ячмен")))
        put("millet", needs = listOf(rx("пшен")))
        put("p_lentils", "dal", needs = listOf(LENTILS))
        put("lobio", needs = listOf(BEANS))
        put("pea_soup", needs = listOf(rx("горох")))
        put("hummus", needs = listOf(rx("(?<![а-я])нут(?![а-я])|хумус")))
        put("pasta", needs = listOf(PASTA))
        put("noodles", needs = listOf(rx("лапш|удон|соба(?![а-я])|рамен")))
        put("lagman", needs = listOf(rx("лапш"), rx("говя|баран")))
        put("boiled_potato", "mashed_potato", needs = listOf(POTATO))
        put("p_sweet_potato", needs = listOf(rx("батат")))
        put("veg_salad", needs = listOf(rx("огурц|огурец|томат(?!н)|помидор")))
        put("greek_salad", needs = listOf(rx("огурц|огурец|помидор|томат(?!н)"), rx("фет[аы](?![а-я])|брынз")))
        put("coleslaw", "shchi", needs = listOf(CABBAGE))
        put("borscht", needs = listOf(BEET, CABBAGE))
        put("vinegret", needs = listOf(BEET))
        put("rassolnik", needs = listOf(rx("перлов"), CUCUMBER))
        put("okroshka", needs = listOf(rx("кефир|квас"), CUCUMBER))
        put("veg_stew", needs = listOf(rx("кабач|баклаж")))
        put("broccoli", needs = listOf(rx("брокол")))
        put("cauliflower", needs = listOf(rx("цветн")))
        put("p_green_beans", needs = listOf(rx("стручк")))
        put("oatmeal", "p_oatmeal_water", "muesli", needs = listOf(OATS))
        put("syrniki", "tvorog_casserole", "tvorog", "p_cottage_2", "p_cottage_grain", needs = listOf(COTTAGE))
        put("p_greek_yogurt", "yogurt", needs = listOf(rx("йогурт")))
        put("kefir", "p_kefir_1", needs = listOf(KEFIR))
        put("p_ryazhenka", needs = listOf(rx("ряженк")))
        put("cheese", needs = listOf(rx("(?<![а-я])сыр(?!(ой|ая|ое|ые|ого|ых|ую|ник|ок))")))
        put("p_adyghe", needs = listOf(rx("адыг")))
        put("nuts", "p_almond", needs = listOf(rx("орех|миндал|кешью|фундук|фисташ")))
        put("p_protein_bar", needs = listOf(rx("протеин")))
        put("apple", needs = listOf(rx("яблок")))
        put("banana", needs = listOf(rx("банан")))
        put("orange", needs = listOf(rx("апельсин")))
        put("p_pear", needs = listOf(rx("груш")))
        put("p_tangerine", needs = listOf(rx("мандарин")))
        put("p_kiwi", needs = listOf(rx("киви")))
        put("strawberry", needs = listOf(rx("клубник")))
        put("p_blueberry", needs = listOf(rx("черник|голубик")))
        put("p_raspberry", needs = listOf(rx("малин")))
        put("p_peach", needs = listOf(rx("персик")))
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е')

    /** Что из [home] закрывает каждую группу блюда [id]; null — чего-то нет или блюдо не размечено. */
    fun uses(id: String, home: List<String>): List<String>? {
        val needs = NEEDS[id] ?: return null
        val names = home.map { it to norm(it) }
        return needs.map { need -> names.firstOrNull { need.containsMatchIn(it.second) }?.first ?: return null }.distinct()
    }

    fun atHome(id: String, home: List<String>): Boolean = home.isNotEmpty() && uses(id, home) != null

    /**
     * Блюда справочника из того, что дома: сначала те, что используют больше продуктов из кладовой
     * (борщ лучше «просто капусты»), потом посытнее — белка на 100 ккал больше.
     */
    fun dishes(home: List<String>, foods: List<IdeaFood>, limit: Int = 8): List<HomeDish> {
        if (home.isEmpty()) return emptyList()
        return foods.mapNotNull { f -> uses(f.key, home)?.let { HomeDish(f, it) } }
            .sortedWith(compareByDescending<HomeDish> { it.uses.size }.thenByDescending { it.food.protein100 * 100 / maxOf(it.food.kcal100, 1.0) })
            .distinctBy { MealIdeas.familyOf(it.food.name) to it.uses }
            .take(limit)
    }
}
