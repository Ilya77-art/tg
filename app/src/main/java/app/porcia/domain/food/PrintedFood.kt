package app.porcia.domain.food

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Напечатанное для людей — строка чека, меню или рецепта: отделяем название от цифр, упаковки и
 * брендов и находим блюдо справочника. Всё на телефоне, без интернета.
 */
object PrintedFood {

    /**
     * Слова названия для поиска. Бренд — в кавычках или ЗАГЛАВНЫМИ среди строчных («Молоко ПРОСТОКВАШИНО») —
     * отбрасываем; сокращения чеков раскрываем («Мол.» → молоко, «ЦБ» → цыплёнок).
     */
    fun words(text: String): List<String> {
        val unquoted = QUOTED.replace(text, " ")
        val mixed = unquoted.any { it.isLowerCase() } && unquoted.any { it.isUpperCase() }
        val out = ArrayList<String>()
        for (m in TOKEN.findAll(unquoted)) {
            val raw = m.value
            if (raw.any { it.isDigit() }) continue
            val cut = raw.endsWith('.')
            val bare = raw.trimEnd('.')
            // ЗАГЛАВНЫЕ в строке со строчными — бренд; первое слово строки так не пишут, кроме коротких сокращений.
            if (mixed && bare.length >= 3 && bare.all { !it.isLetter() || it.isUpperCase() } && out.isNotEmpty() && bare.lowercase() !in ABBREVIATIONS) continue
            val w = bare.lowercase().replace('ё', 'е')
            val expanded = ABBREVIATIONS[w] ?: LEMMAS[w]
            when {
                expanded != null -> out += expanded
                w in NOISE -> Unit
                w.length < 2 -> Unit
                // Обрубок без точки короче трёх букв — мусор распознавания.
                w.length < 3 && !cut && w !in SHORT_OK -> Unit
                else -> out += w
            }
        }
        return out.distinct()
    }

    /**
     * Блюдо по названию: целиком; потом до «с» («Салат Цезарь с курицей» → «салат цезарь»);
     * потом наборы слов покороче — сначала с первым словом (в чеках и меню главное слово идёт первым).
     */
    fun match(text: String, catalog: FoodCatalog, raw: Boolean = false, maxWords: Int = 5): CatalogFood? {
        // «Молоко 3,2%» — из найденных берём то, где та же жирность.
        val percent = PERCENT.find(text)?.groupValues?.get(1)?.replace('.', ',')
        val search = { words: List<String> -> search(words, catalog, raw, percent) }
        val words = words(text).take(maxWords + 1)
        if (words.isEmpty()) return null
        val content = words.filter { it !in JOINTS }.take(maxWords)
        if (content.isEmpty()) return null
        search(content)?.let { return it }
        val joint = words.indexOfFirst { it in JOINTS }
        val core = if (joint > 0) words.subList(0, joint).filter { it !in JOINTS } else content
        if (joint > 0 && core.size < content.size) search(core)?.let { return it }
        for (k in core.size - 1 downTo 1) {
            val found = combinations(core, k)
                .filter { k > 1 || it[0].length >= 3 }
                .sortedWith(
                    compareByDescending<List<String>> { it.first() == core.first() }
                        .thenByDescending { it.last() == core.last() }
                        .thenByDescending { c -> c.sumOf { it.length } },
                )
                .firstNotNullOfOrNull { search(it) }
            if (found != null) return found
        }
        return null
    }

    /**
     * [raw] — покупка или ингредиент: нужен продукт как есть, а не готовое блюдо. «Гречка» в рецепте — крупа,
     * «Огурцы» в чеке — свежие, а не тушёные; готовое берём, только если его и назвали.
     */
    private fun search(words: List<String>, catalog: FoodCatalog, raw: Boolean, percent: String? = null): CatalogFood? {
        val query = words.joinToString(" ") { VoiceMeal.base(it) }
        if (!raw && percent == null) return catalog.search(query, limit = 1).firstOrNull()
        val hits = catalog.search(query, limit = 12)
        if (percent != null) hits.firstOrNull { it.name.replace('.', ',').contains("$percent%") }?.let { return it }
        val top = hits.firstOrNull() ?: return null
        if (!raw) return top
        if (!cooked(top.name) || words.any { w -> COOKED.any { w.startsWith(it) } }) return top
        return hits.firstOrNull { !cooked(it.name) && RAW.containsMatchIn(it.name.lowercase()) }
            ?: hits.firstOrNull { !cooked(it.name) }
            ?: top
    }

    private fun cooked(name: String): Boolean {
        val n = name.lowercase().replace('ё', 'е')
        return COOKED.any { n.contains(it) }
    }

