package app.porcia.ui.food

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.porcia.AppContainer
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.food.CatalogFood
import app.porcia.domain.food.KeyboardLayout
import app.porcia.domain.food.Spread
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.fmtKcal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Что можно выбрать: свой продукт или блюдо справочника. */
@Immutable
data class IngredientHit(
    /** id своего продукта или «catalog:<id>» для справочника. */
    val ref: String,
    val name: String,
    val kcal100: Double,
    val protein100: Double,
    val fat100: Double,
    val carbs100: Double,
    /** Сколько обычно кладут, г — с этого начинается строка. */
    val grams: Double,
    val mine: Boolean,
    val catalogId: String? = null,
    val barcode: String? = null,
)

internal fun ProductEntity.asIngredient() = IngredientHit(
    ref = id, name = name, kcal100 = kcal100, protein100 = protein100, fat100 = fat100, carbs100 = carbs100,
    grams = servingGrams?.takeIf { it > 0 } ?: 100.0, mine = true, catalogId = catalogIdOf(id), barcode = barcode,
)

internal fun CatalogFood.asIngredient() = IngredientHit(
    ref = CATALOG_REF + id, name = name, kcal100 = kcal100, protein100 = protein100, fat100 = fat100, carbs100 = carbs100,
    grams = portionGrams.takeIf { it > 0 } ?: 100.0, mine = false, catalogId = id,
)

internal const val CATALOG_REF = "catalog:"

/** Картинка ингредиента по ссылке: блюдо справочника, свой продукт из справочника или упаковка. */
internal fun thumbOf(ref: String?): Pair<String?, String?> = when {
    ref == null -> null to null
    ref.startsWith(CATALOG_REF) -> ref.removePrefix(CATALOG_REF) to null
    ref.startsWith(ProductEntity.CUSTOM_PREFIX) -> catalogIdOf(ref) to null
    else -> null to ref
}

/** Свои продукты (без запроса — недавние), затем справочник; без повторов и без [exclude]. */
internal suspend fun AppContainer.findFoods(query: String, exclude: String? = null): List<IngredientHit> = withContext(Dispatchers.Default) {
    val q = query.trim()
    val own = when {
        q.isEmpty() -> diary.recentProducts().first()
        else -> diary.searchProducts(q).first().ifEmpty {
            KeyboardLayout.toCyrillic(q)?.let { diary.searchProducts(it).first() }.orEmpty()
        }
    }
    val mine = own.filter { it.id != exclude }.take(if (q.isEmpty()) 12 else 8).map { it.asIngredient() }
    if (q.isEmpty()) return@withContext mine
    val seen = mine.mapNotNull { it.catalogId }.toSet()
    mine + fullCatalog().find(q, limit = 30).foods.filter { it.id !in seen }.map { it.asIngredient() }
}

/**
 * Продукт по выбору в списке: свой — из базы, блюдо справочника — в памяти, без сохранения
 * (сохранится, только если его запишут).
 */
internal suspend fun AppContainer.productOf(hit: IngredientHit): ProductEntity? {
    if (hit.mine) return diary.product(hit.ref)
    val food = hit.catalogId?.let { fullCatalog()[it] } ?: return null
    return ProductEntity(
        id = ProductEntity.CUSTOM_PREFIX + "catalog:" + food.id,
        name = food.name,
        brand = null,
        kcal100 = food.kcal100,
        protein100 = food.protein100,
        fat100 = food.fat100,
        carbs100 = food.carbs100,
        servingGrams = food.portionGrams,
        source = ProductSource.USER,
        micros = food.micros.ifEmpty { null },
        spread = Spread.of(food),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoodPickerSheet(
    title: String,
    search: suspend (String) -> List<IngredientHit>,
    isAdded: (IngredientHit) -> Boolean,
    onPick: (IngredientHit) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<IngredientHit>?>(null) }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(140)
        results = search(query)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.9f).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Готово") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                label = { Text("Продукт или блюдо") },
                leadingIcon = { Icon(PlateIcons.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            val list = results.orEmpty()
            val mine = list.filter { it.mine }
            val catalog = list.filterNot { it.mine }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                if (results != null && list.isEmpty()) {
                    item {
                        NoteText(
                            if (query.isBlank()) {
                                "Начните вводить: гречка, куриное филе, морковь, масло."
                            } else {
                                "Не нашлось. Попробуйте другое слово — или сначала заведите продукт в поиске."
                            },
                            Modifier.padding(16.dp),
                        )
                    }
                }
                if (mine.isNotEmpty()) {
                    item { SheetLabel(if (query.isBlank()) "Недавние" else "Мои продукты") }
                    items(mine, key = { "m:" + it.ref }) { HitRow(it, isAdded(it), onPick) }
                }
                if (catalog.isNotEmpty()) {
                    item { SheetLabel("Справочник") }
                    items(catalog, key = { "c:" + it.ref }) { HitRow(it, isAdded(it), onPick) }
                }
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun HitRow(hit: IngredientHit, added: Boolean, onPick: (IngredientHit) -> Unit) {
    ListItem(
        onClick = { onPick(hit) },
        leadingContent = { DishThumb(hit.name, catalogId = hit.catalogId, barcode = hit.barcode, size = 40.dp) },
        supportingContent = { Text("${fmtKcal(hit.kcal100)} на 100 г") },
        trailingContent = {
            if (added) {
                Icon(PlateIcons.Check, contentDescription = "В рецепте", tint = MaterialTheme.colorScheme.primary)
            } else {
                Icon(PlateIcons.Plus, contentDescription = "Добавить", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) { Text(hit.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
