package app.porcia.ui.food

import app.porcia.data.remote.RecipeLinkException
import app.porcia.domain.food.RecipePage
import app.porcia.domain.food.PrintedFood
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import app.porcia.ui.theme.heavyFling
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
import app.porcia.ui.components.GramField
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

/** Рецепт по ссылке: ещё не загружали, грузим, готово (сколько добавили и чего не нашли) или ошибка. */
sealed interface LinkImport {
    data object Idle : LinkImport
    data object Loading : LinkImport
    data class Done(val added: Int, val missing: List<String>) : LinkImport
    data class Failed(val message: String) : LinkImport
}

/** Ключ в savedStateHandle карточки продукта: рецепт сохранили — перечитать продукт. */
const val RECIPE_SAVED = "recipeSaved"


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
        if (at >= 0) lines[at] = lines[at].copy(grams = text.filter { it.isDigit() || it == ',' || it == '.' }.take(9))
    }

    fun changePortions(by: Int): Boolean {
        val next = (portions + by).coerceIn(1, Recipe.MAX_PORTIONS)
        if (next == portions) return false
        portions = next
        return true
    }

    /** Ссылка на рецепт с сайта и что из неё вышло. */
    var link by mutableStateOf("")
    var linkState by mutableStateOf<LinkImport>(LinkImport.Idle)
        private set

    /**
     * Ингредиенты со страницы рецепта: читаем разметку schema.org, граммы — из строк («2 ст. л.» = 30 г),
     * продукты — из справочника. Чего не нашли — показываем списком, чтобы добавить вручную.
     */
    fun importLink() = viewModelScope.launch {
        if (linkState == LinkImport.Loading) return@launch
        linkState = LinkImport.Loading
        linkState = try {
            val page = container.recipeFetcher.fetch(link)
            val catalog = container.fullCatalog()
            val parsed = withContext(Dispatchers.Default) {
                page.ingredients.map { RecipePage.line(it) }.map { it to PrintedFood.match(it.name, catalog, raw = true) }
            }
            var added = 0
            val missing = ArrayList<String>()
            for ((l, food) in parsed) {
                if (food == null) {
                    if (!l.optional) missing += l.text
                    continue
                }
                val g = RecipePage.gramsFor(l, food)
                if (g <= 0) continue
                val hit = food.asIngredient()
                val at = lines.indexOfFirst { it.item.ref == hit.ref }
                if (at >= 0) {
                    val sum = (parseNumber(lines[at].grams) ?: 0.0) + g
                    lines[at] = lines[at].copy(grams = gramsText(sum))
                } else {
                    lines += RecipeLine(
                        nextKey++,
                        Recipe.Ingredient(hit.name, g, hit.kcal100, hit.protein100, hit.fat100, hit.carbs100, hit.ref),
                        gramsText(g),
                    )
                }
                added++
            }
            if (name.isBlank()) page.title?.let { name = it.take(80) }
            page.servings?.let { portions = it.coerceIn(1, Recipe.MAX_PORTIONS) }
            LinkImport.Done(added, missing)
        } catch (e: RecipeLinkException) {
            LinkImport.Failed(e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LinkImport.Failed("Не получилось разобрать страницу. Добавьте ингредиенты вручную.")
        }
    }

    /** Свои продукты (без запроса — недавние), затем справочник; без самого рецепта. */
    suspend fun find(query: String): List<IngredientHit> = container.findFoods(query, exclude = id)

    /** Сохранить как продукт и отдать его id: дальше — экран продукта, где выбирают порцию. */
    fun save(onSaved: (String) -> Unit) = viewModelScope.launch {
        val r = recipe
        if (name.isBlank() || r.isEmpty || r.ingredients.size != lines.size) {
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
                            enabled = recipe.ingredients.size == vm.lines.size,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(52.dp),
                        ) {
                            Text(when {
                                recipe.ingredients.size != vm.lines.size -> "Укажите вес каждого ингредиента"
                                vm.editing -> "Сохранить рецепт"
                                else -> "Сохранить и выбрать порцию"
                            })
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
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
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
            if (!vm.editing) LinkCard(vm)
            IngredientsCard(vm, onAdd = { picking = true })
            YieldCard(vm, recipe)
            if (!recipe.isEmpty) RecipeTotals(recipe)
        }
    }
    if (picking) {
        FoodPickerSheet(
            title = "Что положили",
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

/** «Рецепт с сайта»: вставили ссылку — ингредиенты и граммы подтянулись в список ниже. */
@Composable
private fun LinkCard(vm: RecipeViewModel) {
    val hues = LocalHues.current
    val clipboard = LocalClipboardManager.current
    val state = vm.linkState
    SectionCard(
        Modifier.animateContentSize(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized)),
        title = "Рецепт с сайта",
        icon = PlateIcons.Book,
        hue = hues.berry,
    ) {
        OutlinedTextField(
            value = vm.link,
            onValueChange = { vm.link = it.take(500) },
            label = { Text("Ссылка на рецепт") },
            placeholder = { Text("https://…") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (vm.link.isNotBlank()) vm.importLink() }),
            trailingIcon = if (vm.link.isBlank()) {
                {
                    TextButton(onClick = { clipboard.getText()?.text?.let { vm.link = it.trim().take(500) } }) { Text("Вставить") }
                }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = vm::importLink,
                enabled = vm.link.isNotBlank() && state != LinkImport.Loading,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                if (state == LinkImport.Loading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Читаем страницу…")
                } else {
                    Text("Подтянуть ингредиенты")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        when (state) {
            LinkImport.Idle, LinkImport.Loading -> NoteText(
                "Почти все кулинарные сайты размечают рецепт для поисковиков — по этой разметке и берём список. " +
                    "Страница открывается только по вашей ссылке.",
            )
            is LinkImport.Done -> {
                Text(
                    if (state.added > 0) {
                        "Добавили ${state.added} ${plural(state.added, "ингредиент", "ингредиента", "ингредиентов")} — проверьте граммы"
                    } else {
                        "Ингредиенты не сопоставились со справочником"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (state.missing.isNotEmpty()) {
                    NoteText("Не нашли, добавьте вручную: " + state.missing.joinToString("; ").take(300))
                }
            }
            is LinkImport.Failed -> Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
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
    var editing by remember(line.key) { mutableStateOf(false) }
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
        androidx.compose.material3.TextButton({ editing = !editing }) {
            Text(if (editing) "Готово" else grams?.let { "${fieldText(it)} г" } ?: "Вес")
        }
        IconButton(onClick = onRemove) {
            Icon(PlateIcons.Close, contentDescription = "Убрать «${line.item.name}»", modifier = Modifier.size(20.dp))
        }
    }
    if (editing) GramField(line.grams, onGrams, Modifier.fillMaxWidth(), start = line.item.grams, foodName = line.item.name)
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
