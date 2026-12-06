package app.porcia.domain.food

import app.porcia.domain.Sex

/** Как читать норму: набрать не меньше, не превышать или просто знать. */
enum class NormKind { AIM, LIMIT, INFO }

/**
 * Норма нутриента для взрослого. [amount] — цель (AIM) или предел (LIMIT); [upper] — верхний безопасный
 * уровень потребления (UL), если он есть и применим к еде.
 */
data class NutrientNorm(
    val nutrient: Nutrient,
    val kind: NormKind,
    val amount: Double?,
    val upper: Double? = null,
    val note: String,
    val sources: String,
)

/** Насколько день (или средний день недели) близок к норме. */
enum class NutrientStatus(val label: String) {
    GOOD("в норме"),
    CLOSE("почти"),
    LOW("мало"),
    OVER("больше нормы"),
    ABOVE_UPPER("выше безопасного предела"),
    NONE(""),
}

/**
 * Нормы EFSA (Европейское агентство по безопасности пищевых продуктов, Dietary Reference Values, 2017–2023)
 * и ВОЗ (соль, калий, насыщенные жиры, сахара). Для взрослых 18+; беременность и кормление не учитываются.
 */
object NutrientNorms {

    /** [energyKcal] — суточный расход: от него EFSA считает B1 и ниацин, ВОЗ — долю насыщенных жиров. */
    fun forPerson(sex: Sex, age: Int, energyKcal: Double): List<NutrientNorm> {
        val male = sex == Sex.MALE
        val mj = energyKcal * 0.004184
        return listOf(
            aim(Nutrient.FIBER, 25.0, "Не меньше 25 г в день: кишечник, сытость, сахар и холестерин крови.", "EFSA, ВОЗ"),
            info(
                Nutrient.SUGARS,
                "Сюда входят и сахара фруктов и молока. ВОЗ ограничивает свободные (добавленные) сахара — " +
                    "меньше 10% калорий, лучше меньше 5%: при ${fmt(energyKcal)} ккал это до ${fmt(energyKcal * 0.1 / 4)} г.",
                "ВОЗ, 2015",
            ),
            limit(
                Nutrient.SAT_FAT,
                energyKcal * 0.10 / 9,
                "Меньше 10% калорий — ${fmt(energyKcal * 0.10 / 9)} г при ${fmt(energyKcal)} ккал. Источник — жирное мясо, " +
                    "сливочное масло, сыр, выпечка.",
                "ВОЗ, 2023",
            ),
            info(Nutrient.MONO_FAT, "Оливковое масло, авокадо, орехи. Отдельной нормы нет — заменяют насыщенные жиры.", "EFSA"),
            info(
                Nutrient.POLY_FAT,
                "6–11% калорий (ВОЗ): ${fmt(energyKcal * 0.06 / 9)}–${fmt(energyKcal * 0.11 / 9)} г. Растительные масла, " +
                    "орехи, семена, жирная рыба — омега-3 и омега-6.",
                "ВОЗ",
            ),
            info(
                Nutrient.CHOLESTEROL,
                "EFSA не задаёт норму: холестерин крови больше зависит от насыщенных жиров, чем от холестерина в еде.",
                "EFSA, 2010",
            ),
            limit(Nutrient.SODIUM, 2000.0, "Меньше 2000 мг натрия = меньше 5 г соли в день: давление и сердце.", "ВОЗ, 2012"),
            aim(Nutrient.POTASSIUM, 3500.0, "Не меньше 3500 мг: вместе с меньшим количеством соли снижает давление.", "ВОЗ, EFSA"),
            aim(Nutrient.CALCIUM, if (age < 25) 1000.0 else 950.0, "Кости и зубы.", "EFSA, 2015", upper = 2500.0),
            aim(Nutrient.MAGNESIUM, if (male) 350.0 else 300.0, "Мышцы, нервы, сон.", "EFSA, 2015"),
            aim(Nutrient.PHOSPHORUS, 550.0, "Кости, энергия клеток. В обычной еде его хватает почти всегда.", "EFSA, 2015"),
            aim(
                Nutrient.IRON,
                if (male || age >= 50) 11.0 else 16.0,
                if (male || age >= 50) "Перенос кислорода." else "Женщинам до менопаузы нужно больше — из-за потерь с менструацией.",
                "EFSA, 2015",
            ),
            aim(Nutrient.ZINC, if (male) 11.7 else 9.3, "Иммунитет, кожа, заживление. Норма — при среднем количестве цельных злаков.", "EFSA, 2014", upper = 25.0),
            aim(Nutrient.COPPER, if (male) 1.6 else 1.3, "Кроветворение, соединительная ткань.", "EFSA, 2015", upper = 5.0),
            aim(Nutrient.MANGANESE, 3.0, "Обмен веществ, кости.", "EFSA, 2013"),
            aim(Nutrient.SELENIUM, 70.0, "Щитовидная железа, защита клеток.", "EFSA, 2014", upper = 255.0),
            aim(Nutrient.VIT_A, if (male) 750.0 else 650.0, "Зрение, кожа, иммунитет.", "EFSA, 2015"),
            aim(
                Nutrient.VIT_D,
                15.0,
                "Из еды его почти всегда мало: основной источник — солнце. Зимой о добавке стоит спросить врача.",
                "EFSA, 2016",
                upper = 100.0,
            ),
            aim(Nutrient.VIT_E, if (male) 13.0 else 11.0, "Защита клеток от окисления.", "EFSA, 2015"),
            aim(Nutrient.VIT_K, 70.0, "Свёртывание крови, кости.", "EFSA, 2017"),
            aim(Nutrient.VIT_C, if (male) 110.0 else 95.0, "Иммунитет, усвоение железа, коллаген.", "EFSA, 2013"),
            aim(Nutrient.B1, maxOf(0.1 * mj, 0.8), "0,1 мг на каждый МДж расхода: превращение углеводов в энергию.", "EFSA, 2016"),
            aim(Nutrient.B2, 1.6, "Энергетический обмен, кожа, зрение.", "EFSA, 2017"),
            aim(Nutrient.B3, maxOf(1.6 * mj, 10.0), "1,6 мг на каждый МДж расхода: энергетический обмен.", "EFSA, 2014"),
            aim(Nutrient.B5, 5.0, "Обмен жиров и углеводов.", "EFSA, 2014"),
            aim(Nutrient.B6, if (male) 1.7 else 1.6, "Обмен белка, нервная система.", "EFSA, 2016"),
            aim(Nutrient.FOLATE, 330.0, "Деление клеток, кроветворение.", "EFSA, 2014"),
            aim(Nutrient.B12, 4.0, "Нервы и кровь. Есть только в продуктах животного происхождения.", "EFSA, 2015"),
            aim(Nutrient.CHOLINE, 400.0, "Печень, обмен жиров, нервная система.", "EFSA, 2016"),
            limit(
                Nutrient.CAFFEINE,
                400.0,
                "До 400 мг в день и до 200 мг за раз безопасно для взрослых; при беременности — до 200 мг в день.",
                "EFSA, 2015",
            ),
            info(Nutrient.ALCOHOL, "ВОЗ: безопасного количества алкоголя нет. 1 г алкоголя — 7 ккал.", "ВОЗ, 2023"),
        )
    }

