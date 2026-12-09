package app.porcia.ui.diary

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.porcia.data.db.Meal
import app.porcia.domain.food.FoodCatalog
import app.porcia.domain.food.VoiceMeal
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Голос в строке поиска: строка во время речи и лист «Записать сказанное». */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xxhdpi")
class VoiceShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val catalog = FoodCatalog.parse(File("src/main/assets/foods.tsv").readText())

    private fun listening(dark: Boolean) {
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                val context = LocalContext.current
                val voice = remember { VoiceInput(context).apply { pretend("на обед гречка 200 грамм и две котлеты", 0.6f, 7_400) } }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Column(Modifier.align(Alignment.BottomCenter)) {
                        VoiceTranscript(voice.text, Modifier.padding(bottom = 12.dp))
                        VoiceBar(voice, onCancel = {}, onDone = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(900)
        compose.onRoot().captureRoboImage("build/screens/${if (dark) "dark" else "light"}/01v_voice_listening.png")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun sheet(dark: Boolean) {
        val result = VoiceMeal.understand("я на обед съел гречку 200 грамм, две котлеты и стакан морса", catalog)
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                var meal by remember { mutableStateOf(Meal.LUNCH) }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                VoiceSheet(result, meal, onMeal = { meal = it }, onAdd = {}, onSearch = {}, onRetry = {}, onDismiss = {})
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1200)
        captureScreenRoboImage("build/screens/${if (dark) "dark" else "light"}/01w_voice_sheet.png")
    }

    @Test fun listeningLight() = listening(false)
    @Test fun listeningDark() = listening(true)
    @Test fun sheetLight() = sheet(false)
    @Test fun sheetDark() = sheet(true)
}
