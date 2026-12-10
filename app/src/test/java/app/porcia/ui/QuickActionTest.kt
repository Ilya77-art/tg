package app.porcia.ui

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.QuickAction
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

/** Ярлыки на значке: открывают нужный экран и выполняются один раз. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class QuickActionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private val sheets = app.porcia.ui.sheet.Sheets()
    private var pending by mutableStateOf<QuickAction?>(null)

    private fun open(action: QuickAction) {
        val container = ApplicationProvider.getApplicationContext<PorciaApp>().container
        pending = action
        // Мигающий курсор в окне веса не даёт Compose «успокоиться» — время ведём сами.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PorciaTheme {
                nav = rememberNavController()
                MainNav(container, nav, quick = pending, onQuickHandled = { pending = null }, sheets = sheets)
            }
        }
        repeat(6) { compose.mainClock.advanceTimeBy(400) }
    }

    @Test
    fun intentActionsMap() {
        assertEquals(QuickAction.BARCODE, QuickAction.from(Intent("app.porcia.action.BARCODE")))
        assertNull(QuickAction.from(Intent(Intent.ACTION_MAIN)))
        assertNull(QuickAction.from(null))
    }

    @Test
    fun photoShortcutOpensCameraOverDiary() {
        open(QuickAction.PHOTO)
        // Камера открывается листом поверх дневника, а не отдельным экраном.
        assertEquals("diary", nav.currentDestination?.route)
        assertTrue(sheets.visible)
        assertTrue(sheets.top is app.porcia.ui.sheet.Sheet.Camera)
        assertNull(pending)
    }

    @Test
    fun weighShortcutOpensWeightDialog() {
        open(QuickAction.WEIGH)
        assertEquals("progress", nav.currentDestination?.route)
        // Окно веса открыто: Прогресс принял запрос (поле в фокусе с мигающим курсором, поэтому
        // узлы не опрашиваем — в Robolectric мигание не даёт тесту дождаться покоя).
        assertFalse(ViewModelProvider(compose.activity)[MainNavViewModel::class.java].weighNow.value)
        assertNull(pending)
    }
}
