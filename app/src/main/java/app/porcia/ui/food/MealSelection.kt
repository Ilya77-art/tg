package app.porcia.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.porcia.data.db.*
import app.porcia.domain.food.CatalogFood
import app.porcia.domain.food.Spread
import app.porcia.domain.food.portion
import app.porcia.ui.*
import app.porcia.ui.components.*
import app.porcia.ui.theme.LocalHues

internal fun CatalogFood.asProduct() = ProductEntity(
    id = "custom:catalog:$id", name = name, brand = null, kcal100 = kcal100, protein100 = protein100,
    fat100 = fat100, carbs100 = carbs100, servingGrams = portionGrams, source = ProductSource.USER,
    micros = micros.ifEmpty { null }, spread = Spread.of(this), recipe = template?.encode(),
)

internal class MealSelection {
    class Pick(val product: ProductEntity, initial: Double) {
        var text by mutableStateOf(fieldText(initial))
        val grams get() = parseNumber(text)?.takeIf { it in 0.1..10000.0 }
    }
    val picks = mutableStateListOf<Pick>()
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val ready get() = picks.isNotEmpty() && picks.all { it.grams != null } && !saving
    fun toggle(p: ProductEntity, last: Double? = null) {
        if (saving) return
        val old = picks.indexOfFirst { it.product.id == p.id }
        if (old >= 0) picks.removeAt(old)
        else picks.add(Pick(p, last ?: p.servingGrams?.takeIf { it in 0.1..10000.0 } ?: 100.0))
    }
    fun entries(day: Long, meal: Meal): List<FoodEntryEntity> {
        if (picks.any { it.grams == null }) return emptyList()
        return picks.map { it.product.portion(day, meal, requireNotNull(it.grams)) }
    }
    fun energy(): String {
        if (picks.any { it.grams == null }) return "Уточните вес"
        val kcal = picks.map { it.product.kcal100 * (it.grams ?: 0.0) / 100 to it.product.spread }
        return "${fmtApprox(kcal.sumOf { it.first }, Spread.ofSum(kcal))} ккал"
    }
}

@Composable
internal fun SelectProduct(selection: MealSelection, product: ProductEntity, toggle: () -> Unit) {
    val chosen = selection.picks.any { it.product.id == product.id }
    val cs = MaterialTheme.colorScheme
    IconButton(onClick = toggle, enabled = !selection.saving, modifier = Modifier.semantics { selected = chosen }) {
        Icon(if (chosen) PlateIcons.Check else PlateIcons.Plus,
            (if (chosen) "Снять выбор · " else "Выбрать · ") + product.name,
            Modifier.size(34.dp).background(if (chosen) cs.primary else cs.primaryContainer, CircleShape).padding(6.dp),
            tint = if (chosen) cs.onPrimary else cs.onPrimaryContainer)
    }
}

@Composable
internal fun SelectionBar(selection: MealSelection, meal: Meal, open: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(16.dp)).background(cs.primary)
        .clickable(role = Role.Button, onClickLabel = "Проверить порции", onClick = open)
        .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${meal.title} · выбрано ${selection.picks.size}", style = MaterialTheme.typography.titleMedium, color = cs.onPrimary)
            Text(selection.picks.joinToString(", ") { it.product.name }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = cs.onPrimary, style = MaterialTheme.typography.bodySmall)
        }
        Text(selection.energy(), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.titleSmall, color = cs.onPrimary)
        Icon(PlateIcons.ChevronRight, null, tint = cs.onPrimary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionSheet(selection: MealSelection, meal: Meal, onMeal: (Meal) -> Unit, close: () -> Unit, save: () -> Unit) {
    ModalBottomSheet(onDismissRequest = { if (!selection.saving) close() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        SelectionContent(selection, meal, onMeal, close, save)
    }
}

@Composable
internal fun SelectionContent(selection: MealSelection, meal: Meal, onMeal: (Meal) -> Unit, close: () -> Unit, save: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().heightIn(max = 690.dp).imePadding().background(cs.background).padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Порции", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = close, enabled = !selection.saving) { Text("Ещё продукты") }
        }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { MealChoice(meal, onMeal) }
            items(selection.picks, key = { it.product.id }) { pick ->
                val p = pick.product
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerLow).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DishThumb(p.name, catalogId = catalogIdOf(p.id), barcode = p.barcode, size = 40.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(p.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            pick.grams?.let { g ->
                                Text("${fmtApprox(p.kcal100 * g / 100, p.spread)} ккал", color = cs.primary, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        IconButton({ selection.toggle(p); if (selection.picks.isEmpty()) close() }, enabled = !selection.saving) {
                            Icon(PlateIcons.Close, "Убрать · ${p.name}")
                        }
                    }
                    Spacer(Modifier.height(9.dp))
                    GramField(pick.text, { if (!selection.saving) pick.text = it }, Modifier.fillMaxWidth(),
                        start = p.servingGrams ?: 100.0, foodName = p.name, serving = p.servingGrams)
                }
            }
        }
        val entries = selection.entries(0, meal)
        if (entries.isNotEmpty()) {
            MacroLegendInline(entries.sumOf { it.protein }, entries.sumOf { it.fat }, entries.sumOf { it.carbs })
        }
        selection.error?.let { Text(it, color = cs.error) }
        Button(onClick = save, enabled = selection.ready, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 52.dp)) {
            Text("В дневник · ${selection.energy()}")
        }
    }
}
