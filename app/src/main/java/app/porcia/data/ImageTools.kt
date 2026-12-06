package app.porcia.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max

/** Фото, сохранённое в папку приложения, и его уменьшенная копия в памяти для моделей. */
data class PreparedPhoto(val file: File, val bitmap: Bitmap)

object ImageTools {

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
     * ([folder] — «food» или «body»). Возвращает файл и картинку для распознавания на телефоне.
     */
    suspend fun prepare(context: Context, uri: Uri, folder: String): PreparedPhoto = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: error("Не удалось открыть фото")

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Не удалось прочитать фото")

        val rotation = resolver.openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        val longest = max(decoded.width, decoded.height)
        val scale = if (longest > MAX_SIDE) MAX_SIDE.toFloat() / longest else 1f
        val matrix = Matrix().apply {
            if (rotation != 0f) postRotate(rotation)
            if (scale != 1f) postScale(scale, scale)
        }
        val bitmap = if (rotation != 0f || scale != 1f) {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } else {
            decoded
        }

        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
        val dir = File(context.filesDir, "photos/$folder").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg").apply { writeBytes(bytes) }
        PreparedPhoto(file, bitmap.copy(Bitmap.Config.ARGB_8888, false))
    }

    /** Сохраняет картинку (например, фото с разметкой замеров) в папку приложения. */
    suspend fun save(context: Context, bitmap: Bitmap, folder: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "photos/$folder").apply { mkdirs() }
        File(dir, "${UUID.randomUUID()}.jpg").also { f -> f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
    }
}
