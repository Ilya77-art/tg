package app.porcia.domain.food

import kotlin.math.abs
import kotlin.math.roundToInt

/** Что можно прочитать в таблице пищевой ценности. Всё — на 100 г. */
enum class LabelField(val title: String, val unit: String) {
    ENERGY("Калории", "ккал"),
    PROTEIN("Белки", "г"),
    FAT("Жиры", "г"),
    CARBS("Углеводы", "г"),
    SUGAR("Сахара", "г"),
    FIBER("Клетчатка", "г"),
    SAT_FAT("Насыщенные жиры", "г"),
    SALT("Соль", "г"),
}

/** Прочитанное число; [doubt] — почему его стоит проверить (null — сомнений нет). */
data class LabelValue(val value: Double, val doubt: String? = null) {
    val doubtful: Boolean get() = doubt != null
}

data class LabelReading(
    val values: Map<LabelField, LabelValue>,
    /** Масса порции, если на этикетке есть колонка «на порцию». */
    val servingGrams: Double? = null,
    /** Общие замечания: например, что нашлись только цифры на порцию. */
    val notes: List<String> = emptyList(),
) {
    operator fun get(f: LabelField): LabelValue? = values[f]

    /** Нашлось ли главное: калории или хотя бы два из БЖУ. */
    val usable: Boolean
        get() = ENERGY in values || listOf(LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS).count { it in values } >= 2

    val doubtCount: Int get() = values.values.count { it.doubtful }

    /** Клетчатка, сахара, насыщенные жиры и натрий (из соли) — в формате нутриентов на 100 г. */
    fun micros(): Nutrients = Nutrients.of(
        Nutrient.FIBER to values[LabelField.FIBER]?.value,
        Nutrient.SUGARS to values[LabelField.SUGAR]?.value,
        Nutrient.SAT_FAT to values[LabelField.SAT_FAT]?.value,
        Nutrient.SODIUM to values[LabelField.SALT]?.value?.let { it * 1000 / LabelParser.SALT_PER_SODIUM },
    )

    private companion object {
        val ENERGY = LabelField.ENERGY
    }
}

/**
 * Разбор текста с фото таблицы пищевой ценности.
 *
 * Распознавание на телефоне (ML Kit) знает только латиницу: русские буквы приходят похожими латинскими
 * («Белки» → «6enkn», «г» → «r»). Поэтому слова сравниваются по «скелету» — оба алфавита сводятся
 * к общим очертаниям букв — и с допуском на одну-две ошибки.
 *
 * Числа привязываются к подписи на той же строке; если строка состоит только из чисел (таблица
 * распалась на колонки), — по очереди к подписям, оставшимся без числа. Затем проверки:
 * кДж и ккал должны отличаться в 4,184 раза, белки, жиры и углеводы — сходиться с калориями,
 * значения — укладываться в 100 г. Всё сомнительное помечается для проверки, а не исправляется молча.
 */
object LabelParser {

    /** Соль = натрий × 2,5 (стандарт ЕС и ТР ТС). */
    const val SALT_PER_SODIUM = 2.5

    private const val KJ_PER_KCAL = 4.184

    // ---------- Слова ----------

    // Объявлено до ключей: они строятся через skeleton().
    private val CYR: Map<Char, String> = mapOf(
        'а' to "a", 'б' to "6", 'в' to "b", 'г' to "r", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "x", 'з' to "3",
        'и' to "u", 'й' to "u", 'к' to "k", 'л' to "n", 'м' to "m", 'н' to "h", 'о' to "o", 'п' to "n", 'р' to "p",
        'с' to "c", 'т' to "t", 'у' to "y", 'ф' to "f", 'х' to "x", 'ц' to "u", 'ч' to "4", 'ш' to "w", 'щ' to "w",
        'ъ' to "b", 'ы' to "bi", 'ь' to "b", 'э' to "3", 'ю' to "io", 'я' to "r", 'і' to "i", 'ә' to "a", 'ө' to "o",
        'ү' to "y", 'ұ' to "y", 'қ' to "k", 'ң' to "h", 'ғ' to "r", 'һ' to "h",
        // латинские буквы, которые распознавание путает между собой
        'l' to "i", '|' to "i", '1' to "i", '!' to "i", '0' to "o", 'ä' to "a", 'ö' to "o", 'ü' to "u", 'ß' to "ss",
        'é' to "e", 'è' to "e", 'à' to "a",
    )


