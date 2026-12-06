package app.porcia.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Подготовка фото с камеры и из галереи: то, что раньше падало с «Не удалось открыть фото». */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ImageToolsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun jpeg(w: Int, h: Int, orientation: Int? = null): Uri {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawColor(Color.rgb(160, 40, 30))
        val f = File(context.cacheDir, "in_${w}x${h}_$orientation.jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        orientation?.let {
            ExifInterface(f).apply { setAttribute(ExifInterface.TAG_ORIENTATION, it.toString()) }.saveAttributes()
        }
        return Uri.fromFile(f)
    }

    @Test
    fun `opens a normal photo`() = runBlocking {
        val p = ImageTools.prepare(context, jpeg(800, 600), "food")
        assertEquals(800, p.bitmap.width)
        assertEquals(600, p.bitmap.height)
        assertTrue(p.file.exists() && p.file.length() > 0)
    }

    @Test
    fun `shrinks big photos and keeps the aspect ratio`() = runBlocking {
        val p = ImageTools.prepare(context, jpeg(4000, 3000), "food")
        assertEquals(1600, p.bitmap.width)
        assertEquals(1200, p.bitmap.height)
    }

    @Test
    fun `turns the photo upright by EXIF`() = runBlocking {
        val p = ImageTools.prepare(context, jpeg(1200, 900, ExifInterface.ORIENTATION_ROTATE_90), "body")
        assertEquals(900, p.bitmap.width)
        assertEquals(1200, p.bitmap.height)
    }

    /** PNG «без фона»: прозрачное модели видят чёрным, поэтому фото кладётся на светлую подложку. */
    @Test
    fun `puts a photo with a transparent background on a light backdrop`() = runBlocking {
        val b = Bitmap.createBitmap(300, 600, Bitmap.Config.ARGB_8888) // всё прозрачное
        Canvas(b).drawRect(100f, 100f, 200f, 500f, android.graphics.Paint().apply { color = Color.rgb(20, 20, 20) })
        val f = File(context.cacheDir, "cutout.png")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val p = ImageTools.prepare(context, Uri.fromFile(f), "body")
        assertTrue(!p.bitmap.hasAlpha())
        assertEquals(ImageTools.BACKDROP, p.bitmap.getPixel(5, 5))
        assertEquals(Color.rgb(20, 20, 20), p.bitmap.getPixel(150, 300))
        // В сохранённом JPEG фон тоже светлый, а не чёрный.
        val saved = android.graphics.BitmapFactory.decodeFile(p.file.path)
        assertTrue(Color.red(saved.getPixel(5, 5)) > 200)
    }

    @Test
    fun `explains what is wrong with a file that is not a picture`() = runBlocking {
        val f = File(context.cacheDir, "not_an_image.jpg").apply { writeText("hello") }
        try {
            ImageTools.prepare(context, Uri.fromFile(f), "food")
            fail("ожидалась ошибка")
        } catch (e: PhotoException) {
            assertTrue(e.message!!.contains("формат", ignoreCase = true))
        }
    }
}
