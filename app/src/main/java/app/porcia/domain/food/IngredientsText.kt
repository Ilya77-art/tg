package app.porcia.domain.food

import kotlin.math.max
import kotlin.math.min

/** Прочитанная строка снимка: текст и где она на снимке. */
data class OcrLine(val text: String, val quad: Quad)

/** Найденный на снимке состав. [traces] — «может содержать следы…»; [headerFound] — нашли слово «Состав». */
data class IngredientsFound(val ingredients: String, val traces: String?, val headerFound: Boolean) {
    /** Состав для анализа: текст, аллергены из текста и следов. */
    fun composition(): ProductComposition = ProductComposition(
        ingredients = ingredients,
        allergens = Allergens.find(ingredients),
        traces = traces?.let(Allergens::find).orEmpty(),
    )
}

/**
 * Где на снимке состав. Ищем слово «Состав» (или «Ингредиенты»), берём строки той же колонки под ним
 * и заканчиваем на «Пищевая ценность», «Срок годности», «Хранить», «Изготовитель» и т. п. или на
 * пустом промежутке между абзацами. Перенос по слогам («сах-/ар») склеиваем.
 * Если слова «Состав» нет (сняли только сам список), берём весь текст снимка, если он похож на список.
 */
object IngredientsText {

    private val WORD = Regex("\\p{L}+")
    private val AFTER_HEADER = Regex("^\\s*(продукта|изделия)?\\s*[:.\\-–]?\\s*", RegexOption.IGNORE_CASE)
    private val HEADER_SKELETONS = listOf("состав" to 1, "ингредиенты" to 2, "ингридиенты" to 2)
        .map { (w, d) -> LabelParser.skeleton(w) to d }

    /**
     * Заголовок «Состав» в строке — по очертаниям букв, с допуском на ошибку: так он находится и в
     * латинице ML Kit («COCTAB»), и в неточно прочитанном русском («Сосгав»). Возвращает, где кончается
     * заголовок (с двоеточием), или null.
     */
    fun header(text: String): Int? {
        for (m in WORD.findAll(text)) {
            if (m.value.length !in 5..12) continue
            val sk = LabelParser.skeleton(m.value.lowercase())
            if (HEADER_SKELETONS.any { (h, d) -> IngredientLexicon.distance(sk, h, d) <= d }) {
                val tail = AFTER_HEADER.find(text.substring(m.range.last + 1))
                return m.range.last + 1 + (tail?.value?.length ?: 0)
            }
        }
        return null
    }

    fun looksLikeHeader(text: String): Boolean = header(text) != null
    private val END = Regex(
        "(?<!\\p{L})(пищевая\\s+(и\\s+энергетическая\\s+)?ценность|энергетическая\\s+(и\\s+пищевая\\s+)?ценность|" +
            "срок(и)?\\s+годност|годен\\s+до|хранить|услови[яе]\\s+хранени|изготовитель|производитель|импортер|" +
            "масса\\s+нетто|нетто|дата\\s+(изготовления|производства|упаковки)|упаковано|изготовлено|" +
            "(гост|ту|сто)\\s*[рp]?\\s*\\d|сделано\\s+в|страна\\s+(происхождения|изготовления)|адрес|" +
            "(в|на)\\s+100\\s*(г|мл)|рекомендуемая\\s+суточная)",
        RegexOption.IGNORE_CASE,
    )
    // «Может содержать» отрезаем, а «следы арахиса» оставляем как есть — так и показываем.
    private val TRACES = Regex(
        "(?<!\\p{L})(продукт\\s+)?(может\\s+содержать|содержит(?=\\s+следы)|возможно\\s+(наличие|присутствие)|" +
            "допускается\\s+(наличие|присутствие))\\s*:?\\s*",
        RegexOption.IGNORE_CASE,
    )

    fun extract(lines: List<OcrLine>, lexicon: IngredientLexicon? = null): IngredientsFound? {
        val clean = lines.filter { it.text.isNotBlank() }
        if (clean.isEmpty()) return null
        val header = clean.filter { looksLikeHeader(it.text) }.minByOrNull { it.quad.top }
        val picked = if (header != null) below(clean, header) else rows(clean)
        var text = join(picked.map { it.text }, lexicon)
        if (header != null) text = text.substring(header(text) ?: 0)
        END.find(text)?.let { text = text.substring(0, it.range.first) }
        var traces: String? = null
        TRACES.find(text)?.let { m ->
            traces = text.substring(m.range.last + 1).trim().trimEnd('.', ',', ';', ' ').ifBlank { null }
            text = text.substring(0, m.range.first)
        }
        text = OcrCleanup.tidy(text).trim(' ', ',', ';', ':', '-').trimEnd('.').trim()
        if (text.length < 3) return null
        // Без заголовка — только если похоже на перечень: несколько запятых.
        if (header == null && text.count { it == ',' } < 2) return null
        return IngredientsFound(text.replaceFirstChar { it.uppercase() } + ".", traces, header != null)
    }

