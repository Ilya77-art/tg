package app.porcia.ui.food

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.food.CatalogFood
import app.porcia.domain.food.KeyboardLayout
import app.porcia.domain.food.Recipe
import app.porcia.ui.components.KeyValueRow
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.RepeatStepButton
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SkeletonCard
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import app.porcia.ui.plural
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.ScreenTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/** Строка рецепта в редакторе: ингредиент и граммы текстом — как их печатают. */
@Immutable
data class RecipeLine(val key: Long, val item: Recipe.Ingredient, val grams: String)

/** Что можно положить в рецепт: свой продукт или блюдо справочника. */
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

private const val CATALOG_REF = "catalog:"

/** Ключ в savedStateHandle карточки продукта: рецепт сохранили — перечитать продукт. */
const val RECIPE_SAVED = "recipeSaved"

/** Картинка ингредиента по ссылке: блюдо справочника, свой продукт из справочника или упаковка. */
private fun thumbOf(ref: String?): Pair<String?, String?> = when {
    ref == null -> null to null
    ref.startsWith(CATALOG_REF) -> ref.removePrefix(CATALOG_REF) to null
    ref.startsWith(ProductEntity.CUSTOM_PREFIX) -> catalogIdOf(ref) to null
    else -> null to ref
}

/**
 * Свой рецепт: что положили, сколько вышло и на сколько порций делим. Сохраняется как продукт с
 * калорийностью 100 г готового блюда и порцией по умолчанию — дальше его записывают порциями.
 */
class RecipeViewModel(private val container: AppContainer, private val id: String?) : ViewModel() {
    var name by mutableStateOf("")
    val lines = mutableStateListOf<RecipeLine>()
    var cooked by mutableStateOf("")
    var portions by mutableIntStateOf(2)
    var showErrors by mutableStateOf(false)
    var loading by mutableStateOf(id != null)
        private set
    val editing: Boolean get() = id != null
    private var nextKey = 0L

    init {
        if (id != null) viewModelScope.launch { load(id) }
    }

    private suspend fun load(id: String) {
        val p = container.diary.product(id)
        if (p != null) name = p.name
        Recipe.decode(p?.recipe)?.let { r ->
            r.ingredients.forEach { lines += RecipeLine(nextKey++, it, gramsText(it.grams)) }
            cooked = r.cookedGrams?.let(::gramsText).orEmpty()
            portions = r.portionCount
        }
        loading = false
    }

    /** Рецепт как он есть сейчас: строки без граммов в счёт не идут. */
    val recipe: Recipe
        get() = Recipe(
            ingredients = lines.mapNotNull { l -> parseNumber(l.grams)?.takeIf { it > 0 }?.let { l.item.copy(grams = it) } },
            cookedGrams = parseNumber(cooked)?.takeIf { it > 0 },
            portions = portions,
        )

    fun has(hit: IngredientHit) = lines.any { it.item.ref == hit.ref }

    /** Нажали в списке: не было — кладём, уже лежит — убираем (галочка в списке так и читается). */
    fun toggle(hit: IngredientHit): Boolean {
        val at = lines.indexOfFirst { it.item.ref == hit.ref }
        if (at >= 0) {
            lines.removeAt(at)
            return false
        }
        lines += RecipeLine(
            nextKey++,
            Recipe.Ingredient(hit.name, hit.grams, hit.kcal100, hit.protein100, hit.fat100, hit.carbs100, hit.ref),
            gramsText(hit.grams),
        )
        return true
    }

    fun remove(key: Long) {
        lines.removeAll { it.key == key }
    }

    fun setGrams(key: Long, text: String) {
        val at = lines.indexOfFirst { it.key == key }
        if (at >= 0) lines[at] = lines[at].copy(grams = text.filter { it.isDigit() || it == ',' || it == '.' }.take(6))
    }

    fun changePortions(by: Int): Boolean {
        val next = (portions + by).coerceIn(1, Recipe.MAX_PORTIONS)
        if (next == portions) return false
        portions = next
        return true
    }

    /** Свои продукты (без запроса — недавние), затем справочник; без повторов и без самого рецепта. */
    suspend fun find(query: String): List<IngredientHit> = withContext(Dispatchers.Default) {
        val q = query.trim()
        val own = when {
            q.isEmpty() -> container.diary.recentProducts().first()
            else -> container.diary.searchProducts(q).first().ifEmpty {
                KeyboardLayout.toCyrillic(q)?.let { container.diary.searchProducts(it).first() }.orEmpty()
            }
        }
        val mine = own.filter { it.id != id }.take(if (q.isEmpty()) 12 else 8).map { it.asIngredient() }
        if (q.isEmpty()) return@withContext mine
        val seen = mine.mapNotNull { it.catalogId }.toSet()
        mine + container.fullCatalog().find(q, limit = 30).foods.filter { it.id !in seen }.map { it.asIngredient() }
    }

