package app.porcia.domain.food

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Снимок в оттенках серого: яркость 0–255 построчно. */
class GrayImage(val width: Int, val height: Int, val pixels: ByteArray) {
    init {
        require(pixels.size == width * height)
    }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x].toInt() and 0xFF

    companion object {
        /** Из пикселей ARGB (как отдаёт Bitmap.getPixels). */
        fun fromArgb(width: Int, height: Int, argb: IntArray): GrayImage {
            val out = ByteArray(width * height)
            for (i in out.indices) {
                val c = argb[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                out[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
            }
            return GrayImage(width, height, out)
        }
    }
}

data class Point(val x: Float, val y: Float)

/**
 * Строка текста на снимке: четыре угла по часовой стрелке от левого верхнего (как cornerPoints
 * у ML Kit). Строка может лежать наклонно — вырезаем её вдоль наклона.
 */
data class Quad(val topLeft: Point, val topRight: Point, val bottomRight: Point, val bottomLeft: Point) {
    val width: Float get() = (dist(topLeft, topRight) + dist(bottomLeft, bottomRight)) / 2
    val height: Float get() = (dist(topLeft, bottomLeft) + dist(topRight, bottomRight)) / 2
    val left: Float get() = min(min(topLeft.x, bottomLeft.x), min(topRight.x, bottomRight.x))
    val right: Float get() = max(max(topLeft.x, bottomLeft.x), max(topRight.x, bottomRight.x))
    val top: Float get() = min(min(topLeft.y, topRight.y), min(bottomLeft.y, bottomRight.y))
    val bottom: Float get() = max(max(topLeft.y, topRight.y), max(bottomLeft.y, bottomRight.y))
    val centerY: Float get() = (top + bottom) / 2

    companion object {
        fun box(left: Float, top: Float, right: Float, bottom: Float) =
            Quad(Point(left, top), Point(right, top), Point(right, bottom), Point(left, bottom))

        private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
    }
}

/** Вход распознавателя строки: высота [HEIGHT], яркость (x/255 − 0,5)/0,5, построчно. */
class LineInput(val width: Int, val data: FloatArray)

/**
 * Вырезка строки для модели русского текста (EasyOCR): строка выпрямляется вдоль наклона,
 * приводится к высоте 64 с сохранением пропорций, при слабом контрасте — растягивается,
 * светлый текст на тёмном фоне — переворачивается.
 *
 * Поля вокруг рамки почти не добавляем: на проверке рамка впритык к буквам давала меньше ошибок,
 * чем с полями (1,2 % против 1,5–2,6 % ошибочных символов).
 */
object LineCrop {
    const val HEIGHT = 64
    private const val PAD_Y = 0.05f
    private const val PAD_X = 0.1f
    private const val MAX_WIDTH = 2400

    fun cut(image: GrayImage, quad: Quad): LineInput {
        val tl = quad.topLeft
        val tr = quad.topRight
        val bl = quad.bottomLeft
        val w0 = max(1f, hypot(tr.x - tl.x, tr.y - tl.y))
        val h0 = max(1f, hypot(bl.x - tl.x, bl.y - tl.y))
        val ux = (tr.x - tl.x) / w0
        val uy = (tr.y - tl.y) / w0
        val vx = (bl.x - tl.x) / h0
        val vy = (bl.y - tl.y) / h0
        val h = quad.height.coerceAtLeast(1f) * (1 + 2 * PAD_Y)
        val w = quad.width.coerceAtLeast(1f) + 2 * PAD_X * quad.height
        val ox = tl.x - ux * PAD_X * quad.height - vx * PAD_Y * quad.height
        val oy = tl.y - uy * PAD_X * quad.height - vy * PAD_Y * quad.height
        val outW = (ceil(HEIGHT * w / h).toInt()).coerceIn(HEIGHT / 2, MAX_WIDTH)
        val sx = w / outW
        val sy = h / HEIGHT
        // Уменьшаем — усредняем несколько точек на пиксель, иначе тонкие штрихи пропадут.
        val n = ceil(max(sx, sy)).toInt().coerceIn(1, 4)
        val gray = FloatArray(outW * HEIGHT)
        for (y in 0 until HEIGHT) {
            for (x in 0 until outW) {
                var sum = 0f
                for (j in 0 until n) {
                    val fy = (y + (j + 0.5f) / n) * sy
                    for (i in 0 until n) {
                        val fx = (x + (i + 0.5f) / n) * sx
                        sum += bilinear(image, ox + ux * fx + vx * fy, oy + uy * fx + vy * fy)
                    }
                }
                gray[y * outW + x] = sum / (n * n)
            }
        }
        normalize(gray)
        return LineInput(outW, gray)
    }

    /** Тёмный текст на светлом, растянутый контраст, затем (x/255 − 0,5)/0,5. */
    internal fun normalize(gray: FloatArray) {
        val sorted = gray.copyOf().also { it.sort() }
        val median = sorted[sorted.size / 2]
        val low0 = sorted[(sorted.size * 0.1f).toInt()]
        val high0 = sorted[min(sorted.size - 1, (sorted.size * 0.9f).toInt())]
        // Фона в строке больше, чем букв: если середина тёмная — текст светлый, переворачиваем.
        val inverted = median < (low0 + high0) / 2
        if (inverted) for (i in gray.indices) gray[i] = 255f - gray[i]
        val low = if (inverted) 255f - high0 else low0
        val high = if (inverted) 255f - low0 else high0
        // Как в EasyOCR: слабый контраст растягиваем.
        val contrast = (high - low) / max(10f, high + low)
        if (contrast < 0.4f) {
            val ratio = 200f / max(10f, high - low)
            for (i in gray.indices) gray[i] = ((gray[i] - low + 25f) * ratio).coerceIn(0f, 255f)
        }
        for (i in gray.indices) gray[i] = (gray[i] / 255f - 0.5f) / 0.5f
    }

    private fun bilinear(img: GrayImage, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, img.width - 1f) - 0.5f
        val cy = y.coerceIn(0f, img.height - 1f) - 0.5f
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val fx = cx - x0
        val fy = cy - y0
        fun px(xx: Int, yy: Int) = img[xx.coerceIn(0, img.width - 1), yy.coerceIn(0, img.height - 1)].toFloat()
        val top = px(x0, y0) * (1 - fx) + px(x0 + 1, y0) * fx
        val bottom = px(x0, y0 + 1) * (1 - fx) + px(x0 + 1, y0 + 1) * fx
        return top * (1 - fy) + bottom * fy
    }

    /** Ширина строки для модели, если рамка [quad]: чтобы оценить время заранее. */
    fun widthOf(quad: Quad): Int {
        val h = quad.height.coerceAtLeast(1f) * (1 + 2 * PAD_Y)
        val w = quad.width.coerceAtLeast(1f) + 2 * PAD_X * quad.height
        return (HEIGHT * w / h).roundToInt().coerceIn(HEIGHT / 2, MAX_WIDTH)
    }
}
