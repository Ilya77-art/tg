package app.porcia.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import app.porcia.ui.components.SwipeToDelete
import app.porcia.ui.theme.PorciaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Жест «смахнуть, чтобы удалить»: порог по расстоянию или по скорости, возврат и нажатие после него. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class SwipeToDeleteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var deleted = 0
    private var clicked = 0

    private fun row() {
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                Column {
                    SwipeToDelete(onDelete = { deleted++ }) {
                        Text(
                            "Строка",
                            Modifier.fillMaxWidth().height(64.dp).clickable { clicked++ },
                        )
                    }
                }
            }
        }
    }

    @Test
    fun fastFlickDeletesEvenOverShortDistance() {
        row()
        // 30% ширины, но быстро — это взмах, а не сомнение.
        compose.onNodeWithText("Строка").performTouchInput { swipeLeft(startX = right - 10f, endX = right - 10f - width * 0.3f, durationMillis = 60) }
        compose.waitForIdle()
        assertEquals(1, deleted)
    }

    @Test
    fun quickBrushOverShortDistanceDoesNotDelete() {
        row()
        // Палец быстро чиркнул вбок на 12% — это случайность при прокрутке, а не решение удалить.
        compose.onNodeWithText("Строка").performTouchInput { swipeLeft(startX = right - 10f, endX = right - 10f - width * 0.12f, durationMillis = 30) }
        compose.waitForIdle()
        assertEquals(0, deleted)
    }

    @Test
    fun slowDragShortOfHalfSnapsBack() {
        row()
        // 45% и остановка — ещё не за серединой: строка возвращается.
        compose.onNodeWithText("Строка").performTouchInput {
            down(centerRight - Offset(10f, 0f))
            repeat(9) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 40) }
            repeat(4) { moveBy(Offset(0f, 0f), delayMillis = 40) }
            up()
        }
        compose.waitForIdle()
        assertEquals(0, deleted)
    }

    @Test
    fun longSlowDragPastThresholdDeletes() {
        row()
        compose.onNodeWithText("Строка").performTouchInput {
            down(centerRight - Offset(10f, 0f))
            repeat(12) { moveBy(Offset(-width * 0.05f, 0f), delayMillis = 40) }
            // Остановились перед отпусканием: скорость около нуля, решает расстояние (60%).
            repeat(4) { moveBy(Offset(0f, 0f), delayMillis = 40) }
            up()
        }
        compose.waitForIdle()
        assertEquals(1, deleted)
    }

    @Test
    fun shortSlowDragSnapsBackAndRowStaysClickable() {
        row()
        compose.onNodeWithText("Строка").performTouchInput {
            down(centerRight - Offset(10f, 0f))
            repeat(4) { moveBy(Offset(-width * 0.04f, 0f), delayMillis = 50) }
            repeat(4) { moveBy(Offset(0f, 0f), delayMillis = 40) }
            up()
        }
        compose.waitForIdle()
        assertEquals(0, deleted)
        // После возврата обычное нажатие снова открывает запись, а не начинает новый жест.
        compose.onNodeWithText("Строка").performClick()
        compose.waitForIdle()
        assertEquals(1, clicked)
        assertEquals(0, deleted)
    }

    @Test
    fun accessibilityActionDeletes() {
        row()
        val node = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].single()
        assertEquals("Удалить", action.label)
        compose.runOnIdle { action.action() }
        compose.waitForIdle()
        assertEquals(1, deleted)
    }
}