    /** Сохранить как продукт и отдать его id: дальше — экран продукта, где выбирают порцию. */
    fun save(onSaved: (String) -> Unit) = viewModelScope.launch {
        val r = recipe
        if (name.isBlank() || r.isEmpty) {
            showErrors = true
            return@launch
        }
        val pid = id ?: (ProductEntity.CUSTOM_PREFIX + "recipe:" + UUID.randomUUID())
        container.diary.saveProduct(
            ProductEntity(
                id = pid,
                name = name.trim(),
                brand = null,
                kcal100 = r.kcal100,
                protein100 = r.protein100,
                fat100 = r.fat100,
                carbs100 = r.carbs100,
                servingGrams = r.portionGrams.roundToInt().toDouble().takeIf { it > 0 },
                source = ProductSource.USER,
                recipe = r.encode(),
            ),
        )
        onSaved(pid)
    }

    private fun gramsText(g: Double) = fmtInt(g).replace(" ", "").replace(" ", "")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeScreen(vm: RecipeViewModel, onBack: () -> Unit, onSaved: (String) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val recipe = vm.recipe
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (vm.editing) "Рецепт" else "Новый рецепт", style = ScreenTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
                },
            )
        },
        bottomBar = {
            if (!vm.loading) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.imePadding().navigationBarsPadding()) {
                        HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                        Button(
                            onClick = { vm.save(onSaved) },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(52.dp),
                        ) {
                            Text(if (vm.editing) "Сохранить рецепт" else "Сохранить и выбрать порцию")
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (vm.loading) {
                SkeletonCard(label = "Открываем рецепт")
                return@Column
            }
            val noName = vm.showErrors && vm.name.isBlank()
            OutlinedTextField(
                value = vm.name,
                onValueChange = { vm.name = it.take(80) },
                label = { Text("Название блюда") },
                placeholder = { Text("Плов, сырники, суп с фрикадельками") },
                isError = noName,
                supportingText = if (noName) {
                    { Text("Назовите блюдо — так его будет проще найти") }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            IngredientsCard(vm, onAdd = { picking = true })
            YieldCard(vm, recipe)
            if (!recipe.isEmpty) RecipeTotals(recipe)
        }
    }
    if (picking) {
        IngredientSheet(
            search = vm::find,
            isAdded = vm::has,
            onPick = { hit ->
                val added = vm.toggle(hit)
                haptics.performHapticFeedback(if (added) HapticFeedbackType.Confirm else HapticFeedbackType.SegmentTick)
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun IngredientsCard(vm: RecipeViewModel, onAdd: () -> Unit) {
    val hues = LocalHues.current
    val count = vm.lines.size
    SectionCard(
        Modifier.animateContentSize(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized)),
        title = "Ингредиенты",
        icon = PlateIcons.Leaf,
        hue = hues.sage,
        trailing = if (count > 0) {
            { Text("$count ${plural(count, "продукт", "продукта", "продуктов")}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            null
        },
    ) {
        if (count == 0) {
            NoteText(
                if (vm.showErrors) {
                    "Добавьте хотя бы один продукт — без них не из чего считать."
                } else {
                    "Всё, что кладёте в кастрюлю: крупу, мясо, овощи, масло. Граммы — сырые, как взвешивали до готовки."
                },
            )
            Spacer(Modifier.height(12.dp))
        }
        vm.lines.forEachIndexed { i, line ->
            key(line.key) {
                IngredientRow(line, index = i, onGrams = { vm.setGrams(line.key, it) }, onRemove = { vm.remove(line.key) }, showErrors = vm.showErrors)
            }
            if (i < count - 1) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
        }
        if (count > 0) Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(PlateIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (count == 0) "Добавить ингредиент" else "Ещё ингредиент")
        }
    }
}

@Composable
private fun IngredientRow(line: RecipeLine, index: Int, onGrams: (String) -> Unit, onRemove: () -> Unit, showErrors: Boolean) {
    // Новая строка выезжает снизу и проявляется; при открытии готового рецепта — лесенкой.
    val reduced = LocalReducedMotion.current
    val enter = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduced) {
            delay(minOf(index, 6) * 40L)
            enter.animateTo(1f, tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate))
        }
    }
    val grams = parseNumber(line.grams)?.takeIf { it > 0 }
    val (catalogId, barcode) = thumbOf(line.item.ref)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * 12.dp.toPx()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DishThumb(line.item.name, catalogId = catalogId, barcode = barcode, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(line.item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (grams != null) fmtKcal(line.item.kcal100 * grams / 100.0) else "Укажите граммы",
                style = MaterialTheme.typography.bodySmall,
                color = if (grams == null && showErrors) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        NumberField("Граммы", line.grams, onGrams, Modifier.width(104.dp), suffix = "г", decimal = false)
        IconButton(onClick = onRemove) {
            Icon(PlateIcons.Close, contentDescription = "Убрать «${line.item.name}»", modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun YieldCard(vm: RecipeViewModel, recipe: Recipe) {
    val hues = LocalHues.current
    val haptics = LocalHapticFeedback.current
    SectionCard(title = "Готовое блюдо", icon = PlateIcons.Pot, hue = hues.saffron) {
        val raw = recipe.rawGrams
        NumberField(
            "Вес готового блюда",
            vm.cooked,
            { vm.cooked = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(6) },
            Modifier.fillMaxWidth(),
            suffix = "г",
            decimal = false,
            helper = when {
                recipe.cookedGrams != null && raw > 0 -> "Сырые продукты весили ${fmtInt(raw)} г. " + cookNote(recipe).orEmpty()
                raw > 0 -> "Взвесьте еду без кастрюли. Не взвесили — посчитаем по сырому весу: ${fmtInt(raw)} г."
                else -> "Взвесьте еду без кастрюли: при варке вода уходит или впитывается, и 100 г меняются."
            }.trim(),
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Порций", style = MaterialTheme.typography.titleSmall)
                if (recipe.portionGrams > 0) {
                    Text(
                        "по ${fmtInt(recipe.portionGrams)} г",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            RepeatStepButton(
                PlateIcons.Minus,
                "Меньше порций",
                enabled = vm.portions > 1,
                onStep = { if (vm.changePortions(-1)) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) },
                filled = true,
            )
            AnimatedContent(
                targetState = vm.portions,
                transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically(tween(PorciaMotion.SHORT)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(PorciaMotion.SHORT))) togetherWith
                        (slideOutVertically(tween(PorciaMotion.SHORT)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(PorciaMotion.SHORT / 2)))
                },
                contentAlignment = Alignment.Center,
                modifier = Modifier.widthIn(min = 48.dp),
                label = "portions",
            ) { n ->
                Text("$n", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 8.dp))
            }
            RepeatStepButton(
                PlateIcons.Plus,
                "Больше порций",
                enabled = vm.portions < Recipe.MAX_PORTIONS,
                onStep = { if (vm.changePortions(1)) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) },
                filled = true,
            )
        }
    }
}

/** Что случилось при готовке: заметная разница веса — объясняем, почему 100 г стали другими. */
internal fun cookNote(r: Recipe): String? {
    val f = r.cookFactor ?: return null
    return when {
        f < 0.97 -> "Готовое легче на ${fmtInt((1 - f) * 100)} %: ушла вода, и 100 г блюда калорийнее."
        f > 1.03 -> {
            val times = if (f >= 1.95) "в ${fmt1(f)} раза" else "на ${fmtInt((f - 1) * 100)} %"
            "Готовое тяжелее $times: крупа впитала воду, и 100 г блюда легче по калориям."
        }
        else -> null
    }
}

@Composable
private fun RecipeTotals(r: Recipe) {
    val hues = LocalHues.current
    val portionKcal by animateFloatAsState(
        (r.kcal / r.portionCount).toFloat(),
        tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized),
        label = "portionKcal",
    )
    SectionCard(title = "Итого", icon = PlateIcons.Scale, hue = hues.mint) {
        Text(
            if (r.portionCount == 1) "Всё блюдо · ${fmtInt(r.yieldGrams)} г" else "1 порция · ${fmtInt(r.portionGrams)} г",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(fmtKcal(portionKcal), style = MaterialTheme.typography.headlineMedium)
        val n = r.portionCount.toDouble()
        MacroLegendInline(r.protein / n, r.fat / n, r.carbs / n)
        Spacer(Modifier.height(8.dp))
        if (r.portionCount > 1) KeyValueRow("Всё блюдо · ${fmtInt(r.yieldGrams)} г", fmtKcal(r.kcal))
        KeyValueRow("На 100 г готового", fmtKcal(r.kcal100))
        if (r.cookedGrams == null && abs(r.yieldGrams - r.rawGrams) < 0.5) {
            NoteText("Считаем по сырому весу. Взвесьте готовое блюдо — цифры на 100 г станут точнее.")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IngredientSheet(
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
                Text("Что положили", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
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