    private val COOKED = listOf(
        "отварн", "варен", "тушен", "жарен", "запечен", "печен", "консерв", "маринов", "солен", "слад", "приправ",
        "каша", "суп", "салат", "пюре", "котлет", "блин", "торт", "пирог", "с жиром", "в кляре", "в панировке",
    )
    private val RAW = Regex("(^|[^\\p{L}])(сыр(ой|ая|ое|ые)|свеж\\p{L}*|крупа|сухой|сухая|сухие)([^\\p{L}]|$)")

    private fun <T> combinations(list: List<T>, k: Int): List<List<T>> {
        if (k == 0) return listOf(emptyList())
        if (list.size < k) return emptyList()
        val head = list.first()
        val tail = list.drop(1)
        return combinations(tail, k - 1).map { listOf(head) + it } + combinations(tail, k)
    }

    private val PERCENT = Regex("(\\d+(?:[.,]\\d+)?)\\s*%")
    private val TOKEN = Regex("\\p{L}+(?:-\\p{L}+)*\\.?|\\d+(?:[.,]\\d+)?%?")
    private val QUOTED = Regex("[«\"“„][^»\"”“]{1,40}[»\"”]")

    private val JOINTS = setOf("с", "со", "и", "в", "на", "под", "из", "по")

    private val SHORT_OK = setOf("чай")

    /** Упаковка, обработка и прочее, что в названии чека не про еду. */
    private val NOISE = setOf(
        "паст", "пастер", "пастериз", "пастеризованное", "пастеризованный", "ультрапаст", "ультрапастеризованное",
        "стерил", "стерилизованное", "вес", "весов", "весовой", "весовые", "весовая", "фас", "фасов", "фасованный",
        "пэт", "уп", "упак", "шт", "кг", "гр", "мл", "пл", "бут", "бутылка", "пак", "пакет", "м/у", "мду", "мдж", "жирн",
        "отборн", "отборное", "охл", "охлажд", "охлажденный", "охлажденная", "зам", "замор", "замороженный", "св", "свеж",
        "т/п", "ж/б", "тетра", "пачка", "банка", "ст/б", "п/э", "в/у", "в/с", "кат", "сорт", "высш", "гост", "ту",
        "кор", "короб", "лоток", "подложка", "пл/б", "дой-пак", "дойпак", "акция", "новинка", "россия",
    )

    /** Родительный падеж частых ингредиентов рецептов: «200 г муки», «щепотка соли». */
    private val LEMMAS = mapOf(
        "соли" to "соль", "муки" to "мука", "сахара" to "сахар", "масла" to "масло", "яиц" to "яйцо", "яйца" to "яйцо",
        "чеснока" to "чеснок", "лука" to "лук", "гречки" to "гречка", "молока" to "молоко", "воды" to "вода",
        "сливок" to "сливки", "сметаны" to "сметана", "перца" to "перец", "сыра" to "сыр", "моркови" to "морковь",
        "морковки" to "морковь", "картофеля" to "картофель", "картошки" to "картофель", "риса" to "рис", "фарша" to "фарш",
        "творога" to "творог", "томатов" to "томаты", "помидоров" to "помидоры", "огурцов" to "огурцы", "кефира" to "кефир",
        "меда" to "мед", "орехов" to "орехи", "грибов" to "грибы", "шампиньонов" to "шампиньоны", "овсянки" to "овсянка",
        "хлопьев" to "хлопья", "укропа" to "укроп", "петрушки" to "петрушка", "зелени" to "зелень", "лимона" to "лимон",
        "уксуса" to "уксус", "крахмала" to "крахмал", "разрыхлителя" to "разрыхлитель", "соды" to "сода", "дрожжей" to "дрожжи",
        "филе" to "филе", "говядины" to "говядина", "свинины" to "свинина", "курицы" to "курица", "капусты" to "капуста",
        "свеклы" to "свекла", "фасоли" to "фасоль", "кукурузы" to "кукуруза", "шоколада" to "шоколад", "какао" to "какао",
        "ванилина" to "ванилин", "корицы" to "корица", "бананов" to "бананы", "яблок" to "яблоки", "ягод" to "ягоды",
    )

