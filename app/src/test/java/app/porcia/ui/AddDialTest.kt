package app.porcia.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.diary.AddMethod
import app.porcia.ui.theme.PorciaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** «+» на панели: нажать и выбрать, нажать-провести-отпустить, закрыть тапом мимо. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class AddDialTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var picked: AddMethod? = null
    private lateinit var dial: AddDialState

    private fun setUp() {
        compose.setContent {
            PorciaTheme {
                dial = rememberAddDialState()
                var origin by remember { mutableStateOf(Offset.Zero) }
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter)) {
                        Spacer(Modifier.weight(2f))
                        AddSlot(dial, { origin }, Modifier.weight(1f).height(80.dp))
                        Spacer(Modifier.weight(2f))
                    }
                    AddDialLayer(
                        dial,
                        listOf(
                            AddOption(AddMethod.BARCODE, "Штрихкод", PlateIcons.Barcode, null),
                            AddOption(AddMethod.PHOTO, "Фото еды", PlateIcons.Camera, null),
                            AddOption(AddMethod.MANUAL, "Вручную", PlateIcons.Pencil, null),
                        ),
                        showButton = true,
                        onPick = { picked = it },
                        onOrigin = { origin = it },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun tapOpensAndOptionPicks() {
        setUp()
        compose.onNodeWithContentDescription("Добавить еду").performClick()
        compose.waitForIdle()
        assertTrue(dial.isOpen)
        compose.onNodeWithText("Штрихкод").performClick()
        compose.waitForIdle()
        assertEquals(AddMethod.BARCODE, picked)
        assertFalse(dial.isOpen)
    }

    @Test
    fun pressDragReleasePicksInOneMove() {
        setUp()
        compose.onNodeWithContentDescription("Добавить еду").performTouchInput {
            down(center)
            // Вверх — к «Фото еды» (90°, радиус 120 dp и подъём 20 dp).
            val step = Offset(0f, -(120.dp.toPx() + 20.dp.toPx())) / 8f
            repeat(8) {
                moveBy(step)
                advanceEventTime(16)
            }
        }
        compose.waitForIdle()
        assertEquals(1, dial.hovered)
        compose.onNodeWithContentDescription("Закрыть").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(AddMethod.PHOTO, picked)
        assertFalse(dial.isOpen)
    }

    @Test
    fun dragToNothingClosesWithoutPicking() {
        setUp()
        compose.onNodeWithContentDescription("Добавить еду").performTouchInput {
            down(center)
            repeat(6) {
                moveBy(Offset(-12.dp.toPx(), 0f))
                advanceEventTime(16)
            }
            up()
        }
        compose.waitForIdle()
        assertNull(picked)
        assertFalse(dial.isOpen)
    }

    @Test
    fun tapOnScrimCloses() {
        setUp()
        compose.onNodeWithContentDescription("Добавить еду").performClick()
        compose.waitForIdle()
        assertTrue(dial.isOpen)
        compose.onRoot().performTouchInput { click(Offset(width * 0.5f, height * 0.2f)) }
        compose.waitForIdle()
        assertFalse(dial.isOpen)
        assertNull(picked)
    }
}
