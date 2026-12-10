package app.porcia.ui.diary

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.FoodCatalog
import app.porcia.domain.food.Leftover
import app.porcia.domain.food.MealIdeas
import app.porcia.domain.food.Slot
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** «Что съесть на оставшееся»: ужин со своим блюдом и вечерний перекус. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class MealIdeasShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun light() = shoot(dark = false)

    @Test
    @Config(qualifiers = "+night")
    fun dark() = shoot(dark = true)

    private fun shoot(dark: Boolean) {
        val file = File("src/main/assets/foods.tsv").takeIf { it.exists() } ?: File("app/src/main/assets/foods.tsv")
        val foods = MealIdeas.catalogFoods(FoodCatalog.parse(file.readText()))
        val mine = MealIdeas.mineFromDiary(
            List(3) { MealIdeas.Logged("Гречка с курицей", 300.0, 420.0, 32.0, 11.0, 46.0, Slot.DINNER) },
        )
        val dinnerLeft = Leftover(560.0, 42.0, 18.0, 60.0)
        val dinner = MealIdeas.plan(dinnerLeft, 18, setOf(Slot.BREAKFAST, Slot.LUNCH), foods, mine)!!
        val snackLeft = Leftover(230.0, 24.0, 8.0, 20.0)
        // Дома творог и яйца: советы поднимают их и помечают «Есть дома».
        val home = foods.map { f -> if (f.name.startsWith("Творог") || f.name.startsWith("Яйц")) f.copy(atHome = true) else f }
        val snack = MealIdeas.plan(snackLeft, 21, setOf(Slot.BREAKFAST, Slot.LUNCH, Slot.DINNER), home, emptyList())!!
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MealIdeasCard(IdeasUi(dinner, dinnerLeft.kcal, dinnerLeft.protein), onAdd = {})
                    MealIdeasCard(IdeasUi(snack, snackLeft.kcal, snackLeft.protein, pantry = 4), onAdd = {}, onPantry = {})
                }
            }
        }
        repeat(4) {
            compose.mainClock.advanceTimeBy(300)
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("build/screens/${if (dark) "dark" else "light"}/02c_meal_ideas.png")
    }
}