    /** Сокращения кассовых чеков. */
    private val ABBREVIATIONS = mapOf(
        "мол" to "молоко", "молоч" to "молочный", "кеф" to "кефир", "йог" to "йогурт", "йогур" to "йогурт",
        "твор" to "творог", "тв" to "творог", "смет" to "сметана", "сл" to "сливочное", "слив" to "сливочное",
        "цб" to "курица", "цыпл" to "курица", "груд" to "грудка", "кур" to "курица", "гов" to "говядина", "свин" to "свинина",
        "колб" to "колбаса", "сос" to "сосиски", "сард" to "сардельки", "ветч" to "ветчина",
        "карт" to "картофель", "морк" to "морковь", "огур" to "огурцы", "пом" to "помидоры", "томат" to "помидоры",
        "ябл" to "яблоки", "бан" to "бананы", "апельс" to "апельсины", "мандар" to "мандарины",
        "хл" to "хлеб", "бат" to "батон", "печ" to "печенье", "конф" to "конфеты", "шок" to "шоколад",
        "мак" to "макароны", "макар" to "макароны", "греч" to "гречка", "гречн" to "гречка", "пельм" to "пельмени",
        "майон" to "майонез", "раст" to "растительное", "подс" to "подсолнечное", "сах" to "сахар",
        "мин" to "минеральная", "газ" to "газированная", "нап" to "напиток", "напит" to "напиток",
    )
}

/** Кассовый чек: QR-код ФНС и строки покупок со снимка. */
object ReceiptText {

    /** Из QR чека: дата, сумма и номера фискального документа. Списка покупок в QR нет. */
    data class Qr(val time: LocalDateTime?, val sum: Double?, val fn: String, val fd: String?, val fp: String?)

    /** Покупка: как напечатано, чистое название и сколько штук. */
    data class Item(val text: String, val name: String, val count: Int)

    /** «t=20261210T1530&s=1234.50&fn=…&i=…&fp=…&n=1» — QR, который печатают на каждом чеке в России. */
    fun parseQr(raw: String?): Qr? {
        if (raw.isNullOrBlank()) return null
        val params = raw.trim().split('&').mapNotNull { p ->
            val kv = p.split('=', limit = 2)
            if (kv.size == 2) kv[0].trim().lowercase() to kv[1].trim() else null
        }.toMap()
        val fn = params["fn"]?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return null
        if (params["t"] == null && params["s"] == null) return null
        return Qr(params["t"]?.let(::time), params["s"]?.replace(',', '.')?.toDoubleOrNull(), fn, params["i"], params["fp"])
    }

    private fun time(t: String): LocalDateTime? {
        val digits = t.replace("T", "").replace("t", "")
        val pattern = when (digits.length) {
            12 -> "yyyyMMddHHmm"
            14 -> "yyyyMMddHHmmss"
            else -> return null
        }
        return runCatching { LocalDateTime.parse(digits, DateTimeFormatter.ofPattern(pattern)) }.getOrNull()
    }

