package app.porcia.data.vision

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import app.porcia.domain.food.GrayImage
import app.porcia.domain.food.IngredientsFound
import app.porcia.domain.food.IngredientsText
import app.porcia.domain.food.LabelParser
import app.porcia.domain.food.LabelReading
import app.porcia.domain.food.OcrLine
import app.porcia.domain.food.PrintedRows
import app.porcia.domain.food.Point
import app.porcia.domain.food.Quad
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Что прочитали на этикетке: таблицу пищевой ценности и, если он есть на снимке, состав. */
class LabelScanResult(val label: LabelReading, val ingredients: IngredientsFound?)

/**
 * Чтение этикетки с фото — на телефоне, без интернета.
 *
 * ML Kit находит строки текста и читает латиницу и цифры: этого хватает для таблицы пищевой ценности
 * (русские подписи [LabelParser] разбирает по очертаниям букв). Состав нужно прочитать дословно —
 * его строки дочитывает модель русского текста ([CyrillicReader]).
 */
class LabelReader(private val cyrillic: CyrillicReader) {

    /** Таблица пищевой ценности; состав — только если на снимке видно слово «Состав». */
    suspend fun read(bitmap: Bitmap): LabelScanResult = scan(bitmap, ingredientsOnly = false)

    /** Снимок состава: читаем русский текст всего снимка, даже без слова «Состав». */
    suspend fun readIngredients(bitmap: Bitmap): LabelScanResult = scan(bitmap, ingredientsOnly = true)

