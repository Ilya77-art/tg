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
import app.porcia.data.db.*
import app.porcia.domain.food.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
                        item { WeekLinks("На неделю", "Список") {} }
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

    private val tuesday = LocalDate.of(2026, 12, 22).toEpochDay()
    private fun sample() = PlannedFood(1, tuesday, Meal.BREAKFAST, "custom:kasha", "Овсянка с ягодами",
        250.0, 110.0, 4.0, 2.0, 19.0, "fib=2", Recipe(listOf(
            Recipe.Ingredient("Овсяные хлопья", 120.0, 350.0, 13.0, 6.0, 61.0, "catalog:oats"),
            Recipe.Ingredient("Молоко", 300.0, 50.0, 3.0, 2.0, 5.0),
            Recipe.Ingredient("Малина", 100.0, 48.0, 0.8, 0.4, 9.0),
        ), 500.0, 2).encode(), 0.1)

    @Test fun listUsesCookedYieldAndCountsPackagesSeparately() {
        val oats = ProductEntity("custom:catalog:oats", "Геркулес", null, 350.0, 13.0, 6.0, 61.0,
            60.0, ProductSource.USER)
        val rows = listOf(sample(), sample().copy(id = 2, grams = 125.0),
            sample().copy(id = 3, recipe = null, name = "  МОЛОКО ", grams = 100.0))
        val list = groceries(rows, listOf(PantryItem(oats, 2, 0)))
        val flakes = list.single { it.name == "Овсяные хлопья" }
        assertEquals(2, flakes.packages)
        assertEquals(90.0, flakes.grams, .001)
        assertEquals(325.0, list.single { it.name == "Молоко" }.grams, .001)
        val week = Week(rows, list, listOf(GroceryNote(monday(tuesday), flakes.key, null, true)))
        assertEquals(2, week.left)
        assertEquals(false, week.copyText().contains(flakes.name))
    }

    @Test fun menuSurvivesReopeningAndDoesNotInflateDiary() {
        val context = RuntimeEnvironment.getApplication()
        val name = "week-test.db"
        fun database() = androidx.room.Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_5_6).build()
        runBlocking(Dispatchers.IO) {
            val seed = database()
            seed.foodDao().insert(sample().copy(epochDay = tuesday - 1).asEntry())
            seed.close()
            // Оставляем схему версии 5 и реальную запись дневника.
            val sqlite = context.openOrCreateDatabase(name, 0, null)
            sqlite.execSQL("DROP TABLE grocery_notes")
            sqlite.execSQL("DROP TABLE planned_foods")
            sqlite.version = 5
            sqlite.close()

            val db = database()
            val start = monday(tuesday)
            val ids = db.weekDao().save(sample().copy(id = 0), listOf(tuesday, tuesday + 1, tuesday))
            assertEquals(2, ids.size)
            val key = groceries(listOf(sample())).first().key
            db.weekDao().put(GroceryNote(start, key, null, true))
            db.weekDao().put(GroceryNote(start, "extra:1", "Хлеб", true))
            db.close()
            val again = database()
            try {
                val dao = again.weekDao()
                assertEquals(1, again.foodDao().all().size)
                assertEquals(2, dao.notes(start).first().size)
                assertEquals(2, dao.menu(start).first().size)
                assertEquals(0, dao.menu(start + 7).first().size)
                val updated = dao.byId(ids.first())!!.copy(grams = 300.0)
                dao.save(updated, listOf(tuesday))
                assertEquals("Хлеб", dao.notes(start).first().single().label)
                assertEquals(null, dao.confirm(ids.last(), tuesday))
                val logged = dao.confirm(ids.first(), tuesday)
                assertEquals(null, dao.confirm(ids.first(), tuesday))
                val diary = again.foodDao().all()
                assertEquals(2, diary.size)
                val entry = diary.single { it.id == logged }
                assertEquals("fib=6", entry.micros)
                assertEquals(330.0, entry.kcal, .001)
                assertEquals(0.1, entry.spread, .001)
                dao.discard(ids.last())
                assertEquals(0, dao.menu(start).first().size)
                assertEquals(2, again.foodDao().all().size)
            } finally { again.close() }
        }
    }

    @Test fun plannedMealHasSeparateEditAndLogActions() {
        val row = sample().copy(epochDay = app.porcia.ui.diaryToday().toEpochDay())
        var edits = 0
        var logs = 0
        compose.setContent {
            PorciaTheme(darkTheme = false) { PlannedLine(row, { edits++ }, { logs++ }) }
        }
        compose.onNodeWithText("В меню · Овсянка с ягодами").performClick()
        compose.runOnIdle { assertEquals(1, edits); assertEquals(0, logs) }
        compose.onNodeWithText("В дневник").performClick()
        compose.runOnIdle { assertEquals(1, edits); assertEquals(1, logs) }
    }

    @Test fun switchMenuAndCheckGroceries() {
        val base = sample()
        val pantry = listOf(PantryItem(ProductEntity("custom:catalog:oats", "Овсяные хлопья", null,
            350.0, 13.0, 6.0, 61.0, 60.0, ProductSource.USER), 1, 0))
        val rows = listOf(base, base.copy(id = 2, epochDay = tuesday + 1),
            base.copy(id = 3, meal = Meal.LUNCH, recipe = null, name = "Суп из чечевицы", grams = 350.0, kcal100 = 97.0,
                protein100 = 6.0, fat100 = 2.0, carbs100 = 13.7, spread = .15),
            base.copy(id = 4, meal = Meal.DINNER, recipe = null, name = "Лосось на гриле", grams = 200.0, kcal100 = 214.0,
                protein100 = 23.0, fat100 = 13.5, carbs100 = 0.0, spread = .15),
            base.copy(id = 5, meal = Meal.DINNER, recipe = null, name = "Зелёная фасоль", grams = 170.0, kcal100 = 31.0,
                protein100 = 1.8, fat100 = 0.2, carbs100 = 5.5, spread = 0.0))
        val list = groceries(rows, pantry)
        var picked: PlannedFood? = null
        var logged: PlannedFood? = null
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                var basket by remember { mutableStateOf(false) }
                var date by remember { mutableLongStateOf(tuesday) }
                var notes by remember { mutableStateOf(listOf(GroceryNote(monday(tuesday), "extra:1", "Хлеб на закваске", false))) }
                WeekPage(date, basket, Week(rows, list, notes), 2000, emptyList(), emptyList(), pantry,
                    {}, { date = it }, { basket = it }, {}, { picked = it }, { logged = it },
                    { n -> notes = notes.filterNot { it.itemKey == n.itemKey } + n }, { notes = notes - it }, today = LocalDate.ofEpochDay(tuesday))
            }
        }
        compose.onNodeWithText(base.name).performClick()
        compose.runOnIdle { assertEquals(base, picked) }
        capture("menu")
        compose.onNodeWithContentDescription("В дневник · Овсянка с ягодами").performClick()
        compose.runOnIdle { assertEquals(base, logged) }
        compose.onNodeWithText("Покупки").performClick()
        compose.onNodeWithText("Молоко").performClick()
        compose.onNodeWithText("Осталось 6 из 7").assertIsDisplayed()
        capture("shopping")
        compose.onNodeWithText("Меню недели").performClick()
        compose.onNodeWithContentDescription("Следующая неделя").performClick()
        compose.onNodeWithText("Что приготовим?").assertIsDisplayed()
    }

    @Test fun lookupBothSourcesAndSearchPackagedProducts() {
        val app = RuntimeEnvironment.getApplication().container
        val assets = RuntimeEnvironment.getApplication().assets
        val ext = "barcodes/barcodes-usda.bin"
        if (assets.list("barcodes")?.contains("barcodes-usda.bin") == true) {
            val first = java.io.DataInputStream(assets.open(ext)).use { it.skipBytes(16); it.readLong() }
            val gtin = first.toString().padStart(12, '0')
            val imported = requireNotNull(app.barcodes.lookup(gtin))
            assertEquals(true, imported.usda && imported.hasNutrition)
            assertEquals(first, imported.gtin)
            assertEquals(true, app.barcodes.size > 2353805)
            val hits = runBlocking { app.packaged.find("простоквашино кефир") }
            assertEquals(true, hits.any { it.id == "4690502001238" })
            assertEquals(true, hits.all { it.source == ProductSource.OPEN_FOOD_FACTS })
            println("Проверены оба источника. Всего штрихкодов ${app.barcodes.size}")
        }
    }

    private fun capture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/diary-previews").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