    /**
     * Покупки из строк чека: служебное (ИТОГ, НДС, кассир, ФН…) и строки с одними цифрами отбрасываем,
     * «2 x 45,00» под названием — это две штуки.
     */
    fun items(lines: List<String>): List<Item> {
        val out = ArrayList<Item>()
        var lastWasItem = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (isService(line)) {
                lastWasItem = false
                continue
            }
            val qty = QUANTITY_ONLY.find(line)?.takeIf { letters(line) < 3 }
            if (qty != null) {
                val n = qty.groupValues[1].replace(',', '.').toDoubleOrNull()
                if (lastWasItem && n != null && n >= 2 && n == Math.floor(n) && n < 100) {
                    out[out.lastIndex] = out.last().copy(count = n.toInt())
                }
                lastWasItem = false
                continue
            }
            var name = line
            var count = 1
            INLINE_QUANTITY.find(name)?.let { m ->
                val n = m.groupValues[1].replace(',', '.').toDoubleOrNull()
                if (n != null && n >= 2 && n == Math.floor(n) && n < 100) count = n.toInt()
                name = name.removeRange(m.range)
            }
            name = LEADING.replace(name, "")
            name = CODES.replace(name, " ")
            repeat(2) { name = TRAILING_PRICE.replace(name, "") }
            name = name.replace(Regex("\\s{2,}"), " ").trim(' ', '.', '-', '–', '=', '*', ':')
            if (letters(name) < 3 || PrintedFood.words(name).isEmpty()) {
                lastWasItem = false
                continue
            }
            out += Item(line, name, count)
            lastWasItem = true
        }
        // Одна и та же покупка дважды — одна строка с суммой штук.
        return out.groupBy { it.name.lowercase() }.map { (_, same) -> same.first().copy(count = same.sumOf { it.count }.coerceAtMost(99)) }
    }

    private fun letters(s: String) = s.count { it.isLetter() }

    private fun isService(line: String): Boolean {
        val l = line.lowercase().replace('ё', 'е')
        return SERVICE.containsMatchIn(l) || l.contains("http") || l.contains("www")
    }

    private val SERVICE = Regex(
        "(^|[^\\p{L}])(итог\\p{L}*|всего|сумм\\p{L}*|ндс|налог\\p{L}*|наличн\\p{L}*|безналичн\\p{L}*|электронн\\p{L}*|" +
            "карт(а|ой|ы|у)|сдача|кассир\\p{L}*|касса|смена|чек\\p{L}*|инн|кпп|фн|фд|фп|фпд|офд|ккт|рн|зн|сно|осн|усн|" +
            "приход\\p{L}*|возврат\\p{L}*|спасибо|покупк\\p{L}*|адрес\\p{L}*|сайт\\p{L}*|телефон\\p{L}*|тел|скидк\\p{L}*|" +
            "бонус\\p{L}*|балл\\p{L}*|магазин\\p{L}*|ооо|ип|ао|зао|пао|оплат\\p{L}*|получено|расчет\\p{L}*|призн\\p{L}*|" +
            "предмет\\p{L}*|способ\\p{L}*|товар|кол-во|количество|цена|стоимость|дата|время|подпись|почта|e-mail|email|" +
            "номер|лояльност\\p{L}*|код|qr|касс\\p{L}*|пятерочка|магнит|перекресток|ашан|лента|дикси|вкусвилл|спар|" +
            "кассовый|фискальн\\p{L}*|сформирован\\p{L}*|документ\\p{L}*|режим\\p{L}*|место|автомат\\p{L}*)([^\\p{L}]|$)",
    )

    /** Строка «2 x 45,00 = 90,00» или «0,856 кг * 99,90». */
    private val QUANTITY_ONLY = Regex("^\\s*(\\d+(?:[.,]\\d+)?)\\s*(?:шт\\.?|кг\\.?|ед\\.?)?\\s*[xхX×*]\\s*\\d")
    private val INLINE_QUANTITY = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:шт\\.?|кг\\.?|ед\\.?)?\\s*[xхX×*]\\s*\\d+(?:[.,]\\d{1,2})?(?:\\s*=\\s*\\d+(?:[.,]\\d{1,2})?)?")
    private val LEADING = Regex("^\\s*(?:\\d{1,3}\\s*[.)]\\s+|[*#№]+\\s*\\d*\\s*)")
    private val CODES = Regex("\\b\\d{6,}\\b")
    private val TRAILING_PRICE = Regex("[=*]?\\s*\\d+[.,]\\d{2}\\s*(?:руб\\.?|р\\.?|₽)?\\s*[*=]?\\s*$")
}

/** Меню кафе: блюдо, выход в граммах и цена со снимка. */
object MenuText {

    data class Dish(val name: String, val grams: Double?, val price: Double?)

    /** Оценка блюда меню: что нашли в справочнике и сколько это на порцию. */
    data class Estimate(
        val dish: Dish,
        val food: CatalogFood?,
        val grams: Double,
        val kcal: Double,
        val protein: Double,
        val fat: Double,
        val carbs: Double,
        val light: Boolean,
    )

