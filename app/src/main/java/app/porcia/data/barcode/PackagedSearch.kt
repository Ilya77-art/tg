package app.porcia.data.barcode

import app.porcia.data.db.ProductEntity
import app.porcia.data.toEntity
import app.porcia.domain.food.KeyboardLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Для поиска по названию держим в памяти только нормализованные строки и коды.
 * Этикетки первых результатов читаются тем же путём, что и при сканировании. */
data class LabelHit(val code: String, val name: String, val brand: String, val markets: String)

class PackagedSearch(private val db: OfflineBarcodes, private val lines: () -> List<String>) {
    private var partialLines: () -> List<String> = { emptyList() }
    private var codeLines: () -> List<String> = { emptyList() }
    constructor(db: OfflineBarcodes, names: () -> List<String>, partial: () -> List<String>,
                codes: () -> List<String>) : this(db, names) {
        partialLines = partial
        codeLines = codes
    }
    private val byCode by lazy {
        val map = mutableMapOf<String, MutableSet<Long>>()
        for (line in codeLines()) {
            val gtin = line.substringBefore('\t').toLongOrNull() ?: continue
            for (code in line.substringAfter('\t').split(" ")) {
                map.getOrPut(code) { mutableSetOf() }.add(gtin)
                val root = code.takeWhile { it == 'e' || it.isDigit() }
                if (root != code) map.getOrPut(root) { mutableSetOf() }.add(gtin)
            }
        }
        map
    }
    private fun codes(q: String): Set<Long>? =
        app.porcia.domain.food.AdditiveBook.key(q).takeIf { it.isNotEmpty() }?.let { byCode[it].orEmpty() }

    private val partialIndex by lazy {
        partialLines().mapNotNull { line ->
            val t = line.split('\t')
            if (t.size != 4) null else LabelHit(t[0], t[1], t[2], t[3]) to norm(t.drop(1).joinToString(" "))
        }
    }

    suspend fun labels(input: String): List<LabelHit> = withContext(Dispatchers.IO) {
        val q = norm(input)
        if (q.length < 3) return@withContext emptyList()
        val matched = codes(input)
        val words = q.split(' ').map { it to " $it" }
        partialIndex.asSequence().filter { (p, value) ->
            if (matched != null) p.code.toLongOrNull() in matched else p.code == q || words.all { (first, later) -> value.startsWith(first) || value.contains(later) }
        }.take(5).map { it.first }.toList()
    }

    private val delimiter = Regex("[^\\p{L}\\p{N}]+")
    private fun norm(s: String) = s.lowercase().replace('ё','е').replace(delimiter, " ").trim()
    private val index by lazy {
        lines().mapNotNull { line ->
            val t = line.split('\t')
            if (t.size !in 3..4) null else t[0] to norm(t.drop(1).joinToString(" "))
        }
    }

    suspend fun find(input: String, limit: Int = 6): List<ProductEntity> = withContext(Dispatchers.IO) {
        val q = input.trim()
        if (q.length < 3) return@withContext emptyList()
        fun read(code: String) = db.lookup(code)?.takeIf { it.hasNutrition && it.protein != null && it.fat != null && it.carbs != null }?.toEntity(code)
        if (q.all(Char::isDigit)) {
            return@withContext if (q.length in listOf(8,12,13,14)) listOfNotNull(read(q)) else emptyList()
        }
        codes(input)?.let { ids ->
            return@withContext index.asSequence().filter { it.first.toLongOrNull() in ids }
                .mapNotNull { read(it.first) }.take(limit).toList()
        }
        fun matches(query: String): List<String> {
            val words = norm(query).split(' ').filter(String::isNotEmpty)
            if (words.isEmpty()) return emptyList()
            val prefixes = words.map { it to " $it" }
            return index.asSequence().filter { (_, text) ->
                prefixes.all { (first, later) -> text.startsWith(first) || text.contains(later) }
            }.take(limit).map { it.first }.toList()
        }
        matches(q).ifEmpty { KeyboardLayout.toCyrillic(q)?.let(::matches).orEmpty() }.mapNotNull(::read)
    }
}
