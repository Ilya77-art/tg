package app.porcia.data.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.porcia.domain.food.CtcDecoder
import app.porcia.domain.food.CyrillicCharset
import app.porcia.domain.food.GrayImage
import app.porcia.domain.food.IngredientLexicon
import app.porcia.domain.food.LineCrop
import app.porcia.domain.food.OcrCleanup
import app.porcia.domain.food.OcrLine
import app.porcia.domain.food.Quad
import java.nio.FloatBuffer

/**
 * Чтение русских строк на телефоне: модель EasyOCR cyrillic_g2 (Apache 2.0), переведённая в ONNX
 * (tools/ocr/export_cyrillic.py), на ONNX Runtime (MIT). Строки на снимке находит ML Kit — он
 * знает только латиницу, зато рамки строк у него точные и для кириллицы.
 *
 * Модель весит 15 МБ и лежит в приложении; загружается на время чтения и сразу отпускается.
 */
class CyrillicReader(
    private val modelBytes: () -> ByteArray,
    private val lexicon: () -> IngredientLexicon?,
) {
    /** Прочитать строки [quads] снимка [image]; пустые строки отбрасываются. */
    fun read(image: GrayImage, quads: List<Quad>): List<OcrLine> {
        if (quads.isEmpty()) return emptyList()
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val words = lexicon()
        return options.use {
            env.createSession(modelBytes(), options).use { session ->
                quads.mapNotNull { quad ->
                    val text = readLine(env, session, image, quad, words)
                    text.takeIf { it.isNotBlank() }?.let { OcrLine(it, quad) }
                }
            }
        }
    }

    private fun readLine(env: OrtEnvironment, session: OrtSession, image: GrayImage, quad: Quad, words: IngredientLexicon?): String {
        val input = LineCrop.cut(image, quad)
        val shape = longArrayOf(1, 1, LineCrop.HEIGHT.toLong(), input.width.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input.data), shape).use { tensor ->
            session.run(mapOf(INPUT to tensor)).use { result ->
                val out = result[0] as OnnxTensor
                val dims = out.info.shape
                val steps = dims[0].toInt()
                val classes = dims[1].toInt()
                check(classes == CyrillicCharset.classes) { "модель отдаёт $classes классов" }
                val buf = out.floatBuffer
                val probs = FloatArray(buf.remaining()).also { buf.get(it) }
                return OcrCleanup.line(CtcDecoder.decode(probs, steps, classes), words)
            }
        }
    }

    companion object {
        const val ASSET = "models/cyrillic_ocr.onnx"
        const val LEXICON_ASSET = "models/ingredients_lexicon.txt"
        private const val INPUT = "image"
    }
}