    /**
     * Блюда из строк меню. Заголовки разделов («САЛАТЫ»), описания со строчной буквы и перечисления
     * через запятую пропускаем; цена или выход отдельной строкой цепляются к блюду выше.
     */
    fun dishes(lines: List<String>): List<Dish> {
        val out = ArrayList<Dish>()
        for (raw in lines) {
            val line = raw.trim().trim('.', '…', '·', '-', '–', '—', ' ')
            if (line.isEmpty()) continue
            val grams = gramsOf(line)
            val noGrams = GRAMS.replace(line, " ")
            val price = PRICE.find(noGrams)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it >= 30 }
            val name = PRICE.replace(noGrams, " ")
                .replace(Regex("[.·…_]{2,}"), " ")
                .replace(Regex("\\d+"), " ")
                .replace(Regex("\\s{2,}"), " ")
                .trim(' ', '.', '-', '–', '—', ',', '/', ':', '·')
            val letters = name.count { it.isLetter() }
            if (letters < 3) {
                // Цена или выход в своей колонке — к предыдущему блюду.
                val last = out.lastOrNull() ?: continue
                out[out.lastIndex] = last.copy(grams = last.grams ?: grams, price = last.price ?: price)
                continue
            }
            if ((grams == null && price == null && isHeader(name)) || isDescription(name) || isService(name)) continue
            out += Dish(name, grams, price)
        }
        return out.distinctBy { it.name.lowercase() }
    }

    /** КБЖУ блюд меню по справочнику; выход — из меню, а нет его — типичная порция. */
    fun estimate(dishes: List<Dish>, catalog: FoodCatalog): List<Estimate> = dishes.map { d ->
        val food = PrintedFood.match(d.name, catalog)
        val grams = d.grams ?: food?.portionGrams ?: 0.0
        val kcal = food?.kcal(grams) ?: 0.0
        val fat = food?.fat(grams) ?: 0.0
        Estimate(
            dish = d,
            food = food,
            grams = grams,
            kcal = kcal,
            protein = food?.protein(grams) ?: 0.0,
            fat = fat,
            carbs = food?.carbs(grams) ?: 0.0,
            light = food != null && kcal > 0 && (kcal <= LIGHT_ANY || (kcal <= LIGHT_KCAL && fat * 9 <= kcal * 0.45)),
        )
    }

    /** «Лёгкое»: до 300 ккал за порцию — любое, до 450 — если из жира не больше 45% калорий. */
    const val LIGHT_ANY = 300.0
    const val LIGHT_KCAL = 450.0

    /** «250 г», «250/30 г», «0,3 л», «300 мл»: выход порции в граммах. */
    fun gramsOf(line: String): Double? {
        val m = GRAMS.find(line) ?: return null
        val unit = m.groupValues[2].lowercase()
        val parts = m.groupValues[1].split('/').mapNotNull { it.trim().replace(',', '.').toDoubleOrNull() }
        if (parts.isEmpty()) return null
        val total = parts.sum()
        val g = if (unit.startsWith("л")) total * 1000 else if (unit.startsWith("кг")) total * 1000 else total
        return g.takeIf { it in 5.0..2500.0 }
    }

    private fun isHeader(name: String): Boolean {
        val letters = name.filter { it.isLetter() }
        val words = name.split(' ').filter { it.isNotBlank() }
        return (letters.all { it.isUpperCase() } && words.size <= 2 && name.lowercase().replace('ё', 'е') in HEADERS) ||
            name.lowercase().replace('ё', 'е') in HEADERS
    }

    private fun isDescription(name: String): Boolean =
        name.first().isLowerCase() || name.startsWith("(") || name.count { it == ',' } >= 2

    private fun isService(name: String): Boolean {
        val l = name.lowercase()
        return SERVICE.any { l.contains(it) }
    }

    private val GRAMS = Regex("(\\d+(?:[.,]\\d+)?(?:\\s*/\\s*\\d+(?:[.,]\\d+)?)*)\\s*(гр|г|грамм|мл|л|кг)(?![\\p{L}])\\.?", RegexOption.IGNORE_CASE)
    private val PRICE = Regex("(\\d{2,5}(?:[.,]\\d{2})?)\\s*(?:₽|р\\.?|руб\\.?|rub)?\\s*$", RegexOption.IGNORE_CASE)

    private val HEADERS = setOf(
        "меню", "салаты", "закуски", "холодные закуски", "горячие закуски", "супы", "горячее", "горячие блюда", "основные блюда",
        "гарниры", "десерты", "напитки", "горячие напитки", "холодные напитки", "соусы", "завтраки", "пицца", "паста",
        "бургеры", "роллы", "суши", "детское меню", "выпечка", "кофе", "чай", "бар", "алкоголь", "вино", "пиво", "лимонады",
        "сезонное меню", "бизнес-ланч", "блюда на мангале", "хлеб", "сэндвичи", "боулы",
    )

    private val SERVICE = listOf("обслуживан", "чаевые", "wi-fi", "wifi", "www", "http", "телефон", "бронир", "доставк", "цены указаны", "время работы")
}

/** Строки снимка в порядке чтения: что стоит на одной высоте (название слева, цена справа) — одна строка. */
object PrintedRows {
    fun rows(lines: List<OcrLine>): List<String> {
        if (lines.isEmpty()) return emptyList()
        val heights = lines.map { it.quad.height }.sorted()
        val typical = heights[heights.size / 2].coerceAtLeast(1f)
        val rows = ArrayList<MutableList<OcrLine>>()
        for (line in lines.sortedBy { it.quad.centerY }) {
            val row = rows.lastOrNull()
            val center = row?.map { it.quad.centerY }?.average()?.toFloat()
            if (row != null && center != null && kotlin.math.abs(line.quad.centerY - center) < typical * 0.6f) row += line else rows += mutableListOf(line)
        }
        return rows.map { row -> row.sortedBy { it.quad.left }.joinToString("  ") { it.text.trim() } }.filter { it.isNotBlank() }
    }
}