    /** Оценка суммы за день (или среднего дня) относительно нормы. */
    fun status(norm: NutrientNorm, value: Double): NutrientStatus {
        norm.upper?.let { if (value > it) return NutrientStatus.ABOVE_UPPER }
        val amount = norm.amount ?: return NutrientStatus.NONE
        return when (norm.kind) {
            NormKind.AIM -> when {
                value >= amount * 0.995 -> NutrientStatus.GOOD
                value >= amount * 0.7 -> NutrientStatus.CLOSE
                else -> NutrientStatus.LOW
            }
            NormKind.LIMIT -> if (value > amount * 1.005) NutrientStatus.OVER else NutrientStatus.GOOD
            NormKind.INFO -> NutrientStatus.NONE
        }
    }

    /** Чем добрать нутриент — обычные продукты, без добавок. */
    val sourcesOf: Map<Nutrient, String> = mapOf(
        Nutrient.FIBER to "овощи, бобовые, цельнозерновой хлеб, овсянка, ягоды",
        Nutrient.POTASSIUM to "картофель, фасоль и чечевица, бананы, курага, шпинат",
        Nutrient.CALCIUM to "творог, сыр, кефир, кунжут, брокколи",
        Nutrient.MAGNESIUM to "гречка, орехи, тыквенные семечки, бобовые, какао",
        Nutrient.PHOSPHORUS to "рыба, творог, мясо, бобовые",
        Nutrient.IRON to "говядина, печень, гречка, чечевица; с витамином C усваивается лучше",
        Nutrient.ZINC to "говядина, тыквенные семечки, сыр, гречка, яйца",
        Nutrient.COPPER to "печень, орехи, какао, бобовые",
        Nutrient.MANGANESE to "овсянка, гречка, орехи, чай",
        Nutrient.SELENIUM to "рыба, яйца, бразильский орех, гречка",
        Nutrient.VIT_A to "печень, морковь, тыква, шпинат",
        Nutrient.VIT_D to "жирная рыба — лосось, сельдь, скумбрия; яичный желток",
        Nutrient.VIT_E to "подсолнечное масло, семечки, миндаль",
        Nutrient.VIT_K to "зелень, шпинат, брокколи, капуста",
        Nutrient.VIT_C to "шиповник, болгарский перец, киви, цитрусовые, квашеная капуста",
        Nutrient.B1 to "свинина, гречка, бобовые, цельные злаки",
        Nutrient.B2 to "молочные продукты, яйца, печень, грибы",
        Nutrient.B3 to "курица, рыба, арахис",
        Nutrient.B5 to "печень, яйца, грибы, авокадо",
        Nutrient.B6 to "курица, рыба, бананы, картофель",
        Nutrient.FOLATE to "зелень, бобовые, печень, брокколи",
        Nutrient.B12 to "мясо, рыба, яйца, молочное; при веганском питании — добавка",
        Nutrient.CHOLINE to "яйца, печень, рыба, курица",
    )

    private fun aim(n: Nutrient, amount: Double, note: String, src: String, upper: Double? = null) =
        NutrientNorm(n, NormKind.AIM, amount, upper, note, src)

    private fun limit(n: Nutrient, amount: Double, note: String, src: String) =
        NutrientNorm(n, NormKind.LIMIT, amount, null, note, src)

    private fun info(n: Nutrient, note: String, src: String) = NutrientNorm(n, NormKind.INFO, null, null, note, src)

    private fun fmt(v: Double) = Math.round(v).toString()
}