    /** Состав, введённый или исправленный в форме: отделяем «Может содержать: …». */
    fun typed(text: String): IngredientsFound? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val m = TRACES.find(t) ?: return IngredientsFound(t, null, false)
        val traces = t.substring(m.range.last + 1).trim().trimEnd('.', ',', ';', ' ').ifBlank { null }
        return IngredientsFound(t.substring(0, m.range.first).trim().trimEnd(',', ';', ' '), traces, false)
    }

    /** Строки колонки, в которой стоит заголовок, сверху вниз, до пустого промежутка (не больше [max]). */
    fun below(lines: List<OcrLine>, header: OcrLine, max: Int = Int.MAX_VALUE): List<OcrLine> {
        val typical = lines.map { it.quad.height }.sorted()[lines.size / 2].coerceAtLeast(1f)
        var left = header.quad.left
        var right = header.quad.right
        val below = lines.filter { it !== header && it.quad.centerY > header.quad.centerY + typical * 0.4f }
            .sortedBy { it.quad.top }
        val out = mutableListOf(header)
        var bottom = header.quad.bottom
        for (line in below) {
            val overlap = min(right, line.quad.right) - max(left, line.quad.left)
            if (overlap < 0.5f * min(right - left, line.quad.right - line.quad.left)) continue
            if (line.quad.top - bottom > typical * 1.6f) break
            if (out.size >= max) break
            out += line
            bottom = max(bottom, line.quad.bottom)
            left = min(left, line.quad.left)
            right = max(right, line.quad.right)
            if (END.containsMatchIn(line.text)) break
        }
        // Строки на одной высоте (колонку разрезало на куски) — слева направо.
        return rows(out)
    }

    private fun rows(lines: List<OcrLine>): List<OcrLine> {
        val typical = lines.map { it.quad.height }.sorted()[lines.size / 2].coerceAtLeast(1f)
        val sorted = lines.sortedBy { it.quad.centerY }
        val rows = ArrayList<MutableList<OcrLine>>()
        for (l in sorted) {
            val row = rows.lastOrNull()
            if (row != null && kotlin.math.abs(row.last().quad.centerY - l.quad.centerY) < typical * 0.5f) row += l else rows += mutableListOf(l)
        }
        return rows.flatMap { r -> r.sortedBy { it.quad.left } }
    }

    /** Склеить строки; перенос «сах-» + «ар» — в одно слово, «Клубника-» + «Маракуйя» — через дефис. */
    fun join(lines: List<String>, lexicon: IngredientLexicon? = null): String {
        val out = StringBuilder()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (out.isEmpty()) {
                out.append(line)
                continue
            }
            val endsWithHyphen = out.last() in "-‐‑–" && out.length > 1 && out[out.length - 2].isLetter()
            if (endsWithHyphen && line.first().isLetter()) {
                val prefix = out.substring(0, out.length - 1).takeLastWhile { it.isLetter() }
                val suffix = line.takeWhile { it.isLetter() }
                val whole = prefix + suffix
                val keepHyphen = when {
                    lexicon != null && whole in lexicon -> false
                    lexicon != null && "$prefix-$suffix" in lexicon -> true
                    else -> line.first().isUpperCase()
                }
                if (!keepHyphen) out.setLength(out.length - 1)
                out.append(line)
            } else {
                out.append(' ').append(line)
            }
        }
        return out.toString()
    }
}

/**
 * Аллергены ЕС и ТР ТС 022 по тексту состава (корни русских слов). Метки — как в Open Food Facts.
 * Растительное «молоко» (кокосовое, соевое, овсяное, миндальное, рисовое) молоком не считаем.
 */
object Allergens {
    private val PLANT_MILK = Regex("(кокосов|миндальн|соев|овсян|рисов|ореховн)\\p{L}*\\s+(молок|сливк|напит)\\p{L}*", RegexOption.IGNORE_CASE)
    private val ROOTS: List<Pair<String, Regex>> = listOf(
        "en:milk" to "молок|молоч|сливк|сливоч|сыр(?![ьо])|творож|творог|сметан|кефир|йогурт|лактоз|казеин|сыворот|ряженк|пахт|сгущ",
        "en:gluten" to "пшениц|пшеничн|ржан|рожь|ржи(?!\\p{L})|ячмен|ячнев|овес|овса|овсян|полб|спельт|глютен|клейковин|солод|манн(ая|ой|ую)|булгур|кускус|тритикал",
        "en:eggs" to "яйц|яиц|яичн|меланж",
        "en:nuts" to "фундук|лесн(ой|ых|ые)\\s+орех|грецк|миндал|кешью|фисташ|пекан|макадами|бразильск(ий|ого|ие)\\s+орех|кедров(ый|ые|ых)\\s+орех",
        "en:peanuts" to "арахис",
        "en:soybeans" to "соя|сои|сою|соев",
        "en:sesame-seeds" to "кунжут|сезам|тахин",
        "en:mustard" to "горчиц|горчичн",
        "en:celery" to "сельдере",
        "en:fish" to "рыб|лосос|тунц|тунец|треск|анчоус|сельд|скумбри|форел|минта|горбуш|сёмг|семг|кет[аы]|сардин|хек",
        "en:crustaceans" to "креветк|краб|лобстер|омар|лангуст",
        "en:molluscs" to "кальмар|миди|устриц|осьминог|гребешк|моллюск",
        "en:lupin" to "люпин",
        "en:sulphur-dioxide-and-sulphites" to "сульфит|диоксид\\s+серы|сернист|пиросульфит|метабисульфит|e22[0-8](?!\\d)",
    ).map { (tag, roots) -> tag to Regex("(?<!\\p{L})($roots)", RegexOption.IGNORE_CASE) }

    fun find(text: String): List<String> {
        val t = PLANT_MILK.replace(text.replace('ё', 'е'), " ")
        return ROOTS.filter { (_, re) -> re.containsMatchIn(t) }.map { it.first }
    }
}
