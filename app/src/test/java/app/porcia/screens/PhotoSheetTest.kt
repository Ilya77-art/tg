package app.porcia.screens

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.ImageTools
import app.porcia.data.StoredProfile
import app.porcia.data.db.Meal
import app.porcia.data.vision.FoodRecognition
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import app.porcia.domain.food.FoodRanking
import app.porcia.ui.MainNav
import app.porcia.ui.photo.PhotoState
import app.porcia.ui.photo.PhotoViewModel
import app.porcia.ui.sheet.CameraMode
import app.porcia.ui.sheet.Sheet
import app.porcia.ui.sheet.Sheets
import app.porcia.ui.theme.PorciaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Что видит человек после снимка в настоящем листе поверх дневника: еда, меню, чек. Лист с камерой
 * открывается первой страницей, поэтому слева в шапке — «×» (закрыть лист), а не «←».
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class PhotoSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    @Test
    fun foodResultClosesSheet() = check(CameraMode.FOOD, "Еда по фото") { vm, file ->
        val catalog = app.container.catalog
        vm.show(file, FoodRecognition(FoodRanking.rank(mapOf("borscht" to 0.62f, "gen_soup" to 0.4f), catalog)), 420)
    }

    @Test
    fun menuResultClosesSheet() = check(CameraMode.MENU, "Меню кафе") { vm, file ->
        vm.showPrinted(PhotoState.Menu(file, emptyList()))
    }

    @Test
    fun receiptResultClosesSheet() = check(CameraMode.RECEIPT, "Чек в кладовую") { vm, file ->
        vm.showPrinted(PhotoState.Receipt(file, null, emptyList()))
    }

    private fun check(mode: CameraMode, title: String, result: (PhotoViewModel, java.io.File) -> Unit) {
        seed()
        val sheets = Sheets()
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                MainNav(app.container, rememberNavController(), sheets = sheets)
            }
        }
        settle()
        compose.runOnUiThread { sheets.open(Sheet.Camera(LocalDate.now(), Meal.LUNCH, mode)) }
        settle()
        assertEquals("камера — первая страница листа", 1, sheets.depth)
        val file = runBlocking { ImageTools.save(app, page(), "food") }
        compose.runOnUiThread {
            // Та же модель, что у страницы листа: viewModel { } кладёт её в хранилище страницы.
            val vm = ViewModelProvider(sheets.stack.last())[PhotoViewModel::class.java]
            result(vm, file)
        }
        waitFor(title)
        assertTrue(
            "в шапке результата — «Закрыть»",
            compose.onAllNodes(hasContentDescription("Закрыть")).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "стрелки «Назад» нет",
            compose.onAllNodes(hasContentDescription("Назад")).fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun seed() = runBlocking {
        app.container.profileStore.save(
            StoredProfile(
                sex = Sex.FEMALE, age = 32, heightCm = 168.0, targetWeightKg = 62.0, activity = ActivityLevel.LIGHT,
                paceKgPerWeek = 0.5, startWeightKg = 74.0, startEpochDay = LocalDate.now().minusDays(10).toEpochDay(),
            ),
        )
    }

    private fun page(): Bitmap = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(250, 248, 242)) }

    private fun waitFor(text: String, timeoutMs: Long = 10_000) {
        val until = System.currentTimeMillis() + timeoutMs
        while (compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty()) {
            if (System.currentTimeMillis() > until) error("Не дождались «$text»")
            Thread.sleep(50)
            compose.mainClock.advanceTimeBy(100)
        }
        settle()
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

/** Страница листа для скриншотов: шапка как в настоящем листе — «×» на первой странице, без отступа сверху. */
@androidx.compose.runtime.Composable
internal fun InSheetPage(content: @androidx.compose.runtime.Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(
        app.porcia.ui.sheet.LocalSheetChrome provides app.porcia.ui.sheet.SheetChrome(root = true),
        content = content,
    )
}
