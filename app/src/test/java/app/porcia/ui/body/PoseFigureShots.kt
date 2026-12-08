package app.porcia.ui.body

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Силуэты-подсказки «Анфас» и «Боком» крупно и в натуральную величину. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class PoseFigureShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun figures() = shoot(dark = false)

    @Test
    @Config(qualifiers = "+night")
    fun figuresDark() = shoot(dark = true)

    private fun shoot(dark: Boolean) {
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        PoseFigure(BodySlot.FRONT, Modifier.size(150.dp, 228.dp))
                        PoseFigure(BodySlot.SIDE, Modifier.size(150.dp, 228.dp))
                    }
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        PoseFigure(BodySlot.FRONT, Modifier.size(54.dp, 82.dp))
                        PoseFigure(BodySlot.SIDE, Modifier.size(54.dp, 82.dp))
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/screens/${if (dark) "dark" else "light"}/08c_body_pose_figures.png")
    }
}