    private enum class Kind { FIELD, SODIUM, SERVING, SINK, RESET, FILLER, LESS, NOT }

    private class Key(val kind: Kind, val field: LabelField?, val skeleton: String)

    private fun keys(kind: Kind, field: LabelField?, vararg words: String) = words.map { Key(kind, field, skeleton(it)) }

    private val KEYS: List<Key> = buildList {
        addAll(keys(Kind.FIELD, LabelField.PROTEIN, "белки", "белок", "белка", "белков", "протеин", "protein", "proteins", "eiweiss", "eiweiß", "proteine", "proteines", "ақуыз", "ақуыздар", "oqsil", "oqsillar"))
        addAll(keys(Kind.FIELD, LabelField.FAT, "жиры", "жир", "жира", "жиров", "fat", "fats", "fett", "lipides", "grassi", "майлар", "yog'lar"))
        addAll(keys(Kind.FIELD, LabelField.CARBS, "углеводы", "углевод", "углеводов", "carbohydrate", "carbohydrates", "carbs", "kohlenhydrate", "glucides", "carboidrati", "көмірсулар", "көмірсу", "uglevodlar"))
        addAll(keys(Kind.FIELD, LabelField.SUGAR, "сахара", "сахар", "сахаров", "sugars", "sugar", "zucker", "sucres"))
        addAll(keys(Kind.FIELD, LabelField.FIBER, "клетчатка", "клетчатки", "волокна", "волокон", "fibre", "fiber", "fibres", "ballaststoffe"))
        addAll(keys(Kind.FIELD, LabelField.SAT_FAT, "насыщенные", "насыщенных", "saturates", "saturated", "gesättigte", "gesattigte"))
        addAll(keys(Kind.FIELD, LabelField.SALT, "соль", "соли", "salt", "salz"))
        addAll(keys(Kind.FIELD, LabelField.ENERGY, "энергетическая", "энергетич", "энергия", "калорийность", "energy", "energie", "brennwert", "energia"))
        addAll(keys(Kind.SODIUM, null, "натрий", "натрия", "sodium", "natrium"))
        addAll(keys(Kind.SERVING, null, "порция", "порцию", "порции", "serving", "portion"))
        addAll(
            keys(
                Kind.SINK, null, "трансжиры", "трансизомеры", "транс", "trans", "ненасыщенные", "мононенасыщенные",
                "полиненасыщенные", "unsaturated", "monounsaturated", "polyunsaturated", "холестерин", "cholesterol",
                "крахмал", "starch", "лактоза", "lactose", "витамин", "витамины", "vitamin", "кальций", "calcium",
                "железо", "iron", "калий", "potassium", "магний", "omega", "омега",
            ),
        )
        addAll(keys(Kind.RESET, null, "пищевая", "nutrition", "nutritional", "nährwerte", "nahrwerte", "nährwert", "состав", "ingredients", "zutaten"))
        addAll(keys(Kind.LESS, null, "менее", "less", "<", "≤", "weniger"))
        addAll(keys(Kind.NOT, null, "не"))
        addAll(
            keys(
                Kind.FILLER, null, "в", "т", "ч", "тч", "том", "числе", "of", "which", "davon", "на", "per", "pro", "je", "в",
                "кислоты", "кислот", "жирные", "жирных", "fatty", "acids", "total", "всего", "из", "них", "г", "g",
                "ценность", "value", "values", "information", "facts", "продукта", "product", "average", "typical",
                "среднее", "содержание", "mg", "мг", "kcal", "ккал", "kj", "кдж",
            ),
        )
    }

