package app.porcia.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.io.Closeable
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Визуальная часть модели SigLIP 2 (LiteRT): снимок → вектор длины 1.
 *
 * Сначала пробуем видеокарту (быстро), при ошибке — процессор. Если телефон однажды «упал» на запуске
 * видеокарты (бывает с драйверами), запоминаем это и дальше сразу считаем на процессоре.
 */
internal class FoodEncoder private constructor(
    private val model: CompiledModel,
    private val inputs: List<TensorBuffer>,
    private val outputs: List<TensorBuffer>,
    /** Считает видеокарта: можно позволить себе больше видов снимка. */
    val gpu: Boolean,
) : Closeable {

    private val pixels = FloatArray(SIZE * SIZE * 3)
    private val argb = IntArray(SIZE * SIZE)

    /** Вектор снимка (или его части [region] в долях кадра). */
    fun encode(bitmap: Bitmap, region: RectF? = null): FloatArray {
        val square = square(bitmap, region)
        square.getPixels(argb, 0, SIZE, 0, 0, SIZE, SIZE)
        if (square !== bitmap) square.recycle()
        for (i in argb.indices) {
            val c = argb[i]
            pixels[i * 3] = ((c shr 16) and 0xFF).toFloat()
            pixels[i * 3 + 1] = ((c shr 8) and 0xFF).toFloat()
            pixels[i * 3 + 2] = (c and 0xFF).toFloat()
        }
        inputs[0].writeFloat(pixels)
        model.run(inputs, outputs)
        return normalize(outputs[0].readFloat())
    }

    override fun close() {
        runCatching { inputs.forEach { it.close() } }
        runCatching { outputs.forEach { it.close() } }
        runCatching { model.close() }
    }

    companion object {
        /** Сторона квадрата на входе модели. */
        const val SIZE = 256

        private const val PREFS = "vision"
        private const val GPU_STATE = "gpu_state"

        /** [file] — скачанная модель (см. [FoodModelStore]). */
        fun open(context: Context, file: java.io.File): FoodEncoder {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // «trying» остаётся, только если процесс упал внутри драйвера видеокарты: больше её не пробуем.
            val state = prefs.getString(GPU_STATE, null)
            if (state == null || state == "ok") {
                prefs.edit().putString(GPU_STATE, "trying").commit()
                val gpu = runCatching { create(context, file, gpu = true) }.getOrNull()
                prefs.edit().putString(GPU_STATE, if (gpu != null) "ok" else "failed").apply()
                if (gpu != null) return gpu
            } else if (state == "trying") {
                prefs.edit().putString(GPU_STATE, "failed").apply()
            }
            return create(context, file, gpu = false)
        }

        private fun create(context: Context, file: java.io.File, gpu: Boolean): FoodEncoder {
            val options = if (gpu) {
                CompiledModel.Options(Accelerator.GPU).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP16,
                        allowSrcQuantizedFcConvOps = true,
                        serializationDir = context.codeCacheDir.absolutePath,
                        modelCacheKey = "food_vision_1",
                        serializeProgramCache = true,
                    )
                }
            } else {
                CompiledModel.Options(Accelerator.CPU).apply {
                    cpuOptions = CompiledModel.CpuOptions(numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6))
                }
            }
            val model = CompiledModel.create(file.absolutePath, options)
            return try {
                val encoder = FoodEncoder(model, model.createInputBuffers(), model.createOutputBuffers(), gpu)
                // Пробный прогон: ошибки видеокарты всплывают при первом запуске, а не при загрузке.
                encoder.encode(Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888))
                encoder
            } catch (e: Throwable) {
                runCatching { model.close() }
                throw e
            }
        }

        /**
         * Квадрат SIZE×SIZE из кадра или его части — растяжением, без обрезки (так модель обучали).
         * Большой снимок уменьшаем вдвое за шаг: одно резкое уменьшение даёт «лесенку» и шум,
         * а модель видела аккуратно уменьшенные картинки.
         */
        internal fun square(src: Bitmap, region: RectF?): Bitmap {
            var b = src
            region?.let { r ->
                val x = (r.left * src.width).toInt().coerceIn(0, src.width - 1)
                val y = (r.top * src.height).toInt().coerceIn(0, src.height - 1)
                val w = (r.width() * src.width).toInt().coerceIn(1, src.width - x)
                val h = (r.height() * src.height).toInt().coerceIn(1, src.height - y)
                b = Bitmap.createBitmap(src, x, y, w, h)
            }
            while (max(b.width, b.height) >= SIZE * 2) {
                val half = Bitmap.createScaledBitmap(b, max(b.width / 2, SIZE), max(b.height / 2, SIZE), true)
                if (b !== src) b.recycle()
                b = half
            }
            val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val m = Matrix().apply {
                setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), Matrix.ScaleToFit.FILL)
            }
            Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG))
            if (b !== src) b.recycle()
            return out
        }

        fun normalize(v: FloatArray): FloatArray {
            var s = 0f
            for (x in v) s += x * x
            val n = sqrt(s).takeIf { it > 0f } ?: return v
            for (i in v.indices) v[i] /= n
            return v
        }
    }
}
