package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.ProductComposition
import app.porcia.ui.food.CompareScreen
import app.porcia.ui.food.CompareViewModel
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Два продукта рядом: цифры с полосками, короткий вывод, цена белка. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class CompareTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    private val skyr = ProductEntity(
        id = "4600000000901",
        name = "Скир натуральный",
        brand = "Северное молоко",
        kcal100 = 65.0, protein100 = 11.0, fat100 = 0.5, carbs100 = 4.0,
        servingGrams = 140.0,
        source = ProductSource.USER,
        micros = Nutrients.of(Nutrient.SUGARS to 4.0, Nutrient.SAT_FAT to 0.3, Nutrient.SODIUM to 40.0).encode(),
        composition = ProductComposition(ingredients = "Молоко нормализованное, закваска.", nova = 1).encode(),
    )
    private val yogurt = ProductEntity(
        id = "4600000000902",
        name = "Йогурт клубничный 2,5%",
        brand = "Весёлое утро",
        kcal100 = 105.0, protein100 = 3.0, fat100 = 2.5, carbs100 = 16.0,
        servingGrams = 125.0,
        source = ProductSource.USER,
        micros = Nutrients.of(Nutrient.SUGARS to 14.0, Nutrient.SAT_FAT to 1.6, Nutrient.SODIUM to 50.0).encode(),
        composition = ProductComposition(
            ingredients = "Молоко, сахар, клубника, крахмал модифицированный, загуститель пектин (Е440), краситель кармин (Е120), ароматизатор.",
            additives = listOf("en:e440", "en:e120"),
            nova = 4,
        ).encode(),
    )

    @Test
    fun compare() {
        runBlocking {
            app.container.diary.saveProduct(skyr)
            app.container.diary.saveProduct(yogurt)
        }
        val vm = CompareViewModel(app.container, skyr.id, yogurt.id)
        compose.setContent { PorciaTheme(darkTheme = dark) { CompareScreen(vm, {}) } }
        repeat(20) { if (vm.loading) { Thread.sleep(150); compose.mainClock.advanceTimeBy(250); compose.waitForIdle() } }
        assertNotNull(vm.b)
        shot("29_compare_main")
        vm.setPrice(0, price = "95", pack = "140")
        vm.setPrice(1, price = "55", pack = "125")
        compose.onNode(hasText("100 г продукта")).performScrollTo()
        shot("29b_compare_price")
        compose.onNode(hasText("На порцию")).performScrollTo().performClick()
        compose.onNode(hasText("Коротко")).performScrollTo()
        shot("29c_compare_portion")
    }

    @Test
    fun pickSecond() {
        runBlocking { app.container.diary.saveProduct(skyr) }
        val vm = CompareViewModel(app.container, skyr.id, null)
        compose.setContent { PorciaTheme(darkTheme = dark) { CompareScreen(vm, {}) } }
        settle()
        captureScreenRoboImage("build/screens/$folder/29d_compare_pick.png")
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

class LightCompareScreens : CompareTour(dark = false)

class DarkCompareScreens : CompareTour(dark = true)
