package app.porcia.ui.diary

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.domain.BmrMethod
import app.porcia.domain.GoalType
import app.porcia.domain.NutritionPlan
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Дуги КБЖУ как в макете: 1 166 из 1 470 ккал, жиры на грамм больше нормы (спокойно); в центре — остаток и съеденное (≈); день с заметным перебором. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class DayArcsShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun light() = shoot(dark = false)

    @Test
    @Config(qualifiers = "+night")
    fun dark() = shoot(dark = true)

    private fun shoot(dark: Boolean) {
        val plan = NutritionPlan(
            goal = GoalType.values().first(), bmr = 1400, bmrMethod = BmrMethod.values().first(), tdee = 1900, formulaTdee = 1900,
            targetKcal = 1470, dailyDelta = 430, actualPaceKgPerWeek = 0.4, proteinG = 107, fatG = 46, carbsG = 157,
            weeksToGoal = 20, goalDate = null, notes = emptyList(),
        )
        fun e(kcal: Double, p: Double, f: Double, c: Double, spread: Double = 0.0) = FoodEntryEntity(
            epochDay = LocalDate.now().toEpochDay(), meal = Meal.BREAKFAST, name = "x", grams = 100.0,
            kcal = kcal, protein = p, fat = f, carbs = c, source = FoodSource.MANUAL, spread = spread,
        )
        val full = DiaryUi(entries = listOf(e(1166.0, 78.0, 47.0, 108.0)), plan = plan)
        val morning = DiaryUi(entries = listOf(e(410.0, 15.0, 12.0, 60.0, spread = 0.25)), plan = plan) // завтрак по фото
        val heavy = DiaryUi(entries = listOf(e(1720.0, 90.0, 62.0, 170.0)), plan = plan)
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top = 8.dp)) {
                    DayArcs(full, plan)
                    ArcLegend(full, plan, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                    DayArcs(morning, plan, eaten = true)
                    ArcLegend(heavy, plan, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                }
            }
        }
        repeat(8) {
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("build/screens/${if (dark) "dark" else "light"}/01z_day_arcs.png")
    }
}
