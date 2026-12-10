package app.porcia.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.math.max

/** Фото не удалось подготовить; [message] можно показать пользователю как есть. */
class PhotoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Фото, сохранённое в папку приложения, и его уменьшенная копия в памяти для моделей. */
data class PreparedPhoto(val file: File, val bitmap: Bitmap)

object ImageTools {

    private const val TAG = "Porcia/Photo"

    /** Текст ошибки для экрана; неожиданные ошибки пишем в лог, чтобы их можно было найти. */
    fun describe(e: Throwable): String = (e as? PhotoException)?.message ?: run {
        Log.w(TAG, "Не удалось подготовить фото", e)
        "Не удалось открыть фото. Попробуйте другое."
    }

    /** Длинная сторона: моделям хватает с запасом, а память телефона не тратится зря. */
    private const val MAX_SIDE = 1600

    /** Временный файл для камеры (ActivityResultContracts.TakePicture). */
    fun newCameraUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "shot_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /**
     * Читает фото, поворачивает по EXIF, уменьшает и сохраняет копию в папку приложения
     * ([folder] — «food», «body» или «printed»). Возвращает файл и картинку для распознавания на телефоне.
     * Ошибки — [PhotoException] с понятным текстом.
     */
    suspend fun prepare(context: Context, uri: Uri, folder: String): PreparedPhoto = withContext(Dispatchers.IO) {
        val opaque = decode(context, uri, MAX_SIDE)
        val bytes = ByteArrayOutputStream().use { out ->
            opaque.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
        val dir = File(context.filesDir, "photos/$folder").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg").apply { writeBytes(bytes) }
        PreparedPhoto(file, opaque.copy(Bitmap.Config.ARGB_8888, false))
    }

    /** Стирает из папки снимков [folder] файлы старше [maxAgeMs]: для временных снимков меню и чеков. */
    fun forgetOlder(context: Context, folder: String, maxAgeMs: Long) {
        val now = System.currentTimeMillis()
        File(context.filesDir, "photos/$folder").listFiles()
            ?.filter { it.isFile && now - it.lastModified() > maxAgeMs }
            ?.forEach { it.delete() }
    }

    /**
     * Фото в памяти, повёрнутое по EXIF и уменьшенное до [maxSide] по длинной стороне, без сохранения.
     * Для этикетки берём больше точек, чем для еды: мелкий шрифт таблицы должен остаться читаемым.
     */
    suspend fun decode(context: Context, uri: Uri, maxSide: Int = MAX_SIDE): Bitmap = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        fun open(): InputStream = try {
            resolver.openInputStream(uri)
        } catch (e: Exception) {
            throw PhotoException("Нет доступа к фото. Выберите его ещё раз.", e)
        } ?: throw PhotoException("Нет доступа к фото. Выберите его ещё раз.")

        // Сначала только размеры. В этом режиме decodeStream всегда возвращает null — это не ошибка,
        // размеры приходят в bounds.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().buffered().use { stream ->
            stream.mark(1)
            if (stream.read() == -1) throw PhotoException("Снимок пустой — камера не сохранила фото. Попробуйте ещё раз.")
            stream.reset()
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw PhotoException("Этот формат фото не поддерживается. Выберите снимок в JPEG, PNG или HEIC.")
        }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = try {
            open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        } catch (e: OutOfMemoryError) {
            throw PhotoException("Фото слишком большое для памяти телефона. Попробуйте снимок поменьше.", e)
        } ?: throw PhotoException("Не удалось прочитать фото — файл повреждён. Попробуйте другое.")

        val rotation = try {
            open().use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        } catch (e: Exception) {
            0f // без EXIF фото просто не поворачиваем
        }

        val longest = max(decoded.width, decoded.height)
        val scale = if (longest > maxSide) maxSide.toFloat() / longest else 1f
        val matrix = Matrix().apply {
            if (rotation != 0f) postRotate(rotation)
            if (scale != 1f) postScale(scale, scale)
        }
        val bitmap = if (rotation != 0f || scale != 1f) {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } else {
            decoded
        }

        flatten(bitmap)
    }

    /** Подложка для фото с прозрачным фоном: светлая, как стена. */
    val BACKDROP = Color.rgb(237, 234, 228)

    /**
     * Снимок с прозрачным фоном (PNG после «удаления фона») модели видят на чёрном: тёмные волосы,
     * одежда и носки сливаются с ним, и замер не находит ступни. Кладём такое фото на светлую подложку.
     */
    fun flatten(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(BACKDROP)
            drawBitmap(src, 0f, 0f, null)
        }
        out.setHasAlpha(false)
        return out
    }

    /** Сохраняет картинку (например, фото с разметкой замеров) в папку приложения. */
    suspend fun save(context: Context, bitmap: Bitmap, folder: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "photos/$folder").apply { mkdirs() }
        File(dir, "${UUID.randomUUID()}.jpg").also { f -> f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
    }
}
