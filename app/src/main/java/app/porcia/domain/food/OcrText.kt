package app.porcia.domain.food

/** Символы модели русского текста (EasyOCR cyrillic_g2) в порядке её выходов; выход 0 — «пусто». */
object CyrillicCharset {
    private const val SYMBOLS = "0123456789!\"#\$%&'()*+,-./:;<=>?@[\\]^_`{|}~ €₽"
    private const val LATIN = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    const val RUSSIAN = "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя"
    private const val OTHER = "ЂђЃѓЄєІіЇїЈјЉљЊњЋћЌќЎўЏџҐґҒғҚқҮүҲҳҶҷӀӏӢӣӨөӮӯ"

    val chars: String = SYMBOLS + LATIN + RUSSIAN + OTHER
    val classes: Int get() = chars.length + 1

    /** Буквы других кириллических алфавитов на русской упаковке — почти всегда ошибка: их не выбираем. */
    val allowed: BooleanArray = BooleanArray(classes) { k -> k == 0 || k <= SYMBOLS.length + LATIN.length + RUSSIAN.length }

    fun classOf(c: Char): Int = chars.indexOf(c) + 1
}

/** Прочитанная строка и уверенность модели в каждом символе (0–1). */
class DecodedLine(val text: String, val confidence: FloatArray) {
    init {
        require(text.length == confidence.size)
    }
}

/**
 * Разбор выхода модели (CTC): в каждом столбце — самый вероятный символ, повторы схлопываются,
 * «пусто» выбрасывается.
 *
 * Две поправки, найденные на проверке (1600 строк составов, разные шрифты, размытие, шум, JPEG):
 * модель путает запятую с точкой с запятой и точку с двоеточием. В составах запятых в 15 раз больше,
 * чем «;», — если запятая хоть сколько-то вероятна, берём её. Вместе с правками в [OcrCleanup]
 * ошибок по символам стало вдвое меньше (2,4 % → 1,2 %).
 */
object CtcDecoder {
    private val COMMA = CyrillicCharset.classOf(',')
    private val SEMI = CyrillicCharset.classOf(';')
    private val COLON = CyrillicCharset.classOf(':')
    private val DOT = CyrillicCharset.classOf('.')
    private const val SEMI_TO_COMMA = 0.01f
    private const val COLON_TO_DOT = 0.05f

    fun decode(probs: FloatArray, steps: Int, classes: Int = CyrillicCharset.classes): DecodedLine {
        require(probs.size == steps * classes)
        val allowed = CyrillicCharset.allowed
        val text = StringBuilder()
        val conf = ArrayList<Float>()
        var prev = 0
        for (t in 0 until steps) {
            val row = t * classes
            var best = 0
            var bestP = -1f
            for (k in 0 until classes) {
                if (!allowed[k]) continue
                val p = probs[row + k]
                if (p > bestP) {
                    bestP = p
                    best = k
                }
            }
            if (best == SEMI && probs[row + COMMA] > SEMI_TO_COMMA * bestP) {
                best = COMMA
                bestP = probs[row + COMMA]
            } else if (best == COLON && probs[row + DOT] > COLON_TO_DOT * bestP) {
                best = DOT
                bestP = probs[row + DOT]
            }
            if (best != 0 && best != prev) {
                text.append(CyrillicCharset.chars[best - 1])
                conf += bestP
            } else if (best != 0 && conf.isNotEmpty()) {
                conf[conf.size - 1] = maxOf(conf.last(), bestP)
            }
            prev = best
        }
        return DecodedLine(text.toString(), conf.toFloatArray())
    }
}

/**
 * Чистка прочитанной строки состава.
 *
 * 1. Похожие буквы: в русском слове латинские a, c, e, o, p, x, y, B, H, K, M, T становятся русскими,
 *    в латинском — наоборот; короткое слово («c», «Ha») берёт алфавит строки.
 * 2. Заглавные внутри строчного слова («свИНсКО») — ошибка: делаем строчными.
 * 3. Кавычки: «ёлочек» в наборе символов модели нет, вместо них приходят «к»/«х» или «<».
 * 4. Коды добавок — латинская E и цифры («Е 1422» → «E1422»).
 * 5. Пробелы перед знаками препинания и после скобки убираются.
 * 6. Неуверенно прочитанное слово не из словаря заменяется ближайшим словарным ([IngredientLexicon]).
 */