    private val BASIS_WORDS = setOf("ha", "b", "per", "pro", "je", "in", "for", "bo").map { skeleton(it) }.toSet()

    /** Общие очертания: русская и латинская запись одного слова дают одну строку. */
    fun skeleton(word: String): String {
        val sb = StringBuilder(word.length + 2)
        for (ch in word.lowercase()) sb.append(CYR[ch] ?: ch.toString())
        return sb.toString()
    }

    private fun maxDistance(len: Int) = when {
        len <= 3 -> 0
        len <= 6 -> 1
        else -> 2
    }

    /** Ключ, лучше всего подходящий к началу слова, или null. */
    private fun keyFor(sk: String): Key? {
        var best: Key? = null
        var bestD = Int.MAX_VALUE
        for (k in KEYS) {
            val kl = k.skeleton.length
            if (kl <= 3) {
                if (sk == k.skeleton) return k // короткие — только точно
                continue
            }
            if (sk.length < kl - 1) continue
            var d = Int.MAX_VALUE
            for (l in (kl - 1)..(kl + 1)) {
                if (l > sk.length) break
                d = minOf(d, levenshtein(sk.substring(0, l), k.skeleton))
            }
            val tolerance = if (k.kind == Kind.RESET) minOf(1, maxDistance(kl)) else maxDistance(kl)
            if (d <= tolerance && (d < bestD || (d == bestD && kl > (best?.skeleton?.length ?: 0)))) {
                best = k
                bestD = d
            }
        }
        return best
    }

