package app.porcia.ui.photo

import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Разбор фото готов: волна света по снимку, затем по одной — подписи блюд. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h320dp-xxhdpi")
class PhotoRevealShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sequence() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val photo = context.assets.open("dishes/borscht.webp").use { BitmapFactory.decodeStream(it) }.asImageBitmap()
        val labels = listOf(
            RevealLabel("borscht", "Борщ со сметаной · ≈245 ккал"),
            RevealLabel("bread", "Хлеб ржаной · ≈85 ккал"),
            RevealLabel("cutlet", "Котлета куриная · ≈210 ккал"),
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    Box {
                        Image(
                            photo,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(MaterialTheme.shapes.large),
                        )
                        PhotoReveal("test", labels)
                    }
                }
            }
        }
        listOf(160L to "a_wave", 420L to "b_wave_late", 640L to "c_labels", 1400L to "d_done").fold(0L) { at, (t, name) ->
            compose.mainClock.advanceTimeBy(t - at)
            compose.onRoot().captureRoboImage("build/screens/photo_reveal_$name.png")
            t
        }
    }
}
