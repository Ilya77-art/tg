package app.porcia.ui.food

import app.porcia.ui.theme.heavyFling
import app.porcia.ui.sheet.SheetNavIcon
import app.porcia.ui.sheet.sheetBarColors
import app.porcia.ui.sheet.sheetBarInsets
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import app.porcia.ui.theme.Golos
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.navAccent
import app.porcia.ui.sheet.LocalSheets
import app.porcia.ui.sheet.sheetShared
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.LaunchedEffect
import app.porcia.ui.components.SkeletonRows
import androidx.compose.material3.ButtonDefaults
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.ScreenTitle
import androidx.compose.foundation.layout.width

import androidx.compose.ui.semantics.semantics

import androidx.compose.ui.semantics.heading

import app.porcia.ui.fmtInt

import app.porcia.data.db.ProductSource

import app.porcia.domain.food.Spread
import app.porcia.domain.food.CatalogFood
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.diary.logFoods
import app.porcia.ui.diary.understandFood
import app.porcia.ui.diary.looksLikeFoodList
import app.porcia.ui.diary.clipboardText
import app.porcia.ui.diary.clipboardOffer
import app.porcia.ui.diary.VoiceSheet
import app.porcia.domain.food.VoiceMeal
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.AssistChip
import androidx.compose.animation.core.tween
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.platform.LocalContext
import android.content.ClipboardManager
import app.porcia.domain.food.highlightRanges
import app.porcia.domain.food.KeyboardLayout
import app.porcia.domain.food.FoodCatalog
import app.porcia.domain.food.CatalogHits
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import app.porcia.ui.components.MealChoice
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.FlowPreview
import app.porcia.data.remote.ProductSearch
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(private val container: AppContainer, private val day: LocalDate, meal: Meal) : ViewModel() {
    val query = MutableStateFlow("")
    var meal by mutableStateOf(meal)

    val results: StateFlow<List<ProductEntity>> = query
        .flatMapLatest { q ->
            if (q.isBlank()) return@flatMapLatest container.diary.recentProducts()
            val direct = container.diary.searchProducts(q.trim())
            // Набрали в английской раскладке — свои продукты ищем и русскими буквами.
            val converted = KeyboardLayout.toCyrillic(q.trim()) ?: return@flatMapLatest direct
            combine(direct, container.diary.searchProducts(converted)) { a, b -> a.ifEmpty { b } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(FlowPreview::class)
    val brands = query.debounce(130).mapLatest { input ->
        val isCode = app.porcia.domain.food.AdditiveBook.key(input).isNotEmpty()
        input to container.packaged.find(input, if (isCode) 24 else 6)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "" to emptyList<ProductEntity>())

    @OptIn(FlowPreview::class)
    val incomplete = query.debounce(230).mapLatest { input ->
        input to container.packaged.labels(input)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "" to emptyList<app.porcia.data.barcode.LabelHit>())

    private val retry = MutableStateFlow(0)

    /** Поиск в Open Food Facts: через 0,7 с после ввода, от 3 букв. */
    @OptIn(FlowPreview::class)
    val online: StateFlow<OnlineState> = combine(query, retry) { q, _ -> q.trim() }
        .debounce(700)
        // «uhtxrf» в интернете ищем как «гречка», если справочник понял запрос так.
        .mapLatest { q ->
            val converted = KeyboardLayout.toCyrillic(q) ?: return@mapLatest q
            withContext(Dispatchers.Default) { converted.takeIf { container.fullCatalog().find(q, 1).shownFor == it } } ?: q
        }
        .transformLatest { q ->
            if (q.length < 3) {
                emit(OnlineState.Idle)
            } else {
                emit(OnlineState.Loading)
                emit(
                    when (val r = container.diary.searchOnline(q)) {
                        is ProductSearch.Found -> OnlineState.Done(r.products)
                        is ProductSearch.Failed -> OnlineState.Failed(r.message)
                    },
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OnlineState.Idle)

    fun retryOnline() {
        retry.value++
    }

    /** Продукт из интернета сохраняется у нас — дальше обычный экран продукта и «Недавние». */
    suspend fun fromOnline(product: ProductEntity): String = container.diary.keepProduct(product)

    /**
     * Справочник: подобранные блюда и база USDA/BLS (≈15 тыс.). Ищем в фоне и с короткой паузой после ввода,
     * чтобы поле не подтормаживало на каждой букве.
     */
    @OptIn(FlowPreview::class)
    val catalog: StateFlow<CatalogHits> = query
        .debounce { if (it.isBlank()) 0L else 120L }
        .mapLatest { q ->
            if (q.isBlank()) CatalogHits.EMPTY else withContext(Dispatchers.Default) { container.fullCatalog().find(q, limit = 40) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogHits.EMPTY)

    /** Блюдо справочника становится своим продуктом: дальше — обычный экран продукта с выбором граммов. */
    suspend fun fromCatalog(food: CatalogFood) = container.diary.keepProduct(food.asProduct())

    internal val selection = MealSelection()
    private var recent = emptyList<FoodEntryEntity>()

    init {
        viewModelScope.launch {
            recent = withContext(Dispatchers.IO) {
                container.diary.entriesBetween(day.minusDays(45), day).first()
                    .filter { it.grams in .1..10000.0 }.sortedByDescending { it.createdAt }
            }
        }
    }

    internal fun select(p: ProductEntity) {
        val history = recent.filter { it.barcode == p.barcode && (it.barcode != null || it.name == p.name) }
        val last = (history.firstOrNull { it.meal == meal } ?: history.firstOrNull())?.grams
        selection.toggle(p, last)
    }

    internal fun commitMeal(done: () -> Unit) {
        if (!selection.ready) return
        val rows = selection.entries(day.toEpochDay(), meal)
        val products = selection.picks.map { it.product }
        selection.saving = true
        selection.error = null
        viewModelScope.launch {
            try {
                for (p in products) container.diary.keepProduct(p)
                // Одна вставка Room для всего приёма. Повторный тап не запускает вторую запись.
                container.diary.log(rows)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                selection.error = "Не удалось записать продукты. Попробуйте ещё раз."
                return@launch
            } finally { selection.saving = false }
            selection.picks.clear()
            done()
        }
    }

    /** Список еды текстом («гречка 200 г, курица 150 г») — разбираем так же, как сказанное вслух. */
    suspend fun understand(text: String): VoiceMeal.Result = container.understandFood(text)

    suspend fun addFoods(picks: List<Pair<VoiceMeal.Food, Double>>, meal: Meal): Set<Long> = container.logFoods(picks, day, meal)

    suspend fun quickAdd(name: String, kcal: Double, protein: Double, fat: Double, carbs: Double) {
        container.diary.log(
            FoodEntryEntity(
                epochDay = day.toEpochDay(),
                meal = meal,
                name = name,
                grams = 0.0,
                kcal = kcal,
                protein = protein,
                fat = fat,
                carbs = carbs,
                source = FoodSource.MANUAL,
            ),
        )
    }
}

/** Сколько продуктов в большой базе — для заголовка; точное число не важно. */
const val CATALOG_SIZE_LABEL = "40 000"

sealed interface OnlineState {
    data object Idle : OnlineState
    data object Loading : OnlineState
    data class Done(val products: List<ProductEntity>) : OnlineState
    data class Failed(val message: String) : OnlineState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: SearchViewModel,
    onBack: () -> Unit,
    onProduct: (String) -> Unit,
    onNewProduct: () -> Unit,
    onRecipe: () -> Unit = {},
    onAdded: () -> Unit,
) {
    val query by vm.query.collectAsState()
    val results by vm.results.collectAsState()
    val online by vm.online.collectAsState()
    var quick by remember { mutableStateOf(false) }
    var review by rememberSaveable { mutableStateOf(false) }
    val selection = vm.selection
    val selecting = selection.picks.isNotEmpty()
    val hits by vm.catalog.collectAsState()
    val catalog = hits.foods.filter { f -> results.none { it.id == "custom:catalog:" + f.id } }
    val incomplete by vm.incomplete.collectAsState()
    val labels = if (!selecting && incomplete.first == query) incomplete.second.filter { p -> results.none { it.id == p.code } } else emptyList()
    var showLabels by remember(query) { mutableStateOf(false) }
    val codeQuery = remember(query) { app.porcia.domain.food.AdditiveBook.key(query) }
    val packaged by vm.brands.collectAsState()
    val brands = if (packaged.first == query) packaged.second.filter { p -> results.none { it.id == p.id } } else emptyList()
    // Подсвечиваем буквы, по которым нашлось: и в справочнике, и в своих продуктах.
    val ownTerms = remember(query) { FoodCatalog.normalize(KeyboardLayout.toCyrillic(query) ?: query).split(' ').filter { it.length >= 2 } }
    val scope = rememberCoroutineScope()
    val sheets = LocalSheets.current
    val context = LocalContext.current
    // Скопировали недавно текст — предложим вставить его списком; сам текст читаем только по нажатию.
    var pasteOffer by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { pasteOffer = clipboardOffer(context) }
    DisposableEffect(Unit) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val listener = ClipboardManager.OnPrimaryClipChangedListener { pasteOffer = clipboardOffer(context) }
        cm?.addPrimaryClipChangedListener(listener)
        onDispose { cm?.removePrimaryClipChangedListener(listener) }
    }
    var listSheet by remember { mutableStateOf<VoiceMeal.Result?>(null) }
    var listMeal by remember { mutableStateOf(vm.meal) }
    var pasteNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pasteNote) {
        if (pasteNote != null) {
            kotlinx.coroutines.delay(3500)
            pasteNote = null
        }
    }
    // В поле набрали или вставили сразу несколько блюд — можно записать их одним списком.
    val typedList = remember(query) { looksLikeFoodList(query) }
    fun openList(text: String, fromClipboard: Boolean) = scope.launch {
        val r = vm.understand(text)
        val found = r.lines.count { it.food != null }
        when {
            // Одно название — просто ищем его, как если бы вставили в поле.
            fromClipboard && r.lines.size <= 1 && text.length <= 60 -> vm.query.value = text
            fromClipboard && found == 0 -> pasteNote = "В буфере не нашлось еды. Скопируйте список вроде «гречка 200 г, курица 150 г»."
            else -> listSheet = r
        }
    }
    // Пришли искать — клавиатура уже открыта (один раз: после возврата с карточки продукта не навязываемся).
    // Пришли с голосом — запрос уже есть, сразу видны результаты, клавиатура не закрывает их.
    val focus = remember { FocusRequester() }
    var focusedOnce by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focusedOnce && query.isBlank()) {
            // Дать экрану въехать: клавиатура поднимается следом, а не поверх перехода.
            kotlinx.coroutines.delay(220)
            runCatching { focus.requestFocus() }
        }
        focusedOnce = true
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // Листают результаты — клавиатура уходит сама, чтобы было видно больше.
    val hideKeyboardOnScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.y) > 2f) {
                    keyboard?.hide()
                    focusManager.clearFocus()
                }
                return Offset.Zero
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Добавить еду", style = ScreenTitle) },
                navigationIcon = { SheetNavIcon(onBack) },
                windowInsets = sheetBarInsets(),
                colors = sheetBarColors(),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SearchField(
                    value = query,
                    onValueChange = { vm.query.value = it },
                    focus = focus,
                    onSearch = {
                        keyboard?.hide()
                        focusManager.clearFocus()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                // Три способа завести своё: продукт с этикетки, блюдо из ингредиентов, только калории.
                if (!selecting) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val hues = LocalHues.current
                    CreateButton("Продукт", PlateIcons.Plus, hues.sage, onNewProduct, "Новый продукт", Modifier.weight(1f))
                    CreateButton("Рецепт", PlateIcons.Pot, hues.clay, onRecipe, "Рецепт из ингредиентов", Modifier.weight(1f))
                    CreateButton("Калории", Icons.Outlined.Bolt, hues.saffron, { quick = true }, "Только калории", Modifier.weight(1f))
                }
                // «Вставить из буфера» и «Записать списком»: появляются мягко, не сдвигая поле поиска.
                AnimatedVisibility(
                    visible = !selecting && (query.isBlank() && pasteOffer || typedList),
                    enter = fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 80, easing = PorciaMotion.EmphasizedDecelerate)) + expandVertically(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized)),
                    exit = fadeOut(tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate)) + shrinkVertically(tween(PorciaMotion.SHORT + 60, delayMillis = 60, easing = PorciaMotion.Emphasized)),
                ) {
                    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (typedList) {
                            AssistChip(
                                onClick = { openList(query, fromClipboard = false) },
                                label = { Text("Записать списком") },
                                leadingIcon = { Icon(Icons.Outlined.Checklist, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            )
                        } else {
                            AssistChip(
                                onClick = {
                                    val text = clipboardText(context)
                                    if (text == null) pasteOffer = false else openList(text, fromClipboard = true)
                                },
                                label = { Text("Вставить из буфера") },
                                leadingIcon = { Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            )
                        }
                    }
                }
                pasteNote?.let { NoteText(it, Modifier.padding(bottom = 10.dp)) }
            }
            LazyColumn(Modifier.weight(1f).nestedScroll(hideKeyboardOnScroll), contentPadding = PaddingValues(bottom = 24.dp), flingBehavior = heavyFling()) {
                if (results.isNotEmpty()) {
                    item { ListHeader(if (query.isBlank()) "Недавние" else "Мои продукты") }
                } else if (query.isBlank()) {
                    item {
                        NoteText("Введите название или отсканируйте штрихкод.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                }
                items(results, key = { it.id }) { p ->
                    val share = "own:" + p.id
                    ListItem(
                        trailingContent = { SelectProduct(selection, p) { vm.select(p) } },
                        onClick = {
                            if (selecting) vm.select(p) else {
                            sheets?.handoff = share
                            onProduct(p.id)
                            }
                        },
                        leadingContent = { DishThumb(p.name, Modifier.sheetShared("photo-$share"), catalogId = catalogIdOf(p.id), barcode = p.barcode) },
                        supportingContent = { Text(listOfNotNull(p.brand, "${fmtKcal(p.kcal100)} на 100 г").joinToString(" · ")) },
                    ) { Text(highlighted(p.name, ownTerms + FoodCatalog.normalize(query).split(' ')), Modifier.sheetShared("name-$share", text = true)) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (query.isNotBlank()) {
                    item { ListHeader(if (codeQuery.isNotEmpty()) "В составе · ${codeQuery.uppercase()}" else "Справочник") }
                    if (codeQuery.isNotEmpty()) item {
                        NoteText("Совпадения по тексту и меткам Open Food Facts. Покрытие неполное, состав стоит сверить с упаковкой.",
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    hits.shownFor?.let { fixed ->
                        item(key = "shownFor") {
                            // Как в поиске на телефоне: честно говорим, что исправили, и не заставляем перепечатывать.
                            Text(
                                buildAnnotatedString {
                                    append("Похожие названия для ")
                                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)) {
                                        append("«$fixed»")
                                    }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.animateItem().padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (catalog.isEmpty() && brands.isEmpty() && results.isEmpty() && labels.isEmpty()) {
                        item {
                            NoteText(
                                "В справочнике нет совпадений.",
                                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (brands.isNotEmpty()) {
                        items(brands.take(if (codeQuery.isNotEmpty()) 24 else if (catalog.isEmpty()) 6 else 3), key = { "brand:" + it.id }) { p ->
                            ListItem(
                                trailingContent = { SelectProduct(selection, p) { vm.select(p) } },
                                onClick = { if (selecting) vm.select(p) else scope.launch { onProduct(vm.fromOnline(p)) } },
                                leadingContent = { DishThumb(p.name, barcode = p.barcode) },
                                supportingContent = {
                                    Text(listOfNotNull(p.brand, "${fmtKcal(p.kcal100)} на 100 г", p.id).joinToString(" · "))
                                },
                            ) { Text(highlighted(p.name, ownTerms)) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    if (labels.isNotEmpty()) {
                        item(key = "more-labels") {
                            androidx.compose.material3.TextButton(onClick = { showLabels = !showLabels },
                                modifier = Modifier.fillMaxWidth()) {
                                Text(if (showLabels) "Скрыть товары без КБЖУ" else "Ещё товары · нужны данные с этикетки")
                            }
                        }
                        if (showLabels) items(labels, key = { "label:" + it.code }) { p ->
                            ListItem(
                                onClick = { onProduct("label:" + p.code) },
                                supportingContent = {
                                    Text(listOf(p.brand, p.code, "В продаже · " + p.markets).filter { it.isNotBlank() }.joinToString(" · "))
                                },
                                leadingContent = { Icon(PlateIcons.Plus, null) },
                            ) { Text(p.name) }
                        }
                    }
                    items(catalog, key = { "c:" + it.id }) { f ->
                        val share = "c:" + f.id
                        val product = remember(f) { f.asProduct() }
                        ListItem(
                            trailingContent = { SelectProduct(selection, product) { vm.select(product) } },
                            onClick = {
                                if (selecting) vm.select(product) else scope.launch {
                                    val id = vm.fromCatalog(f)
                                    sheets?.handoff = share
                                    onProduct(id)
                                }
                            },
                            leadingContent = { DishThumb(f.name, Modifier.sheetShared("photo-$share"), catalogId = f.id) },
                            supportingContent = {
                                Text(
                                    listOfNotNull(
                                        "${fmtKcal(f.kcal100)} на 100 г",
                                        "порция ${fmtInt(f.portionGrams)} г".takeIf { f.portionGrams != 100.0 },
                                        "пример рецепта".takeIf { f.template != null },
                                        "есть данные о составе".takeIf { f.micros.isNotBlank() },
                                    ).joinToString(" · "),
                                )
                            },
                        ) { Text(highlighted(f.name, hits.terms), Modifier.sheetShared("name-$share", text = true)) }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }

                    item { ListHeader("В интернете") }
                    val known = (results + brands).map { it.id }.toSet()
                    when (val o = online) {
                        OnlineState.Idle -> if (query.trim().length < 3) {
                            item {
                                NoteText(
                                    "Введите название, бренд или Е-код, например Е330.",
                                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }
                        }
                        OnlineState.Loading -> item {
                            Column {
                                Text(
                                    "Ищем в открытой базе продуктов…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                                // Силуэты будущих строк: видно, где появятся результаты.
                                SkeletonRows(3, label = "Ищем в открытой базе продуктов")
                            }
                        }
                        is OnlineState.Failed -> item {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                NoteText(o.message, Modifier.weight(1f))
                                TextButton(onClick = vm::retryOnline) { Text("Повторить") }
                            }
                        }
                        is OnlineState.Done -> {
                            val fresh = o.products.filter { it.id !in known }
                            if (fresh.isEmpty()) {
                                item {
                                    NoteText(
                                        "В интернете не нашлось. Попробуйте короче или другими словами, либо отсканируйте штрихкод.",
                                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            items(fresh, key = { "o:" + it.id }) { p ->
                                val share = "o:" + p.id
                                ListItem(
                                    trailingContent = { SelectProduct(selection, p) { vm.select(p) } },
                                    onClick = {
                                        if (selecting) vm.select(p) else scope.launch {
                                            val id = vm.fromOnline(p)
                                            sheets?.handoff = share
                                            onProduct(id)
                                        }
                                    },
                                    leadingContent = { DishThumb(p.name, Modifier.sheetShared("photo-$share"), barcode = p.barcode) },
                                    supportingContent = {
                                        Text(listOfNotNull(p.brand, "${fmtKcal(p.kcal100)} на 100 г").joinToString(" · "))
                                    },
                                ) { Text(p.name, Modifier.sheetShared("name-$share", text = true)) }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            if (fresh.isNotEmpty()) {
                                item {
                                    NoteText(
                                        "Карточки из интернета заполняют покупатели — сверяйте цифры с упаковкой.",
                                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (selecting) SelectionBar(selection, vm.meal) {
                keyboard?.hide()
                focusManager.clearFocus()
                review = true
            }
        }
    }

    if (selecting && review) {
        SelectionSheet(selection, vm.meal, { vm.meal = it }, { review = false }) {
            vm.commitMeal { review = false; onAdded() }
        }
    }

    if (quick) QuickAddDialog(vm, onDismiss = { quick = false }, onAdded = onAdded)
    listSheet?.let { r ->
        VoiceSheet(
            result = r,
            meal = listMeal,
            onMeal = { listMeal = it },
            onAdd = { picks ->
                listSheet = null
                scope.launch {
                    vm.addFoods(picks.mapNotNull { p -> p.line.food?.let { it to p.grams } }, listMeal)
                    onAdded()
                }
            },
            onSearch = { q ->
                listSheet = null
                vm.query.value = q
            },
            onRetry = null,
            onDismiss = { listSheet = null },
            title = "Записать списком",
        )
    }
}

@Composable
private fun QuickAddDialog(vm: SearchViewModel, onDismiss: () -> Unit, onAdded: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var kcal by remember { mutableStateOf("") }
    var protein by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    var carbs by remember { mutableStateOf("") }
    val k = parseNumber(kcal)?.takeIf { it in 1.0..5000.0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Быстрая запись", style = ScreenTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Что съели") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                NumberField("Калории", kcal, { kcal = it }, suffix = "ккал")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberField("Б", protein, { protein = it }, Modifier.weight(1f), suffix = "г")
                    NumberField("Ж", fat, { fat = it }, Modifier.weight(1f), suffix = "г")
                    NumberField("У", carbs, { carbs = it }, Modifier.weight(1f), suffix = "г")
                }
                MealChoice(vm.meal, { vm.meal = it })
            }
        },
        confirmButton = {
            TextButton(enabled = k != null, onClick = {
                scope.launch {
                    vm.quickAdd(
                        name.trim().ifEmpty { "Перекус" },
                        k ?: return@launch,
                        parseNumber(protein) ?: 0.0,
                        parseNumber(fat) ?: 0.0,
                        parseNumber(carbs) ?: 0.0,
                    )
                    onDismiss()
                    onAdded()
                }
            }) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ListHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

/**
 * Поле поиска — та же капсула, что строка поиска внизу дневника: при открытии экрана она
 * перетекает сюда, поэтому и выглядит так же.
 */
@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    focus: FocusRequester,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val bar = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val style = TextStyle(fontFamily = Golos, fontSize = 17.sp, lineHeight = 22.sp, color = cs.onSurface, fontFeatureSettings = "tnum")
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(navAccent()),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier
            .shadow(8.dp, CircleShape, ambientColor = Color(0x14000000), spotColor = Color(0x26000000))
            .clip(CircleShape)
            .background(bar)
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.6f), CircleShape)
            .height(56.dp)
            .focusRequester(focus)
            .semantics { contentDescription = "Продукт или блюдо" },
        decorationBox = { inner ->
            Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(PlateIcons.Search, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text("Продукт или блюдо", style = style, color = cs.onSurfaceVariant, maxLines = 1)
                    inner()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }) {
                        Icon(PlateIcons.Close, contentDescription = "Очистить", tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }
            }
        },
    )
}

/** Название с выделенными буквами, по которым нашлось: «**Греч**ка отварная». */
@Composable
private fun highlighted(name: String, terms: List<String>): AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(name, terms, color) {
        val ranges = highlightRanges(name, terms)
        buildAnnotatedString {
            append(name)
            ranges.forEach { r -> addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = color), r.first, r.last + 1) }
        }
    }
}

@Composable
private fun CreateButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    hue: app.porcia.ui.theme.Hue,
    onClick: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.height(48.dp).semantics { contentDescription = description },
        contentPadding = PaddingValues(horizontal = 8.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = hue.container, contentColor = hue.content),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, maxLines = 1, softWrap = false)
    }
}
