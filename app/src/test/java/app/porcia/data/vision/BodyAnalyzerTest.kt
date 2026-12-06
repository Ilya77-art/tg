package app.porcia.data.vision

import android.graphics.Bitmap
import android.graphics.Color
import app.porcia.domain.body.PhotoMeasure
import app.porcia.domain.body.PhotoView
import app.porcia.domain.body.Silhouette
import app.porcia.domain.body.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BodyAnalyzerTest {

    /** Причина под текстом ошибки: исходная ошибка, одной строкой — её можно прислать как есть. */
    @Test
    fun `reason names the root error in one line`() {
        val root = IllegalStateException("Graph has errors:\nCalculator::Open() failed")
        assertEquals("IllegalStateException: Graph has errors:", BodyAnalyzer.reason(RuntimeException("wrapper", root)))
        assertEquals("OutOfMemoryError", BodyAnalyzer.reason(OutOfMemoryError()))
    }

    /**
     * Обрезанное фото 761 px шириной MediaPipe не мог отдать маску («ImageFrame must store data
     * contiguously»): кадр для модели дополняется до ширины, кратной 16, а фото не сдвигается.
     */
    @Test
    fun `pads the frame to a width the model can return a mask for`() {
        val photo = Bitmap.createBitmap(761, 1600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(237, 234, 228))
            for (y in 0 until height) setPixel(width - 1, y, Color.rgb(10, 120, 200))
            setPixel(100, 200, Color.RED)
        }
        val frame = BodyAnalyzer.alignWidth(photo)
        assertEquals(768, frame.width)
        assertEquals(1600, frame.height)
        assertEquals(Color.RED, frame.getPixel(100, 200))
        assertEquals(Color.rgb(10, 120, 200), frame.getPixel(767, 800)) // повтор крайнего столбца

        val camera = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        assertSame(camera, BodyAnalyzer.alignWidth(camera))
    }

    /** Маска шире фото (кадр дополнен): разметка остаётся размером с фото, линии — на своих местах. */
    @Test
    fun `overlay keeps the photo size when the mask is wider`() {
        val photo = Bitmap.createBitmap(761, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val mask = Silhouette(768, 1600, BooleanArray(768 * 1600))
        val m = PhotoMeasure.Ok(PhotoView.SIDE, 8.5, 10, 1540, null, Span(640, 250, 520), Span(800, 200, 480))
        val out = BodyOverlay.draw(photo, mask, m)
        assertEquals(761, out.width)
        assertEquals(1600, out.height)
        assertEquals(0xFFA5472B.toInt(), out.getPixel(385, 640)) // линия талии там же, где на маске
    }
}
