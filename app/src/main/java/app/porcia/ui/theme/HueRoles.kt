package app.porcia.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import app.porcia.data.db.Meal
import app.porcia.domain.advice.AdviceArea
import app.porcia.domain.food.NutrientGroup
import app.porcia.domain.food.NutrientStatus

/** Приём пищи → оттенок: утро — шафран, обед — шалфей, вечер — слива, перекус — мята. */
val Meal.hue: Hue
    @Composable @ReadOnlyComposable
    get() = LocalHues.current.let {
        when (this) {
            Meal.BREAKFAST -> it.saffron
            Meal.LUNCH -> it.sage
            Meal.DINNER -> it.plum
            Meal.SNACK -> it.mint
        }
    }

val NutrientGroup.hue: Hue
    @Composable @ReadOnlyComposable
    get() = LocalHues.current.let {
        when (this) {
            NutrientGroup.CARBS -> it.sage
            NutrientGroup.FATS -> it.saffron
            NutrientGroup.MINERALS -> it.mint
            NutrientGroup.VITAMINS -> it.clay
            NutrientGroup.OTHER -> it.plum
        }
    }

val AdviceArea.hue: Hue
    @Composable @ReadOnlyComposable
    get() = LocalHues.current.let {
        when (this) {
            AdviceArea.HEALTH -> it.clay
            AdviceArea.FOOD -> it.sage
            AdviceArea.MOVE -> it.berry
            AdviceArea.TRACK -> it.saffron
            AdviceArea.REST -> it.plum
        }
    }

/** Оценка нутриента: норма — шалфей, почти — шафран, мало — глина, перебор — слива. Рядом всегда слово. */
val NutrientStatus.hue: Hue
    @Composable @ReadOnlyComposable
    get() = LocalHues.current.let {
        when (this) {
            NutrientStatus.GOOD -> it.sage
            NutrientStatus.CLOSE -> it.saffron
            NutrientStatus.LOW -> it.clay
            NutrientStatus.OVER, NutrientStatus.ABOVE_UPPER -> it.plum
            NutrientStatus.NONE -> it.berry
        }
    }
