package app.porcia.ui.food

import app.porcia.ui.theme.heavyFling
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.PantryItem
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.data.remote.BarcodeLookup
import app.porcia.domain.food.HomeDish
import app.porcia.domain.food.MealIdeas
import app.porcia.domain.food.PantryMatch
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.RepeatStepButton
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.plural
import app.porcia.ui.scan.ScanScreen
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.ScreenTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Короткое имя продукта для подписей: без бренда в кавычках и хвоста после запятой. */
internal fun shortFoodName(name: String): String =
    name.substringBefore('«').substringBefore('"').substringBefore(',').trim()
        .split(' ').filter { it.isNotBlank() }.take(3).joinToString(" ")
        .ifEmpty { name }

/** «Яйца куриные С1» → «яйца куриные С1»: строчная только первая буква, марки и сорта не трогаем. */
internal fun lowerFirst(s: String): String =
    if (s.length > 1 && s[1].isUpperCase()) s else s.replaceFirstChar { it.lowercase() }

/** Кладовая: что дома, сколько штук и что из этого можно приготовить. */
class PantryViewModel(private val container: AppContainer) : ViewModel() {
    val items: StateFlow<List<PantryItem>?> = container.pantry.items()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val catalogIdeas by lazy { MealIdeas.catalogFoods(container.catalog) }

