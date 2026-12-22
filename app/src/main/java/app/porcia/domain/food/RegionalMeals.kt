package app.porcia.domain.food

/** Примеры домашних рецептов для редактирования. Вода учтена в выходе.
 * Витамины и минералы не экстраполируем из сырых ингредиентов. */
object RegionalMeals {
    fun from(catalog: FoodCatalog): List<CatalogFood> = buildList {
        fun dish(id: String, name: String, words: String, yieldG: Int, portions: Int, grams: String) {
            val ingredients = grams.split(" ").map { item ->
                val key = item.substringBefore(':')
                val f = requireNotNull(catalog[key] ?: catalog["p_$key"]) { key }
                Recipe.Ingredient(f.name, item.substringAfter(':').toDouble(), f.kcal100,
                    f.protein100, f.fat100, f.carbs100)
            }
            val recipe = Recipe(ingredients, yieldG.toDouble(), portions)
            add(CatalogFood("region_$id", name, recipe.kcal100, recipe.protein100, recipe.fat100,
                recipe.carbs100, recipe.portionGrams, keywords = words, template = recipe))
        }
        dish("shurpa", "Шурпа с бараниной", "шорпа сорпа шурбо", 1600, 4,
            "lamb:400 potato_raw:350 carrot:120 onion:100 tomato:180 pepper:100")
        dish("mastava", "Мастава с говядиной", "мастоба узбекский суп", 1400, 4,
            "beef_lean:250 rice_dry:80 potato_raw:170 tomato:150 carrot:100 onion:70 sunflower_oil:20")
        dish("dimlama", "Димлама с бараниной", "дамлама думляма тушеные овощи", 1200, 4,
            "lamb:380 potato_raw:300 onion:160 cabbage:330 tomato:170 carrot:110 pepper:100")
        dish("osh", "Плов с нутом и изюмом", "ош палов узбекский", 1200, 4,
            "rice_dry:270 beef_lean:270 carrot:270 onion:80 sunflower_oil:65 chickpeas:100 raisins:40")
        dish("achichuk", "Ачичук", "ачучук шакароб салат помидоры", 400, 2,
            "tomato:330 onion:60 herbs:10")
        dish("chuchvara", "Чучвара в бульоне", "тушбера чучпара", 1200, 4,
            "flour:170 egg_raw:40 beef_mince:200 onion:80 broth:670 tomato:100")
        dish("kazan", "Казан-кебаб с картофелем", "казон кабоб", 1100, 4,
            "lamb:560 potato_raw:700 onion:140 sunflower_oil:55")
        dish("kuurdak", "Куырдак с печенью", "куурдак қуырдақ жаркое", 960, 4,
            "beef_liver:280 lamb:260 potato_raw:420 onion:180 sunflower_oil:35")
        dish("baursak", "Баурсаки на кефире", "баурсак боорсок бауырсақ", 480, 8,
            "flour:300 kefir:160 egg_raw:50 sugar:18 sunflower_oil:48")
        dish("shelpek", "Шельпек", "шелпек лепешка", 400, 5,
            "flour:260 milk:140 sunflower_oil:42 sugar:10")
        dish("oromo", "Оромо с тыквой", "ханум рулет на пару", 900, 4,
            "flour:230 pumpkin:380 onion:110 potato_raw:110 sunflower_oil:28")
        dish("qurutob", "Курутоб с творогом", "курутоб фатир", 800, 4,
            "lavash:190 tvorog:230 cucumber:120 tomato:140 onion:80 herbs:15 sunflower_oil:30")
        dish("qutab", "Кутабы с зеленью", "гутаб кутаб азербайджан", 500, 5,
            "flour:200 spinach:250 herbs:70 onion:60 butter:30")
        dish("piti", "Пити с нутом", "пити суп баранина", 1200, 4,
            "lamb:350 chickpeas:180 potato_raw:200 onion:110 tomato:120 prunes:45")
        dish("dovga", "Довга на кефире", "довга зелень холодный суп", 1100, 4,
            "kefir:700 rice:120 egg_raw:50 herbs:80 spinach:100 chickpeas:90")
        dish("kyukyu", "Кюкю с зеленью", "кю кю омлет", 420, 3,
            "egg_raw:255 herbs:90 spinach:100 walnut:30 butter:18")
        dish("khashlama", "Хашлама с говядиной", "хашлама по армянски", 1500, 5,
            "beef_lean:500 potato_raw:420 tomato:330 pepper:200 onion:190 herbs:20")
        dish("jingal", "Женгялов хац", "женгялов ха́ц лепешка с зеленью", 550, 5,
            "flour:230 spinach:280 herbs:120 onion:70 sunflower_oil:25")
        dish("spas", "Спас с пшеничной крупой", "танапур армянский суп", 1200, 4,
            "yogurt:570 bulgur:180 egg_raw:50 flour:20 onion:80 butter:20 herbs:25")
        dish("machanka", "Мачанка со свининой", "мачанка мочанка беларусь", 800, 4,
            "pork_lean:340 bacon:100 onion:110 sour_cream_20:170 flour:30 broth:170")
        dish("kolduny", "Колдуны с фаршем", "драники с мясом беларусь", 900, 4,
            "potato_raw:660 mixed_mince:250 onion:90 egg_raw:50 flour:40 sunflower_oil:45")
        dish("babka", "Картофельная бабка", "бульбяная бабка беларусь", 920, 4,
            "potato_raw:830 onion:120 bacon:125 egg_raw:55 sour_cream_15:90")
        dish("kholodnik", "Холодник со свёклой", "халадник свекольник беларусь", 1200, 4,
            "kefir:640 beet:240 cucumber:180 boiled_egg:110 herbs:30")
        dish("echpochmak", "Эчпочмак с говядиной", "учпочмак өчпочмак треугольник", 750, 6,
            "flour:270 kefir:140 butter:65 beef_lean:220 potato_raw:170 onion:80")
        dish("kystyby", "Кыстыбый с картофелем", "кыстыбай кыстыбый", 650, 5,
            "flour:210 milk:140 mashed_potato:300 butter:38")
        dish("chak", "Чак-чак с мёдом", "чакчак сладость", 500, 10,
            "flour:240 egg_raw:140 honey:145 sunflower_oil:60 sugar:40")
        dish("syrniki_raisins", "Сырники с изюмом", "сырники творожники", 480, 4,
            "tvorog:360 raisins:55 egg_raw:55 flour:55 sugar:18 sunflower_oil:20")
        dish("lazy", "Ленивые вареники с творогом", "галушки", 600, 4,
            "tvorog:360 egg_raw:55 flour:115 sugar:22 butter:20")
        dish("plachinta", "Плацинда с брынзой", "плэчинтэ плацинды молдова", 600, 5,
            "flour:240 brynza:210 egg_raw:55 herbs:30 sunflower_oil:40")
        dish("zeama", "Зама с домашней лапшой", "зэама молдова куриный суп", 1300, 4,
            "chicken_thigh_raw:320 flour:110 egg_raw:50 carrot:120 onion:65 herbs:35")
    }
}
