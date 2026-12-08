package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.ProductComposition
import app.porcia.ui.food.AdditivesScreen
import app.porcia.ui.food.ProductAnalysis
import app.porcia.ui.food.ProductScreen
import app.porcia.ui.food.ProductState
import app.porcia.ui.parseNumber
import app.porcia.data.remote.OpenFoodFactsClient
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import app.porcia.ui.food.ProductViewModel
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Карточка продукта с оценкой вредности, составом и добавками; справочник добавок. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class CompositionTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    private val sausage = ProductEntity(
        id = "4600000000123",
        name = "Колбаса варёная «Докторская»",
        brand = "Мясной двор",
        kcal100 = 257.0,
        protein100 = 12.8,
        fat100 = 22.2,
        carbs100 = 1.5,
        servingGrams = null,
        source = ProductSource.OPEN_FOOD_FACTS,
        micros = Nutrients.of(Nutrient.SUGARS to 0.5, Nutrient.SAT_FAT to 8.5, Nutrient.SODIUM to 880.0).encode(),
        composition = ProductComposition(
            ingredients = "Свинина, говядина, вода питьевая, яйца куриные, молоко сухое обезжиренное, соль поваренная пищевая, " +
                "сахар, стабилизатор трифосфаты (Е451), регулятор кислотности ацетаты натрия, усилитель вкуса глутамат натрия, " +
                "антиокислитель аскорбиновая кислота, фиксатор окраски нитрит натрия, мускатный орех.",
            additives = listOf("en:e451", "en:e262", "en:e621", "en:e300", "en:e250"),
            nova = 4,
            novaMarkers = listOf("en:e621", "en:e451"),
            allergens = listOf("en:eggs", "en:milk"),
            traces = listOf("en:soybeans", "en:mustard"),
            analysis = listOf("en:palm-oil-free", "en:non-vegan", "en:non-vegetarian"),
            categories = listOf("en:meats", "en:prepared-meats", "en:sausages"),
        ).encode(),
    )

    @Test
    fun productHarm() {
        runBlocking { app.container.diary.saveProduct(sausage) }
        val vm = ProductViewModel(app.container, LocalDate.now(), Meal.LUNCH, sausage.id, null)
        compose.setContent { PorciaTheme(darkTheme = dark) { ProductScreen(vm, {}, {}) } }
        repeat(40) { if (vm.analysis !is ProductAnalysis.Ready) { Thread.sleep(250); compose.mainClock.advanceTimeBy(250); compose.waitForIdle() } }
        assertTrue(vm.analysis is ProductAnalysis.Ready)
        settle()
        shot("25_product_harm")
        compose.onNode(hasText("Почему такая оценка")).performScrollTo()
        shot("25b_product_reasons")
        compose.onNode(hasText("Что хорошо")).performScrollTo()
        shot("25c_product_reasons_more")
        compose.onNode(hasText("Может содержать следы")).performScrollTo()
        shot("25d_product_composition")
        compose.onNode(hasText("Добавки · 5")).performScrollTo()
        shot("25e_product_additives")

        val harm = (vm.analysis as ProductAnalysis.Ready).harm
        assertTrue(harm.value >= 61)
        vm.openAdditive = harm.additives.first { it.code == "E250" }
        settle()
        captureScreenRoboImage("build/screens/$folder/26_additive_sheet.png")
    }

    /** Штрихкод, у которого в базе только название: форма с примерным КБЖУ похожих продуктов. */
    @Test
    fun productNameOnly() {
        // Сеть «не отвечает» — название и оценка берутся из офлайн-базы.
        app.container.diary.off = OpenFoodFactsClient(
            OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("offline") }).build(),
        )
        val vm = ProductViewModel(app.container, LocalDate.now(), Meal.SNACK, null, "4600080282004")
        compose.setContent { PorciaTheme(darkTheme = dark) { ProductScreen(vm, {}, {}) } }
        repeat(80) { if (vm.state !is ProductState.Form) { Thread.sleep(250); compose.mainClock.advanceTimeBy(250); compose.waitForIdle() } }
        assertTrue(vm.state is ProductState.Form)
        assertTrue(vm.name.startsWith("Халва"))
        assertTrue((parseNumber(vm.kcal) ?: 0.0) > 400)
        shot("28_product_name_only")
    }

    @Test
    fun productNotFoundFinder() {
        // Кода нет нигде; по названию Open Food Facts отдаёт два сырка с КБЖУ.
        val search = """{"products":[
            {"code":"4607000000011","product_name_ru":"Сырок глазированный ванильный 26%","brands":"Б.Ю. Александров",
             "nutriments":{"energy-kcal_100g":413,"proteins_100g":8.5,"fat_100g":26,"carbohydrates_100g":35,"sugars_100g":32}},
            {"code":"4607000000028","product_name_ru":"Сырок творожный глазированный с ванилином","brands":"Ростагроэкспорт",
             "nutriments":{"energy-kcal_100g":407,"proteins_100g":8,"fat_100g":24.5,"carbohydrates_100g":39}}]}"""
        app.container.diary.off = OpenFoodFactsClient(
            OkHttpClient.Builder().addInterceptor(
                Interceptor { chain ->
                    val url = chain.request().url
                    val (code, body) = if (url.encodedPath.contains("search")) 200 to search else 404 to """{"status":0}"""
                    okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("")
                        .body(okhttp3.ResponseBody.create(null, body)).build()
                },
            ).build(),
        )
        val vm = ProductViewModel(app.container, LocalDate.now(), Meal.SNACK, null, "4699999999990")
        compose.setContent { PorciaTheme(darkTheme = dark) { ProductScreen(vm, {}, {}) } }
        repeat(80) { if (vm.state !is ProductState.Form) { Thread.sleep(250); compose.mainClock.advanceTimeBy(250); compose.waitForIdle() } }
        assertTrue(vm.state is ProductState.Form)
        assertTrue(vm.showFinder)
        vm.finderQuery = "сырок глазированный"
        vm.findSimilar()
        repeat(80) { if (vm.finder !is app.porcia.ui.food.SimilarState.Done) { Thread.sleep(150); compose.mainClock.advanceTimeBy(150); compose.waitForIdle() } }
        val done = vm.finder as app.porcia.ui.food.SimilarState.Done
        assertTrue(done.items.first().name.startsWith("Сырок глазированный"))
        vm.useSimilar(done.items.first())
        assertTrue(vm.name.startsWith("Сырок"))
        assertTrue(parseNumber(vm.kcal) == 413.0)
        shot("28b_product_finder")
    }

    @Test
    fun additivesBook() {
        val book = app.container.additives
        compose.setContent { PorciaTheme(darkTheme = dark) { AdditivesScreen(book, onBack = {}) } }
        settle()
        shot("27_additives_book")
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

class LightCompositionScreens : CompositionTour(dark = false)

class DarkCompositionScreens : CompositionTour(dark = true)
