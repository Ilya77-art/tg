package app.porcia.ui.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Код прочитан: кадр замер, уголки на штрихкоде со вспышкой, рамка растёт в карточку, карточка. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h700dp-xxhdpi")
class ScanLockShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sequence() {
        // «Кадр»: тёплый стол и наклейка со штрихкодом чуть ниже центра.
        val w = 1179
        val h = 1500
        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(frame)
        c.drawColor(0xFF6E5A48.toInt())
        val p = Paint()
        p.color = 0xFFF4F1EA.toInt()
        c.drawRoundRect(330f, 640f, 850f, 940f, 24f, 24f, p)
        p.color = 0xFF1B1B1B.toInt()
        var x = 380f
        var i = 0
        while (x < 800f) {
            val bar = if (i % 3 == 0) 9f else 4f
            c.drawRect(x, 680f, x + bar, 880f, p)
            x += bar + if (i % 2 == 0) 6f else 10f
            i++
        }
        val hit = ScanHit("4607001234567", frame.asImageBitmap(), Rect(360f, 660f, 820f, 900f))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                val density = LocalDensity.current
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    val preview = Rect(0f, 0f, w.toFloat(), h.toFloat())
                    ScanLock(
                        hit,
                        preview = preview,
                        guide = Rect(118f, 525f, 1061f, 1035f),
                        card = productCardRect(w.toFloat(), 0f, density),
                        onDone = {},
                    )
                }
            }
        }
        listOf(0L to "a_frozen", 200L to "b_locked", 560L to "c_morph", 1200L to "d_card").fold(0L) { at, (t, name) ->
            compose.mainClock.advanceTimeBy(t - at)
            compose.onRoot().captureRoboImage("build/screens/scan_lock_$name.png")
            t
        }
    }
}
