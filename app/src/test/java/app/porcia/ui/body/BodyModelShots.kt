package app.porcia.ui.body

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.porcia.domain.body.TestShapes
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 3D-модель тела: прошлый замер пунктиром, кольца зон. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class BodyModelShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun model() = shoot(dark = false)

    @Test
    @Config(qualifiers = "+night")
    fun modelDark() = shoot(dark = true)

    private fun shoot(dark: Boolean) {
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
                    BodyModelCard(
                        title = "3D-модель · 8 дек",
                        shape = TestShapes.shape(waist = 0.94),
                        previous = TestShapes.shape(),
                        previousLabel = "10 нояб",
                    )
                }
            }
        }
        repeat(10) {
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
        }
        val folder = if (dark) "dark" else "light"
        compose.onRoot().captureRoboImage("build/screens/$folder/08d_body_model.png")
        if (!dark) {
            listOf("Анфас" to "08e_body_model_front", "Профиль" to "08f_body_model_side").forEach { (view, name) ->
                compose.onNodeWithText(view).performClick()
                repeat(6) {
                    compose.mainClock.advanceTimeBy(500)
                    compose.waitForIdle()
                }
                compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
            }
        }
    }
}
