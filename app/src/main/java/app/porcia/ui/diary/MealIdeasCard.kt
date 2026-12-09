package app.porcia.ui.diary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.domain.food.IdeasPlan
import app.porcia.domain.food.MealIdea
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.Slot
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.LocalHues

val Slot.meal: Meal
    get() = when (this) {
        Slot.BREAKFAST -> Meal.BREAKFAST
        Slot.LUNCH -> Meal.LUNCH
        Slot.DINNER -> Meal.DINNER
        Slot.SNACK -> Meal.SNACK
    }

val Meal.slot: Slot
    get() = when (this) {
        Meal.BREAKFAST -> Slot.BREAKFAST
        Meal.LUNCH -> Slot.LUNCH
        Meal.DINNER -> Slot.DINNER
        Meal.SNACK -> Slot.SNACK
    }

/** Варианты и остаток, под который они подобраны. */
data class IdeasUi(val plan: IdeasPlan, val leftKcal: Double, val leftProtein: Double, val pantry: Int = 0)

/** «на ужин», «на перекус» — куда пойдёт вариант. */
private val Slot.into: String
    get() = when (this) {
        Slot.BREAKFAST -> "на завтрак"
        Slot.LUNCH -> "на обед"
        Slot.DINNER -> "на ужин"
        Slot.SNACK -> "на перекус"
    }

/** Строки дневника для варианта: каждая часть — отдельная запись, с витаминами, если они известны. */
fun MealIdea.entries(day: Long, meal: Meal, now: Long = System.currentTimeMillis()): List<FoodEntryEntity> =
    parts.mapIndexed { i, p ->
        FoodEntryEntity(
            epochDay = day,
            meal = meal,
            name = p.food.name,
            grams = p.grams,
            kcal = p.kcal,
            protein = p.protein,
            fat = p.fat,
            carbs = p.carbs,
            source = if (p.food.barcode != null) FoodSource.BARCODE else FoodSource.MANUAL,
            barcode = p.food.barcode,
            createdAt = now + i,
            micros = p.food.micros100?.let { Nutrients.decode(it).scaled(p.grams / 100).encode() },
            spread = p.food.spread,
        )
    }

/**
 * «Что съесть на оставшееся»: три варианта на ближайший приём пищи, каждый — одним нажатием в дневник.
 * Остаток калорий и белка — в подзаголовке, чтобы было видно, откуда взялись порции.
 */
@Composable
fun MealIdeasCard(ideas: IdeasUi, onAdd: (MealIdea) -> Unit, modifier: Modifier = Modifier, onPantry: (() -> Unit)? = null) {
    val hue = LocalHues.current.mint
    val plan = ideas.plan
    val leftKcal = ideas.leftKcal
    val leftProtein = ideas.leftProtein
    SectionCard(modifier, title = "Что съесть на оставшееся", icon = PlateIcons.Spark, hue = hue) {
        val protein = if (leftProtein >= 5) " и ${fmtInt(leftProtein)} г белка" else ""
        val how = if (plan.kcal < leftKcal - 20) {
            "${plan.slot.into.replaceFirstChar { it.uppercase() }} — около ${fmtInt(plan.kcal)} ккал, порции — под это."
        } else {
            "Варианты ${plan.slot.into}, порции — под остаток."
        }
        NoteText("Осталось ${fmtInt(leftKcal)} ккал$protein. $how")
        plan.ideas.forEachIndexed { i, idea ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            IdeaRow(idea, plan.slot, onAdd = { onAdd(idea) })
        }
        if (onPantry != null) {
            androidx.compose.material3.TextButton(onClick = onPantry, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (ideas.pantry > 0) "Дома · ${ideas.pantry} ${app.porcia.ui.plural(ideas.pantry, "продукт", "продукта", "продуктов")}" else "Что есть дома")
            }
        }
    }
}

@Composable
private fun IdeaRow(idea: MealIdea, slot: Slot, onAdd: () -> Unit) {
    val hue = LocalHues.current.mint
    val title = idea.parts.joinToString(" + ") { p ->
        val unit = p.food.unit
        if (unit != null) "${p.food.name} ${fmtInt(p.grams / unit)} шт." else "${p.food.name} ${fmtInt(p.grams)} г"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (idea.mine || idea.atHome) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (idea.atHome) IdeaBadge("Есть дома", LocalHues.current.sage)
                    if (idea.mine) IdeaBadge("Вы это едите", hue)
                }
                Spacer(Modifier.size(2.dp))
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                "${fmtInt(idea.kcal)} ккал · Б ${fmtInt(idea.protein)} · Ж ${fmtInt(idea.fat)} · У ${fmtInt(idea.carbs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        FilledTonalIconButton(
            onClick = onAdd,
            modifier = Modifier
                .size(44.dp)
                .semantics { contentDescription = "Добавить ${slot.into}: $title" },
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = hue.container, contentColor = hue.content),
        ) {
            Icon(PlateIcons.Plus, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun IdeaBadge(text: String, hue: app.porcia.ui.theme.Hue) {
    Surface(shape = RoundedCornerShape(6.dp), color = hue.container) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = hue.content,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
