package app.porcia.domain.food

/**
 * Примерное КБЖУ продукта по названию — для штрихкодов, у которых в базе есть только название.
 * [basis] — слова, по которым считали, [products] — сколько продуктов с такими словами в базе.
 */
data class NutritionGuess(
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val basis: String,
    val products: Int,
    /** Насколько примерны цифры ([Spread]). */
    val spread: Double = 0.2,
)

/**
 * Медианы КБЖУ по первым словам названия из Open Food Facts (assets/barcodes/estimates.tsv,
 * собирается tools/barcodes/build.py). «Молоко …» — медиана 527 продуктов, чьё название начинается
 * с «молоко». Берём только слова, у которых калорийность продуктов почти одинакова: у «колбасы»
 * разброс слишком велик, и тогда смотрим следующее слово («докторская»).
 */
class NameEstimator(private val rows: Map<String, Row>) {
    class Row(val n: Int, val spread: Double, val kcal: Double, val protein: Double, val fat: Double, val carbs: Double)

    val size: Int get() = rows.size

    fun estimate(name: String): NutritionGuess? {
        val w = words(name)
        for (i in w.indices) {
            if (i + 1 < w.size) good("${w[i]} ${w[i + 1]}")?.let { return it }
            good(w[i])?.let { return it }
        }
        return null
    }

    private fun good(key: String): NutritionGuess? {
        val r = rows[key] ?: return null
        if (r.n < MIN_PRODUCTS || r.spread > MAX_SPREAD) return null
        return NutritionGuess(r.kcal, r.protein, r.fat, r.carbs, key, r.n, Spread.ofGuess(r.spread))
    }

    companion object {
        private const val MIN_PRODUCTS = 15

        /** Межквартильный размах калорийности, делённый на медиану. */
        private const val MAX_SPREAD = 0.5

        private val WORD = Regex("[a-zа-я]{3,}")

        /** Те же слова, что в tools/barcodes/build.py: строчные, «ё» как «е», от трёх букв. */
        fun words(name: String): List<String> =
            WORD.findAll(name.lowercase().replace('ё', 'е')).map { it.value }.toList()

        fun parse(tsv: String): NameEstimator {
            val rows = HashMap<String, Row>()
            tsv.lineSequence().forEach { line ->
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val c = line.split('\t')
                if (c.size < 7) return@forEach
                val row = runCatching {
                    Row(c[1].toInt(), c[2].toDouble(), c[3].toDouble(), c[4].toDouble(), c[5].toDouble(), c[6].toDouble())
                }.getOrNull() ?: return@forEach
                rows[c[0]] = row
            }
            return NameEstimator(rows)
        }
    }
}
