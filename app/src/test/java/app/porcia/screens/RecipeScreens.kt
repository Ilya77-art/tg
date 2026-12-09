package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.db.Meal
import app.porcia.domain.food.Recipe
import app.porcia.ui.food.IngredientHit
import app.porcia.ui.food.ProductScreen
import app.porcia.ui.food.ProductState
import app.porcia.ui.food.ProductViewModel
import app.porcia.ui.food.RecipeScreen
import app.porcia.ui.food.RecipeViewModel
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Свой рецепт: ингредиенты из справочника, вес готового, порции — и карточка блюда для записи порциями. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class RecipeTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    private fun RecipeViewModel.put(query: String, grams: String): IngredientHit {
        val hit = runBlocking { find(query) }.first()
        toggle(hit)
        setGrams(lines.last().key, grams)
        return hit
    }

    @Test
    fun recipe() {
        val vm = RecipeViewModel(app.container, null)
        var saved: String? = null
        var productVm by mutableStateOf<ProductViewModel?>(null)
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                val p = productVm
                if (p == null) RecipeScreen(vm, {}, { saved = it }) else ProductScreen(p, {}, {}, onEditRecipe = {})
            }
        }
        shot("28_recipe_empty")

        vm.name = "Плов с курицей"
        val picks = listOf("рис крупа" to "300", "куриное филе" to "500", "морковь" to "200", "лук репчатый" to "150", "масло подсолнечное" to "40")
            .map { (q, g) -> vm.put(q, g) }
        assertEquals("Рис белый (сухой)", picks.first().name)
        vm.cooked = "1600"
        vm.portions = 4
        shot("28b_recipe_filled")
        compose.onNode(hasText("На 100 г готового")).performScrollTo()
        shot("28c_recipe_totals")

        val r = vm.recipe
        assertEquals(5, r.ingredients.size)
        assertEquals(400.0, r.portionGrams, 0.01)
        assertTrue(r.kcal100 > 80 && r.kcal100 < 250)

        // Лист выбора: начали вводить — свои продукты и справочник, уже добавленное с галочкой.
        compose.onNode(hasText("Ещё ингредиент")).performScrollTo().performClick()
        settle()
        compose.onNode(hasSetTextAction() and hasText("Продукт или блюдо")).performTextInput("морк")
        settle()
        captureScreenRoboImage("build/screens/$folder/28d_recipe_sheet.png")
        compose.onNode(hasText("Готово")).performClick()
        settle()

        compose.onNode(hasText("Сохранить и выбрать порцию")).performClick()
        settle()
        val id = saved ?: error("рецепт не сохранился")
        val product = runBlocking { app.container.diary.product(id) }!!
        assertNotNull(Recipe.decode(product.recipe))
        assertEquals(400.0, product.servingGrams!!, 0.01)

        val pvm = ProductViewModel(app.container, LocalDate.now(), Meal.LUNCH, id, null)
        productVm = pvm
        repeat(20) { if (pvm.state !is ProductState.Ready) { Thread.sleep(150); compose.mainClock.advanceTimeBy(250); compose.waitForIdle() } }
        assertEquals("400", pvm.grams)
        shot("28e_recipe_product")
        compose.onNode(hasText("Изменить рецепт")).performScrollTo()
        shot("28f_recipe_product_ingredients")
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

class LightRecipeScreens : RecipeTour(dark = false)

class DarkRecipeScreens : RecipeTour(dark = true)
