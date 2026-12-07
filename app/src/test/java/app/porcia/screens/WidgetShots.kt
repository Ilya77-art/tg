package app.porcia.screens

import android.app.Activity
import android.graphics.Color
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import app.porcia.data.StoredProfile
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.domain.ActivityLevel
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.Sex
import app.porcia.toUser
import app.porcia.widget.PlateWidget
import app.porcia.widget.WidgetDay
import app.porcia.widget.widgetText
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/** Виджет «Тарелка дня»: широкий и маленький, в светлой и тёмной теме лаунчера. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class WidgetShots {
    private val plan = NutritionCalculator.plan(
        StoredProfile(
            sex = Sex.FEMALE, age = 32, heightCm = 168.0, targetWeightKg = 62.0, activity = ActivityLevel.LIGHT,
            paceKgPerWeek = 0.5, startWeightKg = 74.0, startEpochDay = 0,
        ).toUser(70.4, 30.9),
    )

    private fun day(kcal: Double, p: Double, f: Double, c: Double) = WidgetDay.of(
        listOf(FoodEntryEntity(epochDay = 0, meal = Meal.LUNCH, name = "x", grams = 1.0, kcal = kcal, protein = p, fat = f, carbs = c, source = FoodSource.MANUAL)),
        plan,
    )

    @Test
    fun light() = shoot("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = shoot("dark")

    @Test
    fun overTargetReadsAsOver() {
        val t = widgetText(day(plan.targetKcal + 120.0, 50.0, 40.0, 200.0))
        assertEquals("Сверх нормы", t.label)
        assertEquals("+120", t.value)
    }

    private fun shoot(folder: String) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val d = context.resources.displayMetrics.density
        fun px(dp: Int) = (dp * d).roundToInt()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(0x6E, 0x7F, 0x86)) // как обои
            setPadding(px(16), px(16), px(16), px(16))
        }
        val today = day(1_096.0, 61.0, 38.0, 118.0)
        fun add(wide: Boolean, w: Int, h: Int) {
            val v = PlateWidget.build(context, today, wide).apply(activity, column)
            column.addView(v, LinearLayout.LayoutParams(px(w), px(h)).apply { bottomMargin = px(16) })
        }
        add(wide = true, w = 330, h = 120)
        add(wide = false, w = 150, h = 150)
        val empty = PlateWidget.build(context, WidgetDay.of(emptyList(), null), true).apply(activity, column)
        column.addView(empty, LinearLayout.LayoutParams(px(330), px(120)))
        activity.setContentView(FrameLayout(activity).apply {
            addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        column.captureRoboImage("build/screens/$folder/20_widget.png")
    }
}
