package app.porcia.domain.food

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Описания блюд для распознавания по фото — их векторы из модели «картинка — текст» (SigLIP 2).
 *
 * Модель переводит снимок и текст в векторы одного пространства: чем ближе вектор снимка к описанию
 * («borscht, red beetroot soup with a dollop of sour cream»), тем вероятнее, что на фото это блюдо.
 * Векторы описаний посчитаны заранее (tools/vision/build_embeddings.py) и лежат в
 * `assets/models/food_text.bin`; на телефоне считается только вектор снимка.
 *
 * У блюда бывает несколько описаний — его вероятность берётся по лучшему.
 * Группы с id на «_» служебные: «_nonfood» — то, что едой не является (кот, экран, документ).
 */
class FoodTextIndex(
    val dim: Int,
    /** id блюда для каждой строки матрицы. */
    val rowIds: List<String>,
    /** Матрица описаний rows × dim, построчно, векторы длины 1. */
    private val matrix: FloatArray,
    /** Обученные масштаб и сдвиг модели: вероятность = sigmoid(scale · cos + bias). */
    val scale: Float,
    val bias: Float,
) {
    init {
        require(matrix.size == rowIds.size * dim) { "Размер матрицы не сходится с числом строк" }
    }

    /** Все id блюд, которые модель умеет искать (без служебных групп). */
    val foodIds: Set<String> by lazy { rowIds.filterTo(LinkedHashSet()) { !it.startsWith("_") } }

    /** Вероятность каждого блюда и служебной группы для вектора снимка (длины 1). */
    fun probabilities(embedding: FloatArray): Map<String, Float> {
        require(embedding.size == dim) { "Вектор снимка длины ${embedding.size}, ожидали $dim" }
        val out = HashMap<String, Float>(rowIds.size)
        for (r in rowIds.indices) {
            val base = r * dim
            var dot = 0f
            for (i in 0 until dim) dot += matrix[base + i] * embedding[i]
            val p = sigmoid(scale * dot + bias)
            val id = rowIds[r]
            if (p > (out[id] ?: -1f)) out[id] = p
        }
        return out
    }

    companion object {
        private const val MAGIC = 0x54585450 // «PTXT» в little-endian

        /** Разбор `food_text.bin` (формат описан в tools/vision/build_embeddings.py). */
        fun read(bytes: ByteArray): FoodTextIndex {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == MAGIC) { "Это не файл описаний блюд" }
            val version = b.int
            require(version == 1) { "Неизвестная версия файла описаний: $version" }
            val dim = b.int
            val rows = b.int
            val scale = b.float
            val bias = b.float
            val namesLength = b.int
            val names = ByteArray(namesLength).also { b.get(it) }.toString(Charsets.UTF_8).split('\n')
            require(names.size == rows) { "Строк ${names.size}, а в заголовке $rows" }
            val matrix = FloatArray(rows * dim)
            for (i in matrix.indices) matrix[i] = Half.toFloat(b.short)
            return FoodTextIndex(dim, names, matrix, scale, bias)
        }

        fun sigmoid(x: Float): Float = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()
    }
}

/** Числа половинной точности (IEEE 754 binary16): так векторы занимают вдвое меньше места. */
object Half {
    fun toFloat(h: Short): Float {
        val bits = h.toInt() and 0xFFFF
        val sign = (bits ushr 15) shl 31
        val exponent = (bits ushr 10) and 0x1F
        val mantissa = bits and 0x3FF
        val out = when (exponent) {
            0 -> {
                if (mantissa == 0) {
                    sign
                } else {
                    // Денормализованное число: сдвигаем мантиссу, пока не появится ведущая единица.
                    var m = mantissa
                    var e = -1
                    do {
                        e++
                        m = m shl 1
                    } while (m and 0x400 == 0)
                    sign or ((127 - 15 - e) shl 23) or ((m and 0x3FF) shl 13)
                }
            }
            0x1F -> sign or 0x7F800000 or (mantissa shl 13)
            else -> sign or ((exponent - 15 + 127) shl 23) or (mantissa shl 13)
        }
        return Float.fromBits(out)
    }

    /** Округление к ближайшему; для векторов модели (|x| ≤ 1) переполнения не бывает. */
    fun fromFloat(f: Float): Short {
        val bits = f.toRawBits()
        val sign = (bits ushr 16) and 0x8000
        val value = bits and 0x7FFFFFFF
        val out = when {
            value >= 0x7F800000 -> sign or 0x7C00 or (if (value > 0x7F800000) 0x200 else 0)
            value >= 0x47800000 -> sign or 0x7C00 // больше максимума half
            value < 0x33000000 -> sign // меньше половины наименьшего денормализованного
            value < 0x38800000 -> {
                val shift = 113 - (value ushr 23)
                val m = (value and 0x7FFFFF) or 0x800000
                val half = m ushr (shift + 13)
                val rest = m and ((1 shl (shift + 13)) - 1)
                val mid = 1 shl (shift + 12)
                sign or (half + if (rest > mid || (rest == mid && half and 1 == 1)) 1 else 0)
            }
            else -> {
                val e = (value ushr 23) - 127 + 15
                val m = value and 0x7FFFFF
                var half = (e shl 10) or (m ushr 13)
                val rest = m and 0x1FFF
                if (rest > 0x1000 || (rest == 0x1000 && half and 1 == 1)) half++
                sign or half
            }
        }
        return out.toShort()
    }
}
