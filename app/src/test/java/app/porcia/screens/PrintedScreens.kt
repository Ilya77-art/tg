package app.porcia.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.ImageTools
import app.porcia.data.StoredProfile
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.data.remote.RecipeFetcher
import app.porcia.data.vision.FoodRecognition
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import app.porcia.domain.food.FoodRanking
import app.porcia.domain.food.MenuText
import app.porcia.domain.food.PrintedFood
import app.porcia.domain.food.ReceiptText
import app.porcia.domain.food.RecipePage
import app.porcia.ui.food.LinkImport
import app.porcia.ui.food.ProductScreen
import app.porcia.ui.food.ProductState
import app.porcia.ui.food.ProductViewModel
import app.porcia.ui.food.RecipeScreen
import app.porcia.ui.food.RecipeViewModel
import app.porcia.ui.photo.PhotoScreen
import app.porcia.ui.photo.PhotoState
import app.porcia.ui.photo.PhotoViewModel
import app.porcia.ui.photo.ReceiptRow
import app.porcia.ui.profile.ProfileScreen
import app.porcia.ui.profile.ProfileViewModel
import app.porcia.ui.sheet.CameraMode
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.flow.first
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
 * Версия 2.9: меню кафе и чек по фото, рецепт по ссылке, порция «по ладони», обводка и мерка на фото,
 * память распознавания в профиле. Текст снимка на JVM не читается — подаём готовые строки.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class PrintedTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    @Test
    fun menu() {
        val lines = listOf(
            "САЛАТЫ",
            "Цезарь с курицей 250 г ........ 490 ₽",
            "листья салата, курица, пармезан, соус",
            "Греческий салат 220 г 390",
            "СУПЫ",
            "Борщ со сметаной 300/30 г  350 ₽",
            "Куриный суп с лапшой 300 мл 290 р.",
            "ГОРЯЧЕЕ",
            "Плов 280 г 420",
            "Паста карбонара 300 г 520",
            "ДЕСЕРТЫ",
            "Чизкейк 120 г 320",
        )
        val dishes = MenuText.estimate(MenuText.dishes(lines), app.container.catalog)
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.mode = CameraMode.MENU
        val file = runBlocking { ImageTools.save(app, page(), "food") }
        vm.showPrinted(PhotoState.Menu(file, dishes))
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        shot("40_menu")
        compose.onNode(hasText("Сначала лёгкие")).performClick()
        vm.toggleDish(dishes.first { it.dish.name.startsWith("Куриный") })
        settle()
        assertEquals(1, vm.items.size)
        compose.onNode(hasText("Добавить в дневник")).performScrollTo()
        shot("40b_menu_light_first")
    }

    @Test
    fun receipt() {
        val lines = listOf(
            "КАССОВЫЙ ЧЕК",
            "Приход",
            "1. Молоко ПРОСТОКВАШИНО паст.3,2% 930мл",
            "2 x 89,99 = 179,98",
            "2. Хлеб Бородинский 300г  45,00",
            "3. Бананы весовые",
            "0,856 кг x 99,90 = 85,51",
            "4. Сыр Российский 45% 200г  189,90",
            "5. Яйцо куриное С1 10шт  119,90",
            "6. Гречка ядрица 900г  109,90",
            "7. Пакет-майка  9,99",
            "ИТОГ =740,18",
            "Кассир Иванова А.",
        )
        val catalog = runBlocking { app.container.fullCatalog() }
        val rows = ReceiptText.items(lines).map { ReceiptRow(it, PrintedFood.match(it.name, catalog, raw = true)) }
        val qr = ReceiptText.parseQr("t=20261208T1932&s=740.18&fn=7380440700076549&i=41295&fp=2891450922&n=1")
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.mode = CameraMode.RECEIPT
        val file = runBlocking { ImageTools.save(app, page(), "food") }
        vm.showPrinted(PhotoState.Receipt(file, qr, rows))
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        shot("41_receipt")
        compose.onNode(hasText("Снять ещё раз")).performScrollTo()
        shot("41b_receipt_bottom")
        val picked = rows.count { it.picked && it.food != null }
        assertTrue(picked >= 5)
        vm.storeReceipt()
        repeat(20) { if (vm.state !is PhotoState.Stored) settle() }
        assertTrue(vm.state is PhotoState.Stored)
        shot("41c_receipt_stored")
        val pantry = runBlocking { app.container.pantry.items().first() }
        assertEquals(picked, pantry.size)
        assertEquals(2, pantry.first { it.product.name.lowercase().contains("молок") }.count)
    }

    @Test
    fun recipeLink() {
        app.container.recipeFetcher = object : RecipeFetcher() {
            override suspend fun fetch(link: String) = RecipePage.parse(
                """
                <script type="application/ld+json">
                {"@context":"https://schema.org","@type":"Recipe","name":"Сырники из творога","recipeYield":"3",
                 "recipeIngredient":["Творог 5% — 400 г","Яйцо куриное — 1 шт.","Мука пшеничная — 3 ст. л.",
                   "Сахар — 2 ст. л.","Масло подсолнечное — 2 ст. л.","Ванилин — на кончике ножа","Соль по вкусу"]}
                </script>
                """.trimIndent(),
            )!!
        }
        val vm = RecipeViewModel(app.container, null)
        compose.setContent { PorciaTheme(darkTheme = dark) { RecipeScreen(vm, {}, {}) } }
        vm.link = "https://example.ru/recipes/syrniki"
        shot("42_recipe_link")
        vm.importLink()
        repeat(20) { if (vm.linkState == LinkImport.Loading || vm.linkState == LinkImport.Idle) settle() }
        val done = vm.linkState as LinkImport.Done
        assertTrue(done.added >= 4)
        assertEquals("Сырники из творога", vm.name)
        assertEquals(3, vm.portions)
        shot("42b_recipe_link_done")
    }

    @Test
    fun handPortions() {
        runBlocking {
            app.container.profileStore.save(
                StoredProfile(Sex.FEMALE, 32, 168.0, 62.0, ActivityLevel.LIGHT, 0.5, 70.0, LocalDate.now().toEpochDay()),
            )
            app.container.diary.saveProduct(
                ProductEntity(
                    id = ProductEntity.CUSTOM_PREFIX + "catalog:chicken_breast",
                    name = "Куриная грудка отварная",
                    brand = null,
                    kcal100 = 137.0,
                    protein100 = 29.8,
                    fat100 = 1.8,
                    carbs100 = 0.5,
                    servingGrams = 150.0,
                    source = ProductSource.USER,
                ),
            )
        }
        val vm = ProductViewModel(app.container, LocalDate.now(), Meal.LUNCH, ProductEntity.CUSTOM_PREFIX + "catalog:chicken_breast", null)
        compose.setContent { PorciaTheme(darkTheme = dark) { ProductScreen(vm, {}, {}) } }
        repeat(20) { if (vm.state !is ProductState.Ready) settle() }
        compose.onNode(hasText("Ладонь", substring = true)).performScrollTo().performClick()
        settle()
        compose.onNode(hasText("весы точнее", substring = true)).performScrollTo()
        shot("43_product_hand")
    }

    @Test
    fun photoTools() {
        val file = runBlocking { ImageTools.save(app, page(Color.rgb(236, 226, 210)), "food") }
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.show(file, FoodRecognition(FoodRanking.rank(mapOf("borscht" to 0.62f, "shchi" to 0.08f), app.container.catalog)), 400)
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        shot("44_photo_tools")
        compose.onNode(hasText("Обвести пропущенное")).performScrollTo().performClick()
        settle()
        captureScreenRoboImage("build/screens/$folder/44b_photo_lasso.png")
    }

    @Test
    fun photoMeasure() {
        val file = runBlocking { ImageTools.save(app, page(Color.rgb(236, 226, 210)), "food") }
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.show(file, FoodRecognition(FoodRanking.rank(mapOf("borscht" to 0.62f, "shchi" to 0.08f), app.container.catalog)), 400)
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        settle()
        compose.onNode(hasText("Мерка: карта или вилка")).performScrollTo().performClick()
        settle()
        captureScreenRoboImage("build/screens/$folder/44c_photo_measure.png")
    }

    @Test
    fun profileLearning() {
        runBlocking {
            app.container.profileStore.save(
                StoredProfile(Sex.MALE, 35, 180.0, 78.0, ActivityLevel.MODERATE, 0.5, 86.0, LocalDate.now().toEpochDay()),
            )
            val diary = app.container.diary
            repeat(3) { diary.rememberPhotoChoice(listOf(FoodRanking.choiceKey("buckwheat")), listOf("p_bulgur")) }
            diary.rememberPhotoChoice(listOf(FoodRanking.choiceKey("shchi")), listOf("borscht"))
            diary.rememberPhotoChoice(listOf(FoodRanking.choiceKey("borscht")), listOf("borscht"))
            repeat(14) { diary.rememberPhoto(FloatArray(8) { i -> (i + it) / 10f }, listOf("borscht")) }
        }
        val vm = ProfileViewModel(app.container)
        compose.setContent { PorciaTheme(darkTheme = dark) { ProfileScreen(vm) } }
        settle()
        val learning = vm.learning!!
        assertEquals(14, learning.photos)
        // «Борщ → Борщ» — не исправление: модель угадала.
        assertEquals(2, learning.rows.size)
        compose.onNode(hasText("Распознавание учится")).performScrollTo()
        compose.onNode(hasText("Забыть всё")).performScrollTo()
        shot("45_profile_learning")
        vm.forget(learning.rows.first())
        settle()
        assertEquals(1, vm.learning!!.rows.size)
        assertEquals(1, runBlocking { app.container.diary.photoCorrections() }.size)
    }

    private fun shot(name: String) {
        settle()
        compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
    }

    private fun settle() {
        repeat(6) {
            Thread.sleep(120)
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
    }

    /** Лист бумаги со строками-полосками: на JVM текст не читается, снимок нужен только как превью. */
    private fun page(bg: Int = Color.rgb(250, 248, 242)): Bitmap {
        val b = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(bg)
        val p = Paint().apply { color = Color.rgb(90, 84, 76) }
        for (i in 0 until 9) {
            val y = 50f + i * 48f
            c.drawRect(60f, y, 60f + 380f - (i * 37 % 160), y + 14f, p)
            c.drawRect(620f, y, 740f, y + 14f, p)
        }
        return b
    }
}

class LightPrintedScreens : PrintedTour(dark = false)

class DarkPrintedScreens : PrintedTour(dark = true)
