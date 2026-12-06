package app.porcia.data.vision

import android.graphics.Bitmap
import android.util.Log
import app.porcia.domain.food.LabelParser
import app.porcia.domain.food.LabelReading
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Чтение таблицы пищевой ценности с фото — на телефоне, без интернета (ML Kit, модель в приложении).
 * Модель знает латиницу; русские подписи разбирает [LabelParser] по очертаниям букв, а числа
 * распознаются одинаково на любом языке.
 */
class LabelReader {

    suspend fun read(bitmap: Bitmap): LabelReading = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            var best: LabelReading? = null
            // Снимок мог лечь боком: если ничего не нашли, пробуем повернуть.
            for (rotation in listOf(0, 90, 270, 180)) {
                val text = recognizer.process(InputImage.fromBitmap(bitmap, rotation)).await()
                if (text.text.isBlank()) continue
                val reading = LabelParser.best(listOf(rows(text), text.text))
                if (best == null || score(reading) > score(best)) best = reading
                if (reading.usable) break
            }
            best ?: LabelReading(emptyMap())
        } catch (e: Exception) {
            Log.w(TAG, "Не удалось распознать текст", e)
            throw e
        } finally {
            recognizer.close()
        }
    }

    private fun score(r: LabelReading) = r.values.size * 10 - r.doubtCount * 3 + if (r.usable) 50 else 0

    companion object {
        private const val TAG = "Porcia/Label"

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
