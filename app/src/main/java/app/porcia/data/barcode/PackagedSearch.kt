package app.porcia.data.barcode

import app.porcia.data.db.ProductEntity
import app.porcia.data.toEntity
import app.porcia.domain.food.KeyboardLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Для поиска по названию держим в памяти только нормализованные строки и коды.
 * Этикетки первых результатов читаются тем же путём, что и при сканировании. */
class PackagedSearch(private val db: OfflineBarcodes, private val lines: () -> List<String>) {
    private val delimiter = Regex("[^\\p{L}\\p{N}]+")
    private fun norm(s: String) = s.lowercase().replace('ё','е').replace(delimiter, " ").trim()
    private val index by lazy {
        lines().mapNotNull { line ->
            val t = line.split('\t')
            if (t.size != 3) null else t[0] to norm(t[1] + " " + t[2])
        }
    }

    suspend fun find(input: String, limit: Int = 6): List<ProductEntity> = withContext(Dispatchers.IO) {
        val q = input.trim()
        if (q.length < 3) return@withContext emptyList()
        fun read(code: String) = db.lookup(code)?.takeIf { it.hasNutrition }?.toEntity(code)
        if (q.all(Char::isDigit)) {
            return@withContext if (q.length in listOf(8,12,13,14)) listOfNotNull(read(q)) else emptyList()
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