    private fun levenshtein(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            cur.copyInto(prev)
        }
        return prev[b.length]
    }

    // ---------- Токены ----------

    private enum class LU { NONE, GRAM, ML, KCAL, KJ, MG, MCG, PERCENT }

    private sealed interface Tok
    private class Word(val sk: String) : Tok
    private class Num(val value: Double, val hadSeparator: Boolean, var unit: LU = LU.NONE) : Tok {
        var less = false
        var basis = false
        var used = false
    }
    private class Mark(val c: Char) : Tok

    private val CHUNK = Regex("""[\p{L}\p{N}.,µ|!<≤]+|%|[\n;:/()]""")
    private val NUMBER = Regex("""^[<≤]?\d{1,4}(?:[.,]\d{1,3})?$""")
    private val NUMBER_UNIT = Regex("""^([<≤]?\d{1,4}(?:[.,]\d{1,3})?)([\p{L}µ]+)$""")

    private fun unitOf(raw: String): LU? {
        val s = raw.lowercase().trimEnd('.')
        if (s == "%") return LU.PERCENT
        if (s == "µg" || s == "ug") return LU.MCG
        val sk = skeleton(s)
        return when {
            sk in setOf("r", "g", "rp", "gr", "9") -> LU.GRAM
            sk in setOf("mn", "ml", "mi") -> LU.ML
            sk in setOf("mr", "mg") -> LU.MG
            sk in setOf("mkr", "mcg", "mkg") -> LU.MCG
            Regex("^k?[kc]?a[ni]$").matches(sk) && sk.startsWith("k") -> LU.KCAL
            Regex("^k(j|d[xj]?|a[xj])$").matches(sk) -> LU.KJ
            else -> null
        }
    }

    private fun number(s: String): Num? {
        val less = s.startsWith("<") || s.startsWith("≤")
        val body = s.trimStart('<', '≤')
        val v = body.replace(',', '.').toDoubleOrNull() ?: return null
        return Num(v, body.contains('.') || body.contains(',')).also { it.less = less }
    }

    private fun tokenize(text: String): List<Tok> {
        // «O» и «о» рядом с цифрами — это ноль: «o,5 r» → «0,5 r».
        val t = text.lowercase()
            .replace(Regex("""(?<![\p{L}])[oо](?=[.,]\d)"""), "0")
            .replace(Regex("""(?<=\d[.,])[oо]"""), "0")
        val out = ArrayList<Tok>()
        for (m in CHUNK.findAll(t)) {
            val raw = m.value
            if (raw.length == 1 && raw[0] in "\n;:/()") {
                out += Mark(raw[0])
                continue
            }
            if (raw == "%") {
                (out.lastOrNull() as? Num)?.let { if (it.unit == LU.NONE) it.unit = LU.PERCENT } ?: out.add(Mark('%'))
                continue
            }
            val chunk = raw.trim('.', ',', '|', '!')
            if (chunk.isEmpty()) continue
            if (chunk == "<" || chunk == "≤") {
                out += Word(skeleton(chunk))
                continue
            }
            if (NUMBER.matches(chunk)) {
                number(chunk)?.let { out += it }
                continue
            }
            val nu = NUMBER_UNIT.find(chunk)
            if (nu != null) {
                val unit = unitOf(nu.groupValues[2])
                val digits = nu.groupValues[1]
                // «6enkn» — это «белки», а не 6 чего-то: одна «буквенная» цифра перед словом.
                val looksLikeWord = unit == null && digits.length == 1 && digits[0] in "036" && nu.groupValues[2].length >= 2
                if (!looksLikeWord) {
                    number(digits)?.let { n ->
                        if (unit != null) n.unit = unit
                        out += n
                    }
                    if (unit == null) out += Word(skeleton(nu.groupValues[2]))
                    continue
                }
            }
            // единица сразу после числа: «250 ккал», «3,2 r»
            val prev = out.lastOrNull()
            val unit = unitOf(chunk)
            if (unit != null && prev is Num && prev.unit == LU.NONE) {
                prev.unit = unit
                continue
            }
            if (unit != null) {
                out += UnitWord(unit)
                continue
            }
            out += Word(skeleton(chunk.replace(".", "").replace(",", "")))
        }
        return out
    }

    /** Единица без числа перед ней: заголовок колонки «кДж/ккал», «г». */
    private class UnitWord(val unit: LU) : Tok

    // ---------- Разбор ----------

    private class Slot(val field: LabelField) {
        val nums = ArrayList<Num>()
    }

    fun parse(text: String): LabelReading = Parser(tokenize(text)).run()

    /** Из нескольких вариантов текста (по строкам и по блокам) — тот, где нашлось больше и сомнений меньше. */
    fun best(texts: List<String>): LabelReading = texts.map { parse(it) }
        .maxByOrNull { r -> r.values.size * 10 - r.doubtCount * 3 + (if (r.usable) 50 else 0) }
        ?: LabelReading(emptyMap())

    private class Parser(val toks: List<Tok>) {
        val values = LinkedHashMap<LabelField, Slot>()
        val queue = ArrayList<Any>() // Slot или SINK (строка «sink»)
        var lineKeys = ArrayList<Any>()
        /** На строке есть подпись (даже уже заполненная) — её числа не уходят в общую очередь. */
        var lineHasKey = false
        /** На строке есть незнакомые слова — это не строка из одних чисел. */
        var lineHasUnknown = false
        var kcal: Num? = null
        var kj: Num? = null
        val energyUnitHints = ArrayList<LU>()
        var serving: Double? = null
        var servingPending = 0
        var sodiumPending = 0
        var sodiumMg: Double? = null
        var per100Seen = false
        var servingSeen = false
        var lastKeyField: LabelField? = null
        var lastKeyIndex = -10
        var notCount = 0

        fun run(): LabelReading {
            for ((i, tok) in toks.withIndex()) step(i, tok)
            return finish()
        }

        private fun step(i: Int, tok: Tok) {
            when (tok) {
                is Mark -> if (tok.c == '\n') {
                    lineKeys = ArrayList()
                    lineHasKey = false
                    lineHasUnknown = false
                }
                is UnitWord -> if (tok.unit == LU.KCAL || tok.unit == LU.KJ) {
                    if (queue.any { it is Slot && it.field == LabelField.ENERGY } || lastKeyField == LabelField.ENERGY) {
                        energyUnitHints += tok.unit
                    }
                }
                is Word -> word(i, tok)
                is Num -> num(i, tok)
            }
            if (servingPending > 0) servingPending--
            if (sodiumPending > 0) sodiumPending--
        }

        private fun word(i: Int, w: Word) {
            val key = keyFor(w.sk)
            when (key?.kind) {
                null -> {
                    lineHasUnknown = true
                }
                Kind.FIELD -> {
                    val f = key.field!!
                    lineHasKey = true
                    // «насыщенные жирные кислоты»: «жир…» сразу после «насыщенные» — часть того же названия.
                    if (f == LabelField.FAT && lastKeyField == LabelField.SAT_FAT && i - lastKeyIndex <= 2) return
                    if (f == LabelField.ENERGY && lastKeyField == LabelField.ENERGY && i - lastKeyIndex <= 3) return
                    lastKeyField = f
                    lastKeyIndex = i
                    val existing = values[f]
                    if (existing != null && existing.nums.isNotEmpty()) return
                    if (f == LabelField.ENERGY && (kcal != null || kj != null)) return
                    // Подпись без числа (например, «сахар» в составе) уступает месту новой.
                    if (existing != null) {
                        queue.remove(existing)
                        lineKeys.remove(existing)
                    }
                    val slot = Slot(f)
                    values[f] = slot
                    queue += slot
                    lineKeys += slot
                }
                Kind.SODIUM -> {
                    sodiumPending = 5
                    lineHasKey = true
                    lastKeyField = null
                    lastKeyIndex = i
                }
                Kind.SERVING -> {
                    servingSeen = true
                    servingPending = 4
                }
                Kind.SINK -> {
                    lineHasKey = true
                    lastKeyField = null
                    lastKeyIndex = i
                    val sink = "sink"
                    queue += sink
                    lineKeys += sink
                }
                Kind.RESET -> {
                    queue.clear()
                    lineKeys = ArrayList()
                }
                Kind.LESS -> (toks.getOrNull(i + 1) as? Num)?.let { if (notCount == 0) it.less = true }
                Kind.NOT, Kind.FILLER -> {}
            }
            notCount = if (key?.kind == Kind.NOT) 1 else 0
        }

        private fun num(i: Int, n: Num) {
            val prev = toks.getOrNull(i - 1)
            val prevWord = (prev as? Word)?.sk
            // «на 100 г», «(100 g)», «/100 мл» — основа таблицы, а не значение.
            if (n.value == 100.0 && n.unit in setOf(LU.GRAM, LU.ML, LU.NONE) &&
                (prevWord in BASIS_WORDS || (prev is Mark && prev.c in "(/"))
            ) {
                n.basis = true
                per100Seen = true
                return
            }
            if (servingPending > 0 && n.unit in setOf(LU.GRAM, LU.ML) && serving == null) {
                serving = n.value
                n.basis = true
                servingPending = 0
                return
            }
            when (n.unit) {
                LU.KCAL -> {
                    if (kcal == null) {
                        kcal = n
                        n.used = true
                        energyDone()
                    }
                    return
                }
                LU.KJ -> {
                    if (kj == null) {
                        kj = n
                        n.used = true
                        energyDone()
                    }
                    return
                }
                LU.PERCENT -> return // % от суточной нормы
                LU.MG, LU.MCG -> {
                    if (sodiumPending > 0 && n.unit == LU.MG) {
                        sodiumMg = n.value
                        n.used = true
                        sodiumPending = 0
                    }
                    consumeSink()
                    return
                }
                LU.GRAM, LU.ML, LU.NONE -> {}
            }
            if (sodiumPending > 0) {
                sodiumMg = if (n.unit == LU.GRAM) n.value * 1000 else n.value
                n.used = true
                sodiumPending = 0
                return
            }
            // Строка с подписью: число относится к последней подписи этой строки без числа.
            val onLine = lineKeys.lastOrNull { accepts(it, n) }
            val target = when {
                lineHasKey -> onLine
                lineHasUnknown -> null // строка с чужими словами (состав, другой язык) — не наша
                else -> queue.firstOrNull { accepts(it, n) } // строка из одних чисел — по очереди
            } ?: return
            if (target is Slot) {
                target.nums += n
                n.used = true
                // Пара «1046 / 250» без единиц после «Энергетическая ценность, кДж/ккал» — ждём второе число.
                val waitPair = target.field == LabelField.ENERGY && target.nums.size == 1 && (toks.getOrNull(i + 1) as? Mark)?.c == '/'
                if (!waitPair) {
                    queue.remove(target)
                    lineKeys.remove(target)
                }
            } else {
                queue.remove(target)
                lineKeys.remove(target)
            }
        }

        private fun accepts(target: Any, n: Num): Boolean {
            if (target !is Slot) return true // «трансжиры 0,1 г» поглощают своё число
            if (target.nums.isNotEmpty() && target.field != LabelField.ENERGY) return false
            return when (target.field) {
                LabelField.ENERGY -> n.unit == LU.NONE
                else -> n.unit == LU.GRAM || n.unit == LU.NONE
            }
        }

        private fun consumeSink() {
            val s = lineKeys.lastOrNull { it !is Slot } ?: return
            queue.remove(s)
            lineKeys.remove(s)
        }

        private fun energyDone() {
            values[LabelField.ENERGY]?.let { slot ->
                queue.remove(slot)
                lineKeys.remove(slot)
            }
        }

        private fun finish(): LabelReading {
            val out = LinkedHashMap<LabelField, LabelValue>()
            val notes = ArrayList<String>()

            // Энергия: ккал, кДж, пара чисел без единиц.
            energy()?.let { out[LabelField.ENERGY] = it }

            for ((f, slot) in values) {
                if (f == LabelField.ENERGY) continue
                val n = slot.nums.firstOrNull() ?: continue
                out[f] = LabelValue(if (n.less) 0.0 else n.value)
            }
            sodiumMg?.takeIf { LabelField.SALT !in out }?.let {
                out[LabelField.SALT] = LabelValue(round2(it / 1000 * SALT_PER_SODIUM))
            }

            // Подписи не прочитались: на российских этикетках порядок всегда Б, Ж, У.
            val macros = listOf(LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS)
            if (macros.none { it in out }) {
                val free = toks.filterIsInstance<Num>()
                    .filter { !it.used && !it.basis && (it.unit == LU.GRAM) && it.value <= 100 }
                if (free.size >= 3) {
                    macros.forEachIndexed { k, f ->
                        out[f] = LabelValue(free[k].value, "Подпись не распознана — взяли по порядку «белки, жиры, углеводы»")
                    }
                }
            }

            dairyFat(out)
            checks(out)

            if (servingSeen && !per100Seen && out.isNotEmpty()) {
                notes += "На фото нашлись цифры на порцию — убедитесь, что значения на 100 г."
            }
            return LabelReading(out, serving?.takeIf { it in 1.0..2000.0 }, notes)
        }

        private fun energy(): LabelValue? {
            val k = kcal
            val j = kj
            if (k != null && j != null) {
                val ratio = j.value / k.value
                return if (ratio in 3.9..4.5) {
                    LabelValue(k.value)
                } else {
                    LabelValue(k.value, "кДж и ккал на фото не сходятся (${j.value.roundToInt()} кДж ≈ ${(j.value / KJ_PER_KCAL).roundToInt()} ккал)")
                }
            }
            if (k != null) return LabelValue(k.value)
            if (j != null) return LabelValue(round1(j.value / KJ_PER_KCAL))
            val nums = values[LabelField.ENERGY]?.nums.orEmpty()
            if (nums.isEmpty()) return null
            if (nums.size >= 2) {
                val a = nums[0].value
                val b = nums[1].value
                val hi = maxOf(a, b)
                val lo = minOf(a, b)
                if (lo > 0 && hi / lo in 3.9..4.5) return LabelValue(lo)
                val hintKcal = energyUnitHints.indexOf(LU.KCAL)
                if (hintKcal in 0..1) return LabelValue(nums[hintKcal].value, "Проверьте калории: кДж и ккал не сходятся")
                return LabelValue(a, "Не ясно, где ккал, а где кДж")
            }
            val v = nums[0].value
            return when {
                energyUnitHints.lastOrNull() == LU.KJ || (energyUnitHints.isEmpty() && v > 950) ->
                    LabelValue(round1(v / KJ_PER_KCAL), if (energyUnitHints.isEmpty()) "Похоже на кДж — пересчитали в ккал" else null)
                energyUnitHints.contains(LU.KCAL) -> LabelValue(v)
                else -> LabelValue(v, "Единица не распознана — проверьте, что это ккал")
            }
        }

        /** «м.д.ж. 3,2%», «массовая доля жира 2,5 %», «жирность 3,2%» — у молочных продуктов это жиры на 100 г. */
        private fun dairyFat(out: MutableMap<LabelField, LabelValue>) {
            if (LabelField.FAT in out) return
            val words = toks
            for (i in words.indices) {
                val w = words[i] as? Word ?: continue
                val isFatShare = w.sk.startsWith(skeleton("жирност")) ||
                    (w.sk == skeleton("ж") && (words.getOrNull(i - 1) as? Word)?.sk == skeleton("д")) ||
                    (w.sk.startsWith(skeleton("жира")) && (words.getOrNull(i - 1) as? Word)?.sk?.startsWith(skeleton("дол")) == true) ||
                    w.sk == skeleton("мдж")
                if (!isFatShare) continue
                val n = words.drop(i + 1).take(4).filterIsInstance<Num>().firstOrNull { it.unit == LU.PERCENT }
                if (n != null && n.value <= 100) {
                    out[LabelField.FAT] = LabelValue(n.value)
                    return
                }
            }
        }

        private fun checks(out: MutableMap<LabelField, LabelValue>) {
            fun mark(f: LabelField, why: String) {
                out[f]?.let { if (it.doubt == null) out[f] = it.copy(doubt = why) }
            }

            // Больше 100 г в 100 г не бывает — чаще всего потерялась запятая.
            for (f in LabelField.entries) {
                if (f == LabelField.ENERGY) continue
                val v = out[f] ?: continue
                if (v.value > 100) out[f] = LabelValue(round1(v.value / 10), "На фото ${fmt(v.value)} — больше, чем бывает в 100 г; возможно, потерялась запятая")
            }
            out[LabelField.ENERGY]?.let { if (it.value > 950) out[LabelField.ENERGY] = it.copy(doubt = it.doubt ?: "Больше 900 ккал на 100 г не бывает — проверьте") }

            val p = out[LabelField.PROTEIN]
            val fat = out[LabelField.FAT]
            val c = out[LabelField.CARBS]
            val e = out[LabelField.ENERGY]
            val fiber = out[LabelField.FIBER]?.value ?: 0.0

            if (p != null && fat != null && c != null) {
                val est = estimate(p.value, fat.value, c.value, fiber)
                if (e == null) {
                    out[LabelField.ENERGY] = LabelValue(round1(est), "Калорий на фото не нашли — рассчитали по белкам, жирам и углеводам")
                } else if (!consistent(est, e.value)) {
                    val fix = singleFix(out, fiber)
                    if (fix != null) {
                        val (f, v) = fix
                        out[f] = LabelValue(v, "На фото ${fmt(out[f]!!.value)} — с калориями сходится только ${fmt(v)}: проверьте запятую")
                    } else {
                        val why = "Белки, жиры и углеводы не сходятся с калориями (по ним выходит ${est.roundToInt()} ккал)"
                        listOf(LabelField.ENERGY, LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS).forEach { mark(it, why) }
                    }
                }
                val sum = listOf(LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS).sumOf { out[it]?.value ?: 0.0 }
                if (sum > 102) {
                    val why = "Белки, жиры и углеводы вместе больше 100 г"
                    listOf(LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS).forEach { mark(it, why) }
                }
            } else if (e != null) {
                // Одного из трёх нет — восстановим по калориям, если остальные есть.
                val missing = listOf(LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS).filter { it !in out }
                if (missing.size == 1) {
                    val m = missing.single()
                    val known = estimate(p?.value ?: 0.0, fat?.value ?: 0.0, c?.value ?: 0.0, fiber)
                    val rest = e.value - known
                    val perGram = if (m == LabelField.FAT) 9.0 else 4.0
                    val v = rest / perGram
                    if (v >= -0.5 && v <= 100) {
                        out[m] = LabelValue(round1(maxOf(v, 0.0)), "На фото не нашли — рассчитали по калориям")
                    }
                }
            }

            out[LabelField.SUGAR]?.let { s ->
                val carbs = out[LabelField.CARBS]?.value
                if (carbs != null && s.value > carbs + 0.5) mark(LabelField.SUGAR, "Сахаров больше, чем углеводов")
            }
            out[LabelField.SAT_FAT]?.let { s ->
                val total = out[LabelField.FAT]?.value
                if (total != null && s.value > total + 0.5) mark(LabelField.SAT_FAT, "Насыщенных жиров больше, чем всех жиров")
            }
            out[LabelField.SALT]?.let { if (it.value > 30) mark(LabelField.SALT, "Слишком много соли для 100 г") }
        }

        /** Одно исправление «потерянной запятой» (÷10 или ÷100), после которого всё сходится. */
        private fun singleFix(out: Map<LabelField, LabelValue>, fiber: Double): Pair<LabelField, Double>? {
            val fields = listOf(LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS, LabelField.ENERGY)
            // Сначала одна потерянная цифра после запятой (÷10), потом две (÷100).
            for (div in listOf(10.0, 100.0)) {
                val fixes = ArrayList<Pair<LabelField, Double>>()
                for (f in fields) {
                    val v = out[f]!!.value
                    val cand = HashMap(fields.associateWith { out[it]!!.value })
                    cand[f] = v / div
                    val est = estimate(cand[LabelField.PROTEIN]!!, cand[LabelField.FAT]!!, cand[LabelField.CARBS]!!, fiber)
                    if (consistent(est, cand[LabelField.ENERGY]!!)) fixes += f to round2(v / div)
                }
                if (fixes.size == 1) return fixes.single()
                if (fixes.size > 1) return null
            }
            return null
        }
    }

    /** Энергия по составу: коэффициенты ЕС (белки и углеводы 4, жиры 9, клетчатка 2 ккал/г). */
    private fun estimate(p: Double, f: Double, c: Double, fiber: Double) = 4 * p + 9 * f + 4 * c + 2 * fiber

    /** Сходятся ли калории с составом: этикетки округляют, а в ЕС углеводы иногда указывают без клетчатки. */
    private fun consistent(est: Double, kcal: Double) = abs(est - kcal) <= maxOf(0.15 * kcal, 15.0)

    private fun round1(v: Double) = (v * 10).roundToInt() / 10.0
    private fun round2(v: Double) = (v * 100).roundToInt() / 100.0
    private fun fmt(v: Double): String = if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else round2(v).toString().replace('.', ',')
}
