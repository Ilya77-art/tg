package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.ui.food.PantryScanScreen
import app.porcia.ui.food.PantryScanViewModel
import app.porcia.ui.food.PantryScreen
import app.porcia.ui.food.PantryViewModel
import app.porcia.ui.food.ScanRow
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Кладовая: что дома, что из этого приготовить, и сканирование покупок подряд. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class PantryTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    private fun product(code: String, name: String, brand: String?, k: Double, p: Double, f: Double, c: Double) = ProductEntity(
        id = code, name = name, brand = brand,
        kcal100 = k, protein100 = p, fat100 = f, carbs100 = c,
        servingGrams = null, source = ProductSource.USER,
    )

    private val home = listOf(
        product("4600000000951", "Крупа гречневая ядрица", "Мистраль", 313.0, 12.6, 3.3, 57.1) to 1,
        product("4600000000952", "Яйца куриные С1", "Окское", 157.0, 12.7, 11.5, 0.7) to 2,
        product("4600000000953", "Филе грудки куриное охлаждённое", "Петелинка", 110.0, 23.6, 1.9, 0.4) to 1,
        product("4600000000954", "Свёкла столовая", null, 42.0, 1.5, 0.1, 8.8) to 3,
        product("4600000000955", "Капуста белокочанная", null, 27.0, 1.8, 0.1, 4.7) to 1,
        product("4600000000956", "Творог 5%", "Простоквашино", 121.0, 17.0, 5.0, 1.8) to 2,
    )

    @Test
    fun pantry() {
        runBlocking {
            home.forEach { (p, n) ->
                app.container.diary.saveProduct(p)
                app.container.pantry.add(p.id, n)
                Thread.sleep(2) // порядок «последнее сверху»
            }
        }
        val vm = PantryViewModel(app.container)
        var scanning by mutableStateOf(false)
        val scan = PantryScanViewModel(app.container)
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                if (scanning) PantryScanScreen(scan, {}, {}, {}) else PantryScreen(vm, {}, {}, {})
            }
        }
        settle()
        shot("32_pantry")
        compose.onNode(hasText("Крупа гречневая", substring = true)).performScrollTo()
        shot("32b_pantry_list")

        // Сканирование подряд: два известных кода, один повтор и один незнакомый.
        scanning = true
        settle()
        scan.onCode("4600000000953")
        settle()
        scan.onCode("4600000000956")
        settle()
        scan.onCode("4600000000953")
        scan.onCode("4600000000999")
        settle()
        shot("32c_pantry_scan")
        assertEquals(ScanRow.State.ADDED, scan.rows.first { it.code == "4600000000953" }.state)
        assertEquals(2, scan.rows.first { it.code == "4600000000953" }.count)
        assertTrue(scan.rows.first { it.code == "4600000000999" }.state != ScanRow.State.ADDED)
        val chicken = runBlocking { app.container.pantry.entry("4600000000953") }
        assertEquals(3, chicken?.count)
    }

    @Test
    fun empty() {
        val vm = PantryViewModel(app.container)
        compose.setContent { PorciaTheme(darkTheme = dark) { PantryScreen(vm, {}, {}, {}) } }
        settle()
        shot("32d_pantry_empty")
    }

    private fun shot(name: String) {
        settle()
        compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
    }

    private fun settle() {
        repeat(6) {
            Thread.sleep(150)
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
    }
}

class LightPantryScreens : PantryTour(dark = false)

class DarkPantryScreens : PantryTour(dark = true)