    /**
     * Весь текст снимка строками по порядку чтения — для чека и меню. Строки находит ML Kit,
     * читает модель русского текста; название и цена на одной высоте склеиваются в одну строку.
     */
    suspend fun readLines(bitmap: Bitmap, maxLines: Int = 90): List<String> = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            var best: Pair<Bitmap, Text>? = null
            var bestScore = -1f
            for (rotation in listOf(0, 90, 270, 180)) {
                val image = if (rotation == 0) bitmap else rotate(bitmap, rotation)
                val text = recognizer.process(InputImage.fromBitmap(image, 0)).await()
                if (text.text.isBlank()) continue
                val score = 2f * upright(text) + clean(text.text)
                if (score > bestScore) {
                    best = image to text
                    bestScore = score
                }
                if (upright(text) > 0.7f && clean(text.text) > 0.8f) break
            }
            val (image, text) = best ?: return@withContext emptyList()
            val quads = text.textBlocks.flatMap { it.lines }.mapNotNull { quadOf(it) }.sortedBy { it.top }.take(maxLines)
            PrintedRows.rows(cyrillic.read(gray(image), quads))
        } finally {
            recognizer.close()
        }
    }

    private suspend fun scan(bitmap: Bitmap, ingredientsOnly: Boolean): LabelScanResult = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            var best: Candidate? = null
            // Снимок мог лечь боком: если строки не горизонтальны или таблица не читается — поворачиваем.
            for (rotation in listOf(0, 90, 270, 180)) {
                val image = if (rotation == 0) bitmap else rotate(bitmap, rotation)
                val text = recognizer.process(InputImage.fromBitmap(image, 0)).await()
                if (text.text.isBlank()) continue
                val reading = LabelParser.best(listOf(rows(text), text.text))
                val c = Candidate(reading, image, text, score(reading) + 20f * upright(text) + 10f * clean(text.text))
                if (best == null || c.rank > best.rank) best = c
                if (reading.usable || (upright(text) > 0.7f && clean(text.text) > 0.8f)) break
            }
            val chosen = best ?: return@withContext LabelScanResult(LabelReading(emptyMap()), null)
            val reading = chosen.reading
            val source = chosen.image to chosen.text
            val ingredients = runCatching { ingredients(source.first, source.second, ingredientsOnly) }
                .onFailure { Log.w(TAG, "Не удалось прочитать состав", it) }
                .getOrNull()
            LabelScanResult(reading, ingredients)
        } catch (e: Exception) {
            Log.w(TAG, "Не удалось распознать текст", e)
            throw e
        } finally {
            recognizer.close()
        }
    }

    /**
     * Состав: строки под заголовком «Состав» (его ML Kit читает латиницей — «COCTAB», «Coctab»,
     * ищем по очертаниям). Нет заголовка: при снимке именно состава читаем весь текст, иначе — ничего.
     */
    private fun ingredients(image: Bitmap, text: Text, always: Boolean): IngredientsFound? {
        val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { l -> quadOf(l)?.let { l.text to it } }
        if (lines.isEmpty()) return null
        val header = lines.filter { IngredientsText.looksLikeHeader(it.first) }.minByOrNull { it.second.top }
        val chosen = when {
            header != null -> IngredientsText.below(lines.map { OcrLine(it.first, it.second) }, OcrLine(header.first, header.second), MAX_LINES)
                .map { it.quad }
            always -> lines.map { it.second }.sortedBy { it.top }.take(MAX_LINES)
            else -> return null
        }
        val gray = gray(image)
        val read = cyrillic.read(gray, chosen)
        return IngredientsText.extract(read, null)
    }

    private class Candidate(val reading: LabelReading, val image: Bitmap, val text: Text, val rank: Float)

    private fun score(r: LabelReading) = r.values.size * 10 - r.doubtCount * 3 + if (r.usable) 50 else 0

    companion object {
        private const val TAG = "Porcia/Label"
        private const val MAX_LINES = 45

        private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap =
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

        /** Доля букв и цифр среди знаков: перевёрнутый текст читается мусором из значков. */
        private fun clean(text: String): Float {
            val chars = text.filterNot { it.isWhitespace() }
            if (chars.isEmpty()) return 0f
            return chars.count { it.isLetterOrDigit() }.toFloat() / chars.length
        }

        /** Доля строк, лежащих горизонтально: так видно, правильно ли повернули снимок. */
        private fun upright(text: Text): Float {
            val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { it.boundingBox }
            if (lines.isEmpty()) return 0f
            return lines.count { it.width() > it.height() * 2 }.toFloat() / lines.size
        }

        private fun quadOf(line: Text.Line): Quad? {
            val p = line.cornerPoints
            if (p != null && p.size == 4) {
                return Quad(
                    Point(p[0].x.toFloat(), p[0].y.toFloat()),
                    Point(p[1].x.toFloat(), p[1].y.toFloat()),
                    Point(p[2].x.toFloat(), p[2].y.toFloat()),
                    Point(p[3].x.toFloat(), p[3].y.toFloat()),
                )
            }
            val b = line.boundingBox ?: return null
            return Quad.box(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        }

        private fun gray(bitmap: Bitmap): GrayImage {
            val argb = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return GrayImage.fromArgb(bitmap.width, bitmap.height, argb)
        }

        /**
         * Склеиваем строки, стоящие на одной высоте: в таблице подпись слева и число справа модель
         * часто отдаёт разными блоками, а разбору нужно «Белки … 3,2 г» в одной строке.
         */
        fun rows(text: Text): String {
            val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { l.text to it } }
            if (lines.isEmpty()) return text.text
            val heights = lines.map { it.second.height() }.sorted()
            val typical = heights[heights.size / 2].coerceAtLeast(1)
            val sorted = lines.sortedBy { it.second.exactCenterY() }
            val rows = ArrayList<MutableList<Pair<String, android.graphics.Rect>>>()
            for (line in sorted) {
                val row = rows.lastOrNull()
                val rowCenter = row?.map { it.second.exactCenterY() }?.average()
                if (row != null && rowCenter != null && kotlin.math.abs(line.second.exactCenterY() - rowCenter) < typical * 0.6f) {
                    row += line
                } else {
                    rows += mutableListOf(line)
                }
            }
            return rows.joinToString("\n") { row -> row.sortedBy { it.second.left }.joinToString("  ") { it.first } }
        }
    }
}
