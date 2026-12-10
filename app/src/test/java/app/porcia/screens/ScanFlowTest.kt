package app.porcia.screens

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.StoredProfile
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.ui.MainNav
import app.porcia.ui.sheet.Sheet
import app.porcia.ui.sheet.Sheets
import app.porcia.ui.scan.ScanScreen
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Сканирование штрихкода без камеры: лист сканера поверх дневника, переход после распознанного
 * кода (тот же, что вызывает камера), карточка продукта и запись в дневник.
 * Ручной ввод кода здесь не проверить: окна-диалоги с полем ввода в Robolectric не доходят до покоя.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class ScanFlowTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()
    private val code = "4607001234567"

    @Test
    fun scannedCodeOpensProductAndAddsToDiary() {
        seed()
        runBlocking {
            app.container.diary.saveProduct(
                ProductEntity(code, "Творог 5%", "Простоквашино", 120.0, 17.0, 5.0, 1.8, 180.0, ProductSource.OPEN_FOOD_FACTS, composition = "{}"),
            )
        }
        lateinit var nav: NavHostController
        val sheets = Sheets()
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                nav = rememberNavController()
                MainNav(app.container, nav, sheets = sheets)
            }
        }
        settle()
        val today = LocalDate.now()
        compose.runOnUiThread { sheets.open(Sheet.Scan(today, Meal.SNACK)) }
        waitForText("Ввести цифры")

        compose.runOnUiThread { sheets.replaceTop(Sheet.Product(today, Meal.SNACK, barcode = code)) }
        waitForText("Добавить в дневник", substring = true)
        shot("30_scan_product")
        assertEquals("сканер заменён карточкой: одна страница в листе", 1, sheets.depth)
        assertEquals("diary", nav.currentDestination?.route)

        compose.onAllNodes(hasText("Добавить в дневник", substring = true))[0].performClick()
        // Подсказка строки поиска зависит от ширины («Поиск, голос…» или «Поиск еды…»).
        waitForText("Поиск", substring = true)
        val entries = runBlocking { app.container.diary.entries(today).first() }
        val added = entries.single { it.name == "Творог 5%" }
        assertEquals(FoodSource.BARCODE, added.source)
        assertEquals(code, added.barcode)
    }

    /** Камера разрешена, но запустить её нельзя (в Robolectric камер нет): вместо падения — запасные пути. */
    @Test
    fun scannerSurvivesCameraFailure() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        compose.setContent { PorciaTheme(darkTheme = false) { ScanScreen(onBack = {}, onCode = {}) } }
        waitForText("Сфотографировать штрихкод", timeoutMs = 30_000)
        shot("31_scan_camera_failed")
    }

    private fun seed() = runBlocking {
        app.container.profileStore.save(
            StoredProfile(
                sex = Sex.FEMALE, age = 32, heightCm = 168.0, targetWeightKg = 62.0, activity = ActivityLevel.LIGHT,
                paceKgPerWeek = 0.5, startWeightKg = 74.0, startEpochDay = LocalDate.now().minusDays(10).toEpochDay(),
            ),
        )
    }

    /** Часы двигаем вручную: бесконечная анимация индикатора загрузки иначе не даст дождаться покоя. */
    private fun waitForText(text: String, timeoutMs: Long = 10_000, substring: Boolean = false) {
        val until = System.currentTimeMillis() + timeoutMs
        while (compose.onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().isEmpty()) {
            if (System.currentTimeMillis() > until) {
                shot("debug_timeout")
                error("Не дождались «$text»")
            }
            Thread.sleep(50)
            compose.mainClock.advanceTimeBy(100)
        }
        settle()
    }

    private fun shot(name: String) {
        settle()
        compose.onRoot().captureRoboImage("build/screens/light/$name.png")
    }

    private fun settle() {
        compose.mainClock.autoAdvance = false
        repeat(4) {
            Thread.sleep(120)
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
    }
}
