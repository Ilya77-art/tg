package app.porcia.domain.food

/**
 * Номер товара (GTIN) из того, что прочитал сканер.
 *
 * - Обычный штрихкод EAN-13/8, UPC-A/E — как есть.
 * - Квадратный код маркировки «Честный знак» (GS1 DataMatrix) и коды GS1 в QR: строка начинается
 *   с «01» и 14 цифр GTIN, дальше серийный номер и криптохвост. Нам нужен только GTIN — по нему
 *   товар ищется в тех же базах, что и обычный штрихкод. Серийный номер никуда не уходит.
 * - Ссылка GS1 Digital Link («…/01/04601234567890/…»).
 *
 * GTIN-14 с ведущим нулём — тот же код, что EAN-13 без него. Контрольная цифра проверяется:
 * случайный QR с цифрами не должен выдать себя за товар.
 */
object ProductCodes {
    private val SYMBOLOGY = Regex("^\\][A-Za-z][0-9]")
    private val PAREN = Regex("^\\(01\\)(\\d{14})")
    private val DIGITAL_LINK = Regex("(?:^|/)01/(\\d{14})(?:[/?#]|$)")
    private const val GS = '\u001d'

    fun parse(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.all(Char::isDigit)) return s.takeIf { it.length in LENGTHS }
        gs1(s)?.let { return it }
        DIGITAL_LINK.find(s)?.let { m -> return retail(m.groupValues[1]) }
        return null
    }

    /** Строка элементов GS1: префикс сканера «]d2», символ FNC1 в начале, «(01)» в скобках. */
    private fun gs1(raw: String): String? {
        var s = SYMBOLOGY.replace(raw, "").trimStart(GS, 'è', ' ')
        PAREN.find(s)?.let { return retail(it.groupValues[1]) }
        if (!s.startsWith("01") || s.length < 16) return null
        s = s.substring(2, 16)
        return if (s.all(Char::isDigit)) retail(s) else null
    }

    private fun retail(gtin14: String): String? {
        if (!valid(gtin14)) return null
        // Первая цифра GTIN-14 — уровень упаковки: 0 — сама штука товара, её код совпадает с EAN-13.
        return if (gtin14[0] == '0') gtin14.substring(1) else gtin14
    }

    /** Контрольная цифра GS1: веса 3 и 1 справа налево, без последней цифры. */
    fun valid(code: String): Boolean {
        if (code.length !in LENGTHS || !code.all(Char::isDigit)) return false
        var sum = 0
        for (i in 0 until code.length - 1) {
            val d = code[code.length - 2 - i] - '0'
            sum += if (i % 2 == 0) d * 3 else d
        }
        return (10 - sum % 10) % 10 == code.last() - '0'
    }

    /** Код выдан в России (GS1 Russia, префиксы 460–469). */
    fun russian(code: String): Boolean {
        val ean = code.trimStart('0').padStart(13, '0')
        return ean.length == 13 && ean.substring(0, 3).toIntOrNull() in 460..469
    }

    private val LENGTHS = setOf(8, 12, 13, 14)
}
