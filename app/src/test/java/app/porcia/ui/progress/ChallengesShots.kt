package app.porcia.ui.progress

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.porcia.domain.Challenge
import app.porcia.domain.ChallengeKind
import app.porcia.domain.Challenges
import app.porcia.domain.Eaten
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Карточка челленджей: идущие, законченный, предложения и окно выбора. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class ChallengesShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun light() = shoot(dark = false)

    @Test
    @Config(qualifiers = "+night")
    fun dark() = shoot(dark = true)

    private val today = 20_000L

    private fun day(protein: Double = 0.0, vararg names: Pair<String, Double>) =
        listOf(Eaten("Обед", 300.0, 600.0, protein)) + names.map { (n, g) -> Eaten(n, g, 50.0, 0.0) }

    private fun state(): Pair<ChallengesUi, ChallengesUi> {
        val byDay = mapOf(
            today - 6 to day(120.0, "Помидор" to 150.0, "Яблоко" to 180.0, "Огурец" to 120.0),
            today - 5 to day(95.0, "Салат из огурцов" to 200.0),
            today - 4 to day(118.0, "Кола" to 330.0),
            today - 3 to day(125.0, "Борщ" to 300.0, "Банан" to 150.0, "Морковь" to 200.0),
            today - 2 to day(112.0, "Яблоко" to 200.0, "Груша" to 180.0, "Капуста тушёная" to 150.0),
            // today - 1 — ничего не записано
            today to day(62.0, "Яблоко" to 180.0, "Огурец" to 70.0),
        )
        val p = { c: Challenge -> Challenges.progress(c, byDay, today, 1700, 110) }
        val active = ChallengesUi(
            active = listOf(
                p(Challenge(ChallengeKind.PROTEIN, today - 4, 7)),
                p(Challenge(ChallengeKind.VEGGIES, today - 6, 14)),
                p(Challenge(ChallengeKind.NO_SWEET_DRINKS, today - 6, 7)),
            ),
            completed = 2,
        )
        val empty = ChallengesUi()
        return active to empty
    }

    private fun shoot(dark: Boolean) {
        val (active, empty) = state()
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ChallengesCard(active, onStart = { _, _ -> }, onStop = {}, onFinish = {}, onRepeat = {})
                    ChallengesCard(empty, onStart = { _, _ -> }, onStop = {}, onFinish = {}, onRepeat = {})
                }
            }
        }
        settle()
        val folder = if (dark) "dark" else "light"
        compose.onRoot().captureRoboImage("build/screens/$folder/07c_challenges.png")
        if (!dark) {
            compose.onNodeWithText("25 г клетчатки").performClick()
            settle()
            compose.onRoot().captureRoboImage("build/screens/$folder/07d_challenge_start.png")
        }
    }

    private fun settle() = repeat(6) {
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
    }
}