object OcrCleanup {
    private const val UNCERTAIN = 0.9f

    private val LAT2CYR: Map<Char, Char> = "aAcCeEoOpPxXyBHKMTkmnu".zip("аАсСеЕоОрРхХуВНКМТкмпи").toMap()
    private val CYR2LAT: Map<Char, Char> =
        LAT2CYR.entries.filter { it.key !in "kmnu" }.associate { it.value to it.key }

    internal val TOKEN = Regex("\\p{L}+(?:-\\p{L}+)*")
    private val QUOTED = Regex("(?<![^\\s(])([кk])([А-ЯЁ][^\\s,;:.)]*?)[хx](?=[\\s,;:.)]|$)")
    private val OPEN_QUOTE = Regex("(?<![^\\s(])[кk<](?=[А-ЯЁ][а-яё])")
    private val ECODE = Regex("(?<![\\p{L}\\d])[EЕeе]\\s?-?\\s?(\\d{3,4})([a-jа-е]?)(?![\\p{L}\\d])")
    private val SPACE_BEFORE = Regex("\\s+([,.;:)\\]%])")
    private val SPACE_AFTER = Regex("([(\\[])\\s+")
    private val SPACES = Regex("\\s{2,}")

    private fun isCyr(c: Char) = c in 'а'..'я' || c in 'А'..'Я' || c == 'ё' || c == 'Ё'
    private fun isLat(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    fun line(decoded: DecodedLine, lexicon: IngredientLexicon? = null): String {
        val raw = decoded.text
        val uncertain = TOKEN.findAll(raw).map { m ->
            (m.range.first..m.range.last).any { decoded.confidence[it] < UNCERTAIN }
        }.toList()
        var text = QUOTED.replace(raw) { "«" + it.groupValues[2] + "»" }
        text = OPEN_QUOTE.replace(text, "«")
        val cyrillic = text.count(::isCyr) >= text.count(::isLat)
        text = TOKEN.replace(text) { m ->
            val w = m.value
            fixCase(if (w.length <= 2) fixShort(w, cyrillic) else fixLetters(w))
        }
        text = ECODE.replace(text) { m ->
            "E" + m.groupValues[1] + m.groupValues[2].map { c -> CYR2LAT[c] ?: c }.joinToString("").lowercase()
        }
        text = tidy(text)
        if (lexicon != null) {
            val tokens = TOKEN.findAll(text).toList()
            if (tokens.size == uncertain.size) {
                val out = StringBuilder()
                var last = 0
                tokens.forEachIndexed { i, m ->
                    out.append(text, last, m.range.first)
                    out.append(if (uncertain[i]) lexicon.correctWord(m.value) else m.value)
                    last = m.range.last + 1
                }
                out.append(text, last, text.length)
                text = out.toString()
            }
        }
        return text
    }

    fun tidy(text: String): String =
        SPACES.replace(SPACE_AFTER.replace(SPACE_BEFORE.replace(text, "$1"), "$1"), " ").trim()

    internal fun fixLetters(word: String): String {
        val cyr = word.count(::isCyr)
        val lat = word.count(::isLat)
        return when {
            cyr >= lat && cyr > 0 -> word.map { c -> if (isLat(c)) LAT2CYR[c] ?: c else c }.joinToString("")
            lat > cyr -> word.map { c -> CYR2LAT[c] ?: c }.joinToString("")
            else -> word
        }
    }

    private fun fixShort(word: String, cyrillic: Boolean): String = when {
        cyrillic && word.all { it in LAT2CYR } -> word.map { LAT2CYR.getValue(it) }.joinToString("")
        !cyrillic && word.all { it in CYR2LAT } -> word.map { CYR2LAT.getValue(it) }.joinToString("")
        else -> word
    }

    internal fun fixCase(word: String): String =
        if ('-' in word) word.split('-').joinToString("-") { fixCasePart(it) } else fixCasePart(word)

    /** Слово с маленькой буквы не бывает с заглавными внутри; с большой — если остальные в основном строчные. */
    private fun fixCasePart(word: String): String {
        if (word.length < 2 || word.drop(1).none(Char::isUpperCase)) return word
        if (word.first().isLowerCase()) return word.lowercase()
        val rest = word.drop(1).filter(Char::isLetter)
        return if (rest.count(Char::isLowerCase) * 2 > rest.length) word.take(1) + word.drop(1).lowercase() else word
    }
}
