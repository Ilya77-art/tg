package app.porcia.domain.food

import kotlin.math.abs
import kotlin.math.min

/**
 * Слова русских составов с частотами (Open Food Facts, ODbL; tools/ocr/build_lexicon.py).
 * Исправляет неуверенно прочитанное слово, которого нет в словаре: ближайшее словарное на расстоянии
 * одной правки (до 6 букв) или двух (длиннее), если такое одно или заметно частотнее остальных.
 * Иначе слово остаётся как есть: лучше показать человеку ошибку, чем подменить слово на чужое.
 */
class IngredientLexicon(private val freq: Map<String, Int>) {

    private val byLength: Map<Int, List<String>> = freq.keys.groupBy { it.length }

    val size: Int get() = freq.size

    operator fun contains(word: String): Boolean = normal(word) in freq

    /** Исправить слово (возможно, через дефис); регистр первой буквы и «всё заглавными» сохраняются. */
    fun correctWord(word: String): String {
        if (normal(word) in freq) return word
        return word.split('-').joinToString("-") { correct(it) }
    }

    private fun correct(word: String): String {
        val low = normal(word)
        if (low.length < 4 || low in freq || !low.all { it in 'а'..'я' }) return word
        val limit = if (low.length <= 6) 1 else 2
        var bestD = limit + 1
        var best: String? = null
        var bestF = 0
        var secondF = 0
        for (n in low.length - limit..low.length + limit) {
            for (w in byLength[n].orEmpty()) {
                val d = distance(low, w, limit)
                if (d > limit) continue
                val f = freq.getValue(w)
                when {
                    d < bestD -> {
                        bestD = d
                        secondF = 0
                        best = w
                        bestF = f
                    }
                    d == bestD && f > bestF -> {
                        secondF = bestF
                        best = w
                        bestF = f
                    }
                    d == bestD && f > secondF -> secondF = f
                }
            }
        }
        val fixed = best ?: return word
        if (secondF > 0 && bestF < 5 * secondF) return word
        return when {
            word.length > 1 && word.all { !it.isLetter() || it.isUpperCase() } -> fixed.uppercase()
            word.first().isUpperCase() -> fixed.replaceFirstChar { it.uppercase() }
            else -> fixed
        }
    }

    companion object {
        fun normal(word: String): String = word.lowercase().replace('ё', 'е')

        /** Файл словаря: «слово<TAB>частота» в строке. */
        fun parse(text: String): IngredientLexicon {
            val map = HashMap<String, Int>()
            text.lineSequence().forEach { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) map[line.substring(0, tab)] = line.substring(tab + 1).trim().toIntOrNull() ?: 1
            }
            return IngredientLexicon(map)
        }

        /** Левенштейн с перестановкой соседних букв; больше [limit] — дальше не считаем и отдаём limit + 1. */
        fun distance(a: String, b: String, limit: Int): Int {
            if (abs(a.length - b.length) > limit) return limit + 1
            var prev2: IntArray? = null
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val cur = IntArray(b.length + 1)
                cur[0] = i
                var lo = i
                for (j in 1..b.length) {
                    var c = min(min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                    if (prev2 != null && i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                        c = min(c, prev2[j - 2] + 1)
                    }
                    cur[j] = c
                    lo = min(lo, c)
                }
                if (lo > limit) return limit + 1
                prev2 = prev
                prev = cur
            }
            return min(prev[b.length], limit + 1)
        }
    }
}
