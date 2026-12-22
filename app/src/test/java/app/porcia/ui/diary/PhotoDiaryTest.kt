package app.porcia.ui.diary

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import app.porcia.data.vision.ModelState
import app.porcia.ui.photo.PhotoScreen
import app.porcia.ui.photo.PhotoViewModel
import kotlinx.coroutines.flow.flowOf
import org.robolectric.RuntimeEnvironment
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
@Config(application = PorciaApp::class, sdk = [35], qualifiers = "w400dp-h792dp-xxhdpi")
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
        val ring = mutableStateOf(true)
        val dark = mutableStateOf(false)
        val empty = mutableStateOf(false)
        compose.setContent {
            PorciaTheme(darkTheme = dark.value) {
                val catalog = LocalContext.current.container.catalog
                var eaten by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    MainTopBar(
                        listOf(TopTab("Дневник", "diary"), TopTab("Прогресс", "progress"), TopTab("Тело", "body")),
                        0, {}, {},
                    ) { TopPill("Сегодня", "Сегодня", onClick = {}) }
                    val visible = if (empty.value) ui.copy(entries = emptyList()) else ui
                    val recent = remember(catalog) {
                        quickFoods(listOf(
                            QuickFood("Эспрессо", "Эспрессо", 30.0, 3.0, 0.1, 0.1, 0.3).entry(day.minusDays(1), Meal.BREAKFAST),
                            QuickFood("Кефир 2,5%", "Кефир 2,5%", 200.0, 106.0, 6.0, 5.0, 8.0).entry(day.minusDays(2), Meal.SNACK),
                        ), catalog)
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        item(key = "summary") { DaySummary(visible, plan, eaten = eaten, ring = ring.value) { eaten = !eaten } }
                        Meal.entries.forEachIndexed { index, meal ->
                            item(key = meal.name) {
                                val entries = visible.entries.filter { it.meal == meal }
                                val spacing = Modifier.padding(top = if (index == 0) 8.dp else 0.dp)
                                if (entries.isEmpty()) EmptyMealCard(meal, null, day, { added = meal }, {}, spacing)
                                else MealPhotoCard(meal, entries, emptySet(), {}, {}, { added = meal }, spacing)
                            }
                        }
                        if (!empty.value) item { QuickAddRow(recent, {}, {}, Modifier.padding(top = 10.dp)) }
                    }
                    DiarySearchBar({ method = "search" }, {}, { method = "photo" }, {})
                }
            }
        }
        compose.onNodeWithText("Завтрак").assertIsDisplayed()
        compose.onNodeWithText("Ужин").assertIsDisplayed()
        compose.onNodeWithContentDescription("Осталось 660", substring = true).assertExists()
        compose.onNodeWithText("Каша с ягодами, 250 г").assertIsDisplayed()
        capture("diary")
        compose.runOnIdle { dark.value = true }
        capture("dark")
        compose.runOnIdle { dark.value = false; empty.value = true }
        compose.onNodeWithText("Добавить снова").assertDoesNotExist()
        compose.onNodeWithText("Перекус").performClick()
        compose.runOnIdle { assertEquals(Meal.SNACK, added) }
        capture("empty")
        compose.runOnIdle { empty.value = false }
        compose.onNodeWithText("Завтрак").performClick()
        compose.onNodeWithText("Каша с ягодами").assertIsDisplayed()
        compose.onNodeWithText("Завтрак").performClick()

        compose.onNodeWithText("Найти продукт").performClick()
        compose.runOnIdle { assertEquals("search", method) }
        compose.onNodeWithContentDescription("Сфотографировать еду").performClick()
        compose.runOnIdle { assertEquals("photo", method) }
        compose.onNodeWithContentDescription("Добавить в обед").performClick()
        compose.runOnIdle { assertEquals(Meal.LUNCH, added); ring.value = false }
        compose.waitForIdle()
        capture("linear")
        compose.onNodeWithContentDescription("Осталось 660", substring = true).performClick()
        compose.onNodeWithContentDescription("Съедено", substring = true).assertExists()
    }

    @Test fun quickAddContainsOnlyRealFoodsInMostRecentPortions() {
        val catalog = RuntimeEnvironment.getApplication().container.catalog
        assertEquals(0, quickFoods(emptyList(), catalog).size)
        val day = LocalDate.of(2026, 12, 21)
        val milk = QuickFood("Молоко", "Молоко", 200.0, 96.0, 6.0, 5.0, 8.0).entry(day, Meal.LUNCH)
        val recent = quickFoods(listOf(milk.copy(createdAt = 1), milk.copy(grams = 250.0, createdAt = 2)), catalog)
        assertEquals(1, recent.size)
        assertEquals(250.0, recent.single().grams, 0.0)
    }

    @Test fun firstPhotoOffersManualSearchBeforeCameraAccess() {
        val container = RuntimeEnvironment.getApplication().container
        val initial = container.foodModelState
        try {
            container.foodModelState = flowOf(ModelState.Missing(0L, 320982376L))
            val vm = PhotoViewModel(container, LocalDate.of(2026, 12, 22), Meal.LUNCH)
            var manual = false
            compose.setContent {
                PorciaTheme(darkTheme = false) {
                    PhotoScreen(vm, onBack = {}, onDone = {}, onManual = { manual = true })
                }
            }
            compose.onNodeWithText("321 МБ", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Скачать по Wi-Fi").assertIsDisplayed()
            compose.onNodeWithText("Найти продукт вручную").performClick()
            compose.runOnIdle { assertEquals(true, manual) }
        } finally {
            container.foodModelState = initial
        }
    }

    private fun capture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/diary-previews").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
