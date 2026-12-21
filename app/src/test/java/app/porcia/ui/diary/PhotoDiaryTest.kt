package app.porcia.ui.diary

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.porcia.PorciaApp
import app.porcia.container
import app.porcia.data.db.Meal
import app.porcia.domain.BmrMethod
import app.porcia.domain.GoalType
import app.porcia.domain.NutritionPlan
import app.porcia.ui.MainTopBar
import app.porcia.ui.TopPill
import app.porcia.ui.TopTab
import app.porcia.ui.theme.PorciaTheme
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Реальные компоненты дневника с фиксированными записями для сравнения двух видов сводки. */
@RunWith(RobolectricTestRunner::class)
@Config(application = PorciaApp::class, sdk = [35], qualifiers = "w400dp-h870dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoDiaryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bothSummariesAndMealActions() {
        val day = LocalDate.of(2026, 12, 22)
        val plan = NutritionPlan(GoalType.MAINTAIN, 1500, BmrMethod.MIFFLIN, 2000, 2000,
            2000, 0, 0.0, 120, 70, 220, null, null, emptyList())
        val meals = listOf(
            QuickFood("Каша", "Каша с ягодами", 250.0, 396.0, 17.0, 12.0, 55.0).entry(day, Meal.BREAKFAST),
            QuickFood("Суп", "Суп с чечевицей", 300.0, 432.0, 27.0, 10.0, 59.0).entry(day, Meal.LUNCH),
            QuickFood("Рыба", "Рыба с фасолью", 280.0, 512.0, 43.0, 22.0, 35.0).entry(day, Meal.DINNER),
        )
        val ui = DiaryUi(day, meals, plan)
        var added: Meal? = null
        var method = ""
        val ring = mutableStateOf(false)
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                val catalog = LocalContext.current.container.catalog
                var eaten by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    MainTopBar(
                        listOf(TopTab("Дневник", "diary"), TopTab("Прогресс", "progress"), TopTab("Тело", "body")),
                        0, {}, {},
                    ) { TopPill("Сегодня", "Сегодня", onClick = {}) }
                    DaySummary(ui, plan, eaten = eaten, ring = ring.value) { eaten = !eaten }
                    meals.forEach { entry ->
                        MealPhotoCard(
                            entry.meal, listOf(entry), emptySet(), {}, {}, { added = entry.meal },
                            Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    QuickAddRow(quickFoods(emptyList(), catalog), {}, {}, Modifier.padding(top = 8.dp))
                    Spacer(Modifier.weight(1f))
                    DiarySearchBar({ method = "search" }, {}, { method = "photo" }, {})
                }
            }
        }
        compose.onNodeWithText("Завтрак").assertIsDisplayed()
        compose.onNodeWithText("Ужин").assertIsDisplayed()
        compose.onNodeWithContentDescription("Осталось 660", substring = true).assertExists()
        capture("photo")
        compose.onNodeWithText("Найти продукт").performClick()
        compose.runOnIdle { assertEquals("search", method) }
        compose.onNodeWithText("Сфотографировать еду").performClick()
        compose.runOnIdle { assertEquals("photo", method) }
        compose.onNodeWithContentDescription("Добавить в обед").performClick()
        compose.runOnIdle { assertEquals(Meal.LUNCH, added); ring.value = true }
        compose.waitForIdle()
        capture("ring")
        compose.onNodeWithContentDescription("Осталось 660", substring = true).performClick()
        compose.onNodeWithContentDescription("Съедено", substring = true).assertExists()
    }

    private fun capture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/diary-previews").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
