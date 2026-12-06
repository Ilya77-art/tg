package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.StoredProfile
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import app.porcia.ui.AppRoot
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.math.sin

/**
 * Скриншоты экранов на JVM (Robolectric + Roborazzi), чтобы видеть дизайн без телефона.
 * Запуск: ./gradlew :app:recordRoborazziDebug --tests 'app.porcia.screens.*'
 * Картинки: app/build/screens/{light,dark}/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class ScreenshotTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"

    @Test
    fun tour() {
        seed()
        compose.setContent { PorciaTheme(darkTheme = dark) { AppRoot() } }
        settle()
        shot("01_diary")

        tapText("Кофе с молоком")
        screen("02b_entry_sheet")
        tapText("Сохранить")

        tapText("Фото еды")
        shot("03_photo")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()

        tapText("Вручную")
        shot("04_search")
        compose.onNode(hasSetTextAction()).performTextInput("суп")
        settle()
        shot("04b_search_query")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
        scroll()
        shot("02_diary_scrolled")

        tab("Прогресс")
        shot("05_progress")
        scroll(0.5f)
        shot("05b_progress_forecast")
        scroll(0.5f)
        shot("06_progress_scrolled")
        scroll()
        shot("07_progress_scrolled2")
        scroll()
        shot("07b_progress_scrolled3")

        tab("Тело")
        shot("08_body")
        scroll()
        shot("09_body_scrolled")
        scroll()
        shot("10_body_scrolled2")

        tab("Советы")
        shot("13_advice")
        scroll(0.6f)
        shot("14_advice_scrolled")
        scroll(0.6f)
        shot("15_advice_scrolled2")
        scroll(0.6f)
        shot("16_advice_scrolled3")
        scroll(0.6f)
        shot("17_advice_scrolled4")

        tab("Профиль")
        shot("11_profile")
        scroll()
        shot("12_profile_scrolled")
    }

    /** Первый запуск: профиля нет — показывается знакомство. */
    @Test
    fun onboarding() {
        // DataStore живёт в памяти процесса между тестами — анкету стираем явно.
        runBlocking { ApplicationProvider.getApplicationContext<PorciaApp>().container.profileStore.clear() }
        compose.setContent { PorciaTheme(darkTheme = dark) { AppRoot() } }
        settle()
        shot("00_onboarding")
    }

    private fun shot(name: String) {
        settle()
        compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
    }

    /** Весь экран со всеми окнами (нижние листы и диалоги — отдельные окна). */
    private fun screen(name: String) {
        settle()
        captureScreenRoboImage("build/screens/$folder/$name.png")
    }

    private fun settle() {
        repeat(4) {
            Thread.sleep(120)
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
    }

    private fun scroll(part: Float = 1f) {
        compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.78f, endY = bottom * (0.78f - 0.6f * part)) }
        settle()
    }

    private fun tapText(text: String) {
        compose.onAllNodes(hasText(text))[0].performClick()
        settle()
    }

    private fun tab(title: String) {
        compose.onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        settle()
    }

    private fun seed() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PorciaApp>()
        val c = app.container
        val today = LocalDate.now()
        val start = today.minusDays(56)
        c.profileStore.save(
            StoredProfile(
                sex = Sex.FEMALE,
                age = 32,
                heightCm = 168.0,
                targetWeightKg = 62.0,
                activity = ActivityLevel.LIGHT,
                paceKgPerWeek = 0.5,
                startWeightKg = 74.0,
                startEpochDay = start.toEpochDay(),
            ),
        )
        for (d in 0..56 step 1) {
            if (d % 7 == 3) continue // пропущенные дни, как в жизни
            val w = 74.0 - d * 0.068 + 0.35 * sin(d * 1.7)
            c.body.setWeight(start.plusDays(d.toLong()), Math.round(w * 10) / 10.0)
        }
        listOf(Triple(0L, 33.4, 74.0), Triple(28L, 32.0, 72.1), Triple(53L, 30.9, 70.4)).forEach { (d, pct, w) ->
            c.body.addMeasurement(
                BodyMeasurementEntity(
                    epochDay = start.plusDays(d).toEpochDay(), weightKg = w, neckCm = 33.0, waistCm = 84.0 - d * 0.1,
                    hipCm = 104.0 - d * 0.08, navyPercent = pct + 0.4, bmiPercent = pct - 0.8, photoPercent = null,
                    finalPercent = pct, photoPath = null, comment = null,
                ),
            )
        }
        // История питания за 4 недели.
        for (d in 1..27) {
            val day = today.minusDays(d.toLong()).toEpochDay()
            val kcal = 1650.0 + 260 * sin(d * 2.3) + if (d % 6 == 0) 450 else 0
            c.diary.add(entry(day, Meal.LUNCH, "Обед", 350.0, kcal, kcal * 0.075, kcal * 0.035, kcal * 0.11))
        }
        val t = today.toEpochDay()
        c.diary.addAll(
            listOf(
                entry(t, Meal.BREAKFAST, "Овсянка на молоке с бананом", 320.0, 352.0, 12.4, 9.1, 55.0, FoodSource.PHOTO),
                entry(t, Meal.BREAKFAST, "Кофе с молоком", 250.0, 58.0, 3.0, 3.2, 4.6),
                entry(t, Meal.LUNCH, "Борщ со сметаной", 350.0, 245.0, 9.8, 12.6, 22.4, FoodSource.PHOTO),
                entry(t, Meal.LUNCH, "Хлеб ржаной", 40.0, 86.0, 2.6, 0.5, 16.6),
                entry(t, Meal.LUNCH, "Котлета куриная", 110.0, 209.0, 19.6, 12.1, 6.0),
                entry(t, Meal.SNACK, "Творог 5%", 180.0, 216.0, 30.6, 9.0, 3.2, FoodSource.BARCODE),
            ),
        )
        listOf(
            ProductEntity("4607001234567", "Творог 5%", "Простоквашино", 120.0, 17.0, 5.0, 1.8, 180.0, ProductSource.OPEN_FOOD_FACTS),
            ProductEntity("custom:1", "Гречка отварная", null, 110.0, 4.2, 1.1, 21.3, 200.0, ProductSource.USER),
            ProductEntity("4600000000001", "Кефир 1%", "Домик в деревне", 40.0, 3.0, 1.0, 4.0, 250.0, ProductSource.OPEN_FOOD_FACTS),
        ).forEach { c.diary.saveProduct(it) }
    }

    private fun entry(
        day: Long, meal: Meal, name: String, grams: Double, kcal: Double, p: Double, f: Double, cb: Double,
        source: FoodSource = FoodSource.MANUAL,
    ) = FoodEntryEntity(epochDay = day, meal = meal, name = name, grams = grams, kcal = kcal, protein = p, fat = f, carbs = cb, source = source)
}

class LightScreens : ScreenshotTour(dark = false)

class DarkScreens : ScreenshotTour(dark = true)
