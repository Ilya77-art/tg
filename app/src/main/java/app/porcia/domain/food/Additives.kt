package app.porcia.domain.food

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Насколько добавка может навредить: шкала справочника, 0–3. */
enum class AdditiveRisk(val title: String, val explanation: String) {
    SAFE("Без особых отметок", "Справочник не содержит специальных предупреждений."),
    LOW("Низкий балл", "У этой добавки небольшой вес в оценке состава."),
    MODERATE("Есть особенности", "Обратите внимание на условия применения и количество."),
    HIGH("Обратите внимание", "У этой добавки высокий балл по шкале приложения. Фактическое воздействие зависит от дозы."),
    UNRATED("Без оценки", "Известна технологическая функция. Данных для оценки по шкале приложения нет."),
}

/** Особые свойства добавки: короткая метка и пояснение. */
enum class AdditiveTag(val key: String, val badge: String, val note: String) {
    KIDS("kids", "Дети", "Может влиять на активность и внимание у детей (исследование Саутгемптонского университета, 2007); в ЕС такие продукты маркируют предупреждением."),
    ASTHMA("asthma", "Астма", "У чувствительных людей может вызывать приступы астмы и аллергоподобные реакции."),
    PKU("pku", "ФКУ", "Источник фенилаланина: нельзя при фенилкетонурии."),
    LAXATIVE("laxative", "Слабит", "В больших количествах оказывает слабительное действие."),
    SWEETENER("sweetener", "Подсластитель", "ВОЗ (2023) не рекомендует подсластители для снижения веса: долгосрочной пользы нет, возможен рост риска диабета 2 типа и болезней сердца."),
    IARC_2B("iarc2b", "Возможный канцероген", "Международное агентство по изучению рака (МАИР) относит вещество к возможным канцерогенам — группа 2B."),
    NITRO("nitro", "Нитриты", "Образует нитрозамины; переработанное мясо с нитритами МАИР считает доказанным канцерогеном (группа 1)."),
    BANNED_EU("banned_eu", "Запрещена в ЕС", "В Евросоюзе как пищевая добавка запрещена."),
    NOT_EU("not_eu", "Не разрешена в ЕС", "Не входит в список разрешённых в Евросоюзе добавок."),
    BANNED_US("banned_us", "Запрещена в США", "В США в пищевых продуктах не разрешена."),
    ALUMINIUM("aluminium", "Алюминий", "Содержит алюминий: по оценке EFSA, часть людей получает его больше допустимого."),
    PHOSPHATE("phosphate", "Фосфаты", "Избыток фосфатов из добавок связан с нагрузкой на почки и сосуды."),
    MICROBIOME("microbiome", "Микрофлора", "В исследованиях влияет на микрофлору и защитный слой кишечника."),
    GOUT("gout", "Подагра", "Источник пуринов: при подагре лучше ограничить."),
    ALLERGY("allergy", "Аллергия", "Возможны аллергические реакции."),
    EMULSIFIER_CVD("emulsifier_cvd", "Сердце", "В наблюдении NutriNet-Santé (BMJ, 2023) потребление этого эмульгатора связано с более высоким риском болезней сердца и сосудов."),
    ENDOCRINE("endocrine", "Гормоны", "Подозревается гормоноподобное действие."),
    ;

    companion object {
        private val byKey = entries.associateBy { it.key }
        fun forKey(key: String): AdditiveTag? = byKey[key]
    }
}

/** Оценка EFSA: год переоценки, риск превысить допустимую дозу, кто её превышает, сама доза (мг на кг веса). */
@Serializable
data class EfsaInfo(
    val year: Int? = null,
    val risk: String? = null,
    val meanOver: List<String> = emptyList(),
    val p95Over: List<String> = emptyList(),
    val adi: String? = null,
) {
    val riskTitle: String?
        get() = when (risk) {
            "high" -> "высокий"
            "moderate" -> "умеренный"
            "no" -> "нет"
            else -> null
        }

    companion object {
        /** Группы людей из оценок EFSA — по-русски, в родительном падеже («у детей»). */
        fun group(g: String): String? = when (g) {
            "adults" -> "взрослых"
            "elderly" -> "пожилых"
            "adolescents" -> "подростков"
            "children" -> "детей"
            "toddlers" -> "малышей 1–3 лет"
            "infants" -> "младенцев"
            else -> null
        }
    }
}

/**
 * Пищевая добавка из справочника (assets/additives.json, сборка — tools/additives).
 * [level] — [AdditiveRisk] (0–3); [names] — названия для поиска в тексте состава (в нижнем регистре);
 * [from] — описание взято у «родительской» добавки (E322 для E322(i)).
 */
@Serializable
data class Additive(
    val code: String,
    val name: String,
    val level: Int,
    val functions: List<String> = emptyList(),
    val names: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val summary: String? = null,
    val from: String? = null,
    val efsa: EfsaInfo? = null,
    val vegan: String? = null,
    val vegetarian: String? = null,
    val palm: String? = null,
) {
    @kotlinx.serialization.Transient
    val key: String = AdditiveBook.key(code)
    val risk: AdditiveRisk get() = if (level in 0..3) AdditiveRisk.entries[level] else AdditiveRisk.UNRATED
    val tagList: List<AdditiveTag> get() = tags.mapNotNull(AdditiveTag::forKey)
    val isSweetener: Boolean get() = "Подсластитель" in functions || AdditiveTag.SWEETENER.key in tags

    /** Подсластитель без калорий (не сахарный спирт): для Nutri-Score напитков и рекомендации ВОЗ. */
    val isNonNutritiveSweetener: Boolean get() = AdditiveTag.SWEETENER.key in tags
}