    val dishes: StateFlow<List<HomeDish>> = container.pantry.items()
        .map { list -> PantryMatch.dishes(list.map { it.product.name }, catalogIdeas) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun find(query: String): List<IngredientHit> = container.findFoods(query)

    fun isHome(hit: IngredientHit): Boolean = items.value.orEmpty().any { i ->
        i.product.id == hit.ref || (hit.catalogId != null && catalogIdOf(i.product.id) == hit.catalogId)
    }

    /** Положить найденное: блюдо справочника сначала становится своим продуктом — так его видно и в поиске. */
    fun add(hit: IngredientHit) = viewModelScope.launch {
        val p = container.productOf(hit) ?: return@launch
        if (container.diary.product(p.id) == null) container.diary.saveProduct(p)
        container.pantry.add(p.id)
    }

    fun change(item: PantryItem, by: Int) = viewModelScope.launch {
        container.pantry.setCount(item.product.id, item.count + by)
    }

    /** Убрать совсем; вернёт запись — для «Вернуть». */
    suspend fun remove(item: PantryItem) = container.pantry.entry(item.product.id)?.also { container.pantry.remove(it.productId) }

    fun restore(entry: app.porcia.data.db.PantryEntity) = viewModelScope.launch { container.pantry.restore(entry) }

    fun clear() = viewModelScope.launch { container.pantry.clear() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantryScreen(vm: PantryViewModel, onBack: () -> Unit, onScan: () -> Unit, onDish: (String) -> Unit) {
    var shopping by rememberSaveable { mutableStateOf(false) }
    if (shopping) app.porcia.ui.diary.WeekSheet(app.porcia.ui.diaryToday(), true, null) { shopping = false }
    val items by vm.items.collectAsStateWithLifecycle()
    val dishes by vm.dishes.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val hues = LocalHues.current

    fun removeWithUndo(item: PantryItem) = scope.launch {
        val entry = vm.remove(item) ?: return@launch
        val r = snackbar.showSnackbar("«${shortFoodName(item.product.name)}» больше нет дома", actionLabel = "Вернуть", withDismissAction = true)
        if (r == SnackbarResult.ActionPerformed) vm.restore(entry)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Кладовая", style = ScreenTitle) },
                actions = { TextButton({ shopping = true }) { Text("Список покупок") } },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onScan,
                    modifier = Modifier.weight(1.4f).height(52.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = hues.sage.container, contentColor = hues.sage.content),
                ) {
                    Icon(PlateIcons.Barcode, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Сканировать покупки", maxLines = 1)
                }
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f).height(52.dp)) {
                    Icon(PlateIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Найти", maxLines = 1)
                }
            }
            val list = items
            when {
                list == null -> Unit
                list.isEmpty() -> EmptyPantry()
                else -> {
                    if (dishes.isNotEmpty()) HomeDishesCard(dishes, onDish)
                    SectionCard(
                        Modifier.animateContentSize(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized)),
                        title = "Дома",
                        icon = PlateIcons.Leaf,
                        hue = hues.sage,
                        trailing = {
                            Text(
                                "${list.size} ${plural(list.size, "продукт", "продукта", "продуктов")}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                    ) {
                        list.forEachIndexed { i, item ->
                            androidx.compose.runtime.key(item.product.id) {
                                PantryRow(
                                    item,
                                    onLess = {
                                        if (item.count <= 1) removeWithUndo(item) else vm.change(item, -1)
                                        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                    },
                                    onMore = {
                                        vm.change(item, 1)
                                        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                    },
                                )
                            }
                            if (i < list.size - 1) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                        }
                    }
                    if (dishes.isEmpty()) {
                        NoteText(
                            "Из этого пока не собрать блюдо из справочника. Добавьте крупу, мясо, яйца или овощи — появятся идеи.",
                            Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    TextButton(onClick = { clearing = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Очистить кладовую") }
                }
            }
        }
    }
    if (picking) {
        FoodPickerSheet(
            title = "Что есть дома",
            search = vm::find,
            isAdded = vm::isHome,
            onPick = { hit ->
                vm.add(hit)
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            },
            onDismiss = { picking = false },
        )
    }
    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Очистить кладовую?", style = ScreenTitle) },
            text = { Text("Список того, что дома, станет пустым. Продукты останутся в поиске и в «Недавних».") },
            confirmButton = {
                TextButton(onClick = {
                    clearing = false
                    vm.clear()
                }) { Text("Очистить") }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun EmptyPantry() {
    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(app.porcia.R.drawable.print_basket), null, Modifier.size(130.dp))
        Spacer(Modifier.height(16.dp))
        Text("Что есть дома?", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        NoteText("Отсканируйте покупки или выберите продукты через поиск. Здесь появятся идеи для готовки, а в списке покупок — отметки о запасах.")
    }
}

@Composable
private fun HomeDishesCard(dishes: List<HomeDish>, onDish: (String) -> Unit) {
    SectionCard(title = "Можно приготовить", icon = PlateIcons.Pot, hue = LocalHues.current.clay) {
        dishes.forEachIndexed { i, d ->
            if (i > 0) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            Surface(onClick = { onDish(d.food.name) }, color = androidx.compose.ui.graphics.Color.Transparent) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DishThumb(d.food.name, catalogId = d.food.key, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.food.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "есть: " + d.uses.joinToString(", ") { lowerFirst(shortFoodName(it)) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${fmtKcal(d.food.kcal(d.food.portion))}\n${fmtInt(d.food.portion)} г",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                    Icon(PlateIcons.ChevronRight, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun PantryRow(item: PantryItem, onLess: () -> Unit, onMore: () -> Unit) {
    val p = item.product
    val (catalogId, barcode) = thumbOf(p.id)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        DishThumb(p.name, catalogId = catalogId, barcode = barcode, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(p.brand, "${fmtKcal(p.kcal100)} на 100 г").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RepeatStepButton(
            if (item.count <= 1) PlateIcons.Trash else PlateIcons.Minus,
            if (item.count <= 1) "Убрать «${p.name}»" else "Меньше",
            enabled = true,
            onStep = { if (it == 0) onLess() },
            size = 40.dp,
        )
        AnimatedContent(
            targetState = item.count,
            transitionSpec = {
                val up = targetState > initialState
                (slideInVertically(tween(PorciaMotion.SHORT)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(PorciaMotion.SHORT))) togetherWith
                    (slideOutVertically(tween(PorciaMotion.SHORT)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(PorciaMotion.SHORT / 2)))
            },
            contentAlignment = Alignment.Center,
            modifier = Modifier.widthIn(min = 28.dp),
            label = "pantryCount",
        ) { n -> Text("$n", style = MaterialTheme.typography.titleMedium) }
        RepeatStepButton(PlateIcons.Plus, "Больше", enabled = item.count < 99, onStep = { if (it == 0) onMore() }, size = 40.dp)
    }
}

/** Отсканированное подряд: код, что нашлось и сколько раз пикнули. */
data class ScanRow(val code: String, val name: String? = null, val count: Int = 1, val state: State = State.LOOKING) {
    enum class State { LOOKING, ADDED, MISSING }
}

/**
 * Покупки подряд: каждый код ищется в базах и кладётся в кладовую. Не нашёлся — остаётся в списке,
 * его можно заполнить позже; когда продукт появится в базе (заполнили карточку), он ляжет в кладовую сам.
 */
class PantryScanViewModel(private val container: AppContainer) : ViewModel() {
    val rows = mutableStateListOf<ScanRow>()

    val added: Int get() = rows.filter { it.state == ScanRow.State.ADDED }.sumOf { it.count }

    fun onCode(code: String) {
        val at = rows.indexOfFirst { it.code == code }
        if (at >= 0) {
            val r = rows.removeAt(at)
            rows.add(0, r.copy(count = r.count + 1))
            if (r.state == ScanRow.State.ADDED) viewModelScope.launch { container.pantry.add(code) }
            return
        }
        rows.add(0, ScanRow(code))
        viewModelScope.launch { resolve(code) }
    }

    private suspend fun resolve(code: String) {
        val found: ProductEntity? = when (val r = runCatching { container.diary.lookupBarcode(code) }.getOrNull()) {
            is BarcodeLookup.Found -> r.product
            // Известно только название: для кладовой его хватает, цифры — примерные, с пометкой.
            is BarcodeLookup.Partial -> r.estimate?.let { g ->
                ProductEntity(
                    id = code, name = r.name, brand = r.brand, kcal100 = g.kcal, protein100 = g.protein, fat100 = g.fat,
                    carbs100 = g.carbs, servingGrams = r.servingGrams, source = ProductSource.USER, spread = g.spread,
                ).also { container.diary.saveProduct(it) }
            }
            else -> null
        }
        val at = rows.indexOfFirst { it.code == code }
        if (at < 0) return
        val row = rows[at]
        if (found == null) {
            rows[at] = row.copy(state = ScanRow.State.MISSING)
        } else {
            container.pantry.add(found.id, row.count)
            rows[at] = row.copy(name = found.name, state = ScanRow.State.ADDED)
        }
    }

    /** Вернулись с карточки продукта: незнакомые коды, которые теперь есть в базе, кладём в кладовую. */
    fun recheck() = viewModelScope.launch {
        rows.filter { it.state == ScanRow.State.MISSING }.forEach { r ->
            val p = container.diary.product(r.code) ?: return@forEach
            container.pantry.add(p.id, r.count)
            val at = rows.indexOfFirst { it.code == r.code }
            if (at >= 0) rows[at] = r.copy(name = p.name, state = ScanRow.State.ADDED)
        }
    }
}

@Composable
fun PantryScanScreen(vm: PantryScanViewModel, onBack: () -> Unit, onDone: () -> Unit, onFill: (String) -> Unit) {
    ScanScreen(
        onBack = onBack,
        onCode = vm::onCode,
        title = "Покупки",
        continuous = true,
        hint = "Наводите на коды по очереди — каждый пикнет и ляжет в кладовую. Тот же товар ещё раз — ещё одна штука.",
        panel = { ScannedPanel(vm, onDone, onFill) },
    )
}

@Composable
private fun ScannedPanel(vm: PantryScanViewModel, onDone: () -> Unit, onFill: (String) -> Unit) {
    val hues = LocalHues.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (vm.rows.isEmpty()) "Пока ничего" else "В кладовую: ${vm.added} ${plural(vm.added, "штука", "штуки", "штук")}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = onDone,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = hues.sage.container, contentColor = hues.sage.content),
                modifier = Modifier.heightIn(min = 44.dp),
            ) { Text("Готово") }
        }
        if (vm.rows.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyColumn(Modifier.heightIn(max = 172.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                items(vm.rows, key = { it.code }) { r ->
                    ScannedRow(r, onFill = { onFill(r.code) }, modifier = Modifier.animateItem())
                }
            }
        }
    }
}

@Composable
private fun ScannedRow(r: ScanRow, onFill: () -> Unit, modifier: Modifier = Modifier) {
    // Новая строка въезжает сверху — тот же жест, что и «пик» у рамки.
    val reduced = LocalReducedMotion.current
    val enter = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate)) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * -10.dp.toPx()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (r.state) {
            ScanRow.State.LOOKING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            ScanRow.State.ADDED -> Icon(PlateIcons.Check, contentDescription = null, tint = LocalHues.current.sage.accent, modifier = Modifier.size(20.dp))
            ScanRow.State.MISSING -> Icon(PlateIcons.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when (r.state) {
                    ScanRow.State.LOOKING -> "Ищем ${r.code}…"
                    ScanRow.State.ADDED -> r.name.orEmpty()
                    ScanRow.State.MISSING -> "Нет в базах · ${r.code}"
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (r.state == ScanRow.State.MISSING) {
            TextButton(onClick = onFill) { Text("Заполнить") }
        } else if (r.count > 1) {
            Text("×${r.count}", style = MaterialTheme.typography.titleSmall)
        }
    }
}
