package app.porcia.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.RepeatStepButton
import app.porcia.ui.theme.PorciaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Кнопка «+»: короткое нажатие — один шаг при отпускании, удержание — повтор, касание с уводом — ничего. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class RepeatStepButtonTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val steps = mutableListOf<Int>()

    private fun button() {
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                RepeatStepButton(PlateIcons.Plus, "Больше", enabled = true, onStep = { steps += it })
            }
        }
    }

    @Test
    fun tapStepsOnceOnRelease() {
        button()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Больше").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(120)
        // Палец ещё на кнопке — шага пока нет: прокрутка, задевшая кнопку, ничего бы не изменила.
        assertEquals(emptyList<Int>(), steps)
        compose.onNodeWithContentDescription("Больше").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(100)
        assertEquals(listOf(0), steps)
    }

    @Test
    fun holdStartsRepeatingAfterPause() {
        button()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Больше").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(400)
        assertEquals(emptyList<Int>(), steps)
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithContentDescription("Больше").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(100)
        // Первый шаг — обычный, дальше — ускоряющийся повтор; отпускание не добавляет лишнего шага.
        assertEquals(0, steps.first())
        assertTrue(steps.size > 4)
        assertTrue(steps.drop(1).all { it >= 1 })
    }

    @Test
    fun touchDraggedAwayDoesNothing() {
        button()
        compose.onNodeWithContentDescription("Больше").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, height * 3f))
            up()
        }
        compose.waitForIdle()
        assertEquals(emptyList<Int>(), steps)
    }

    @Test
    fun accessibilityClickSteps() {
        button()
        compose.onNodeWithContentDescription("Больше").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf(0), steps)
    }
}