@Serializable
private data class AdditiveFile(val version: Int, val additives: List<Additive>)

/** Справочник добавок: поиск по коду (в любом написании) и в тексте состава. */
class AdditiveBook(val all: List<Additive>) {

    private val byKey = all.associateBy { it.key }
    /** Названия для поиска в составе — в том же виде, что и текст ([normalizeText]), от длинных к коротким. */
    private val namesByLength: List<Pair<String, Additive>> = all
        .flatMap { a -> a.names.map { normalizeText(it) to a } }
        .distinctBy { it.first }
        .sortedByDescending { it.first.length }

    /** «en:e250», «E250», «Е-250» (кириллица), «e322i», «E 160 a», «E100(i)». */
    fun find(code: String): Additive? {
        return byKey[key(code)]
    }

    /** Не заменяем неизвестный буквенный индекс похожей добавкой. */
    fun unrecognized(text: String, tags: List<String> = emptyList()): List<String> {
        val explicit = CODE_IN_TEXT.findAll(normalizeText(text)).map(::codeOf).toList()
        return (explicit + tags).map { key(it) }.filter { it.isNotEmpty() && it !in byKey }
            .distinct().map { "E" + it.drop(1) }
    }

    fun specific(items: List<Additive>): List<Additive> {
        val unique = items.distinctBy { it.key }
        return unique.filter { a -> unique.none { b ->
            val base = b.code.substringBefore('(')
            b !== a && (base == a.code || (base.last().isLetter() && base.dropLast(1) == a.code))
        } }
    }

    /**
     * Добавки в тексте состава: по кодам (E250, Е-250 с русской «Е», E160a) и по названиям
     * («нитрит натрия»). Порядок — как в тексте, без повторов; если нашлись и подвид, и основная
     * добавка, остаётся подвид.
     */
    fun findInText(text: String): List<Additive> {
        return specific(codeRanges(text).map { it.second })
    }

    /**
     * Места добавок в тексте — для подсветки состава. Совпадения не пересекаются: сначала коды,
     * потом названия от длинных к коротким («лецитин соевый» прежде «лецитин»).
     */
    fun codeRanges(text: String): List<Pair<IntRange, Additive>> {
        val norm = normalizeText(text)
        val out = ArrayList<Pair<IntRange, Additive>>()
        for (m in CODE_IN_TEXT.findAll(norm)) {
            val a = find(codeOf(m)) ?: continue
            out += m.range to a
        }
        for ((n, a) in namesByLength) {
            var from = 0
            while (true) {
                val i = wordIndex(norm, n, from) ?: break
                val r = i until i + n.length
                if (out.none { it.first.first <= r.last && r.first <= it.first.last }) out += r to a
                from = i + n.length
            }
        }
        return out.sortedBy { it.first.first }
    }

    companion object {
        private val trimCode = Regex("[\\s\\p{Zs}\\-‐‑–—−()]")
        private val validCode = Regex("^e\\d{3,4}[a-z]?[ivx]*$")

        /** Нормальный ключ кода: «e250», «e160a», «e322i». Пусто — не код добавки. */
        fun key(raw: String): String {
            val s = raw.trim().lowercase().removePrefix("en:")
                .replace('е', 'e').replace('а', 'a').replace('с', 'c').replace('і', 'i')
                .replace(trimCode, "")
            return if (validCode.matches(s)) s else ""
        }

        /**
         * Строчные буквы, «ё» → «е», дефисы — пробелы («агар-агар» = «агар агар»). Длина строки не меняется:
         * позиции в нормализованном тексте совпадают с исходным (для подсветки).
         */
        private fun normalizeText(text: String): String = buildString(text.length) {
            for (c in text) {
                append(
                    when (c) {
                        'ё', 'Ё' -> 'е'
                        '-', '‐', '‑', '–', '—', '−', '\u00A0', '\u202F' -> ' '
                        else -> c.lowercaseChar()
                    },
                )
            }
        }

        /**
         * Код добавки в нормализованном тексте: «e250», «е 250» (было «Е-250»), «e160a», «e322(i)», «e322i».
         * Буква-подвид пишется слитно: в «е322 а также» «а» — союз, а не E322a.
         */
        private val CODE_IN_TEXT = Regex(
            "(?<![\\p{L}\\d])[eе]\\s{0,3}(\\d{3,4})([a-zасеі])?(?:\\s?\\(\\s?([ivxі]{1,4})\\s?\\)|([ivxі]{1,4}))?(?![\\p{L}\\d])",
        )

        private fun codeOf(m: MatchResult): String =
            "e" + m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + m.groupValues[4]

        /** Позиция слова или фразы [w] в тексте: на границах слов, иначе «сорбат калия» нашёлся бы в «полисорбат калия». */
        private fun wordIndex(text: String, w: String, from: Int = 0): Int? {
            var i = text.indexOf(w, from)
            while (i >= 0) {
                val before = i == 0 || !text[i - 1].isLetterOrDigit()
                val end = i + w.length
                val after = end >= text.length || !text[end].isLetterOrDigit()
                if (before && after) return i
                i = text.indexOf(w, i + 1)
            }
            return null
        }

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): AdditiveBook {
            val file = json.decodeFromString(AdditiveFile.serializer(), text)
            val rows = file.additives.map { a -> a.copy(code = a.code.replace('а', 'a')) }
            return AdditiveBook(rows + EaeuCodes.extra.filter { extra -> rows.none { it.key == extra.key } })
        }
    }
}
