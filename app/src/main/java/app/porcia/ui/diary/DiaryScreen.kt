package app.porcia.ui.diary

import app.porcia.ui.components.MealChoice

import app.porcia.ui.components.NumberField

import app.porcia.ui.parseNumber

import app.porcia.ui.RU

import java.time.format.DateTimeFormatter

import androidx.compose.material3.ButtonDefaults

import androidx.compose.material3.Button

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.Meal
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.MacroRow
import app.porcia.ui.components.Meter
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtDay
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.theme.LocalDataColors
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

data class DiaryUi(
    val day: LocalDate = LocalDate.now(),
    val entries: List<FoodEntryEntity> = emptyList(),
    val plan: NutritionPlan? = null,
) {
    val kcal get() = entries.sumOf { it.kcal }
    val protein get() = entries.sumOf { it.protein }
    val fat get() = entries.sumOf { it.fat }
    val carbs get() = entries.sumOf { it.carbs }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiaryViewModel(private val container: AppContainer) : ViewModel() {
    val day = MutableStateFlow(LocalDate.now())

    val ui: StateFlow<DiaryUi> = combine(
        day,
        day.flatMapLatest { container.diary.entries(it) },
        container.userProfile.map { it?.let { p -> NutritionCalculator.plan(p) } },
    ) { d, entries, plan -> DiaryUi(d, entries.filter { it.epochDay == d.toEpochDay() }, plan) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiaryUi())

    fun shiftDay(days: Long) {
        day.value = day.value.plusDays(days)
    }

    fun today() {
        day.value = LocalDate.now()
    }

    fun delete(entry: FoodEntryEntity) = viewModelScope.launch { container.diary.delete(entry) }

    fun restore(entry: FoodEntryEntity) = viewModelScope.launch { container.diary.add(entry.copy(id = 0)) }

    fun update(entry: FoodEntryEntity) = viewModelScope.launch { container.diary.update(entry) }
}

/** Приём пищи по времени суток — чтобы не выбирать вручную каждый раз. */
fun defaultMeal(now: LocalTime = LocalTime.now()): Meal = when (now.hour) {
    in 4..10 -> Meal.BREAKFAST
    in 11..15 -> Meal.LUNCH
    in 16..21 -> Meal.DINNER
    else -> Meal.SNACK
}

enum class AddMethod { PHOTO, BARCODE, MANUAL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryScreen(vm: DiaryViewModel, onAdd: (AddMethod, LocalDate, Meal) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var sheetMeal by remember { mutableStateOf<Meal?>(null) }
    var editing by remember { mutableStateOf<FoodEntryEntity?>(null) }
    val today = LocalDate.now()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(fmtDay(ui.day, today))
                        Text(
                            ui.day.format(weekdayDate),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { vm.shiftDay(-1) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Предыдущий день")
                    }
                },
                actions = {
                    if (ui.day != today) {
                        TextButton(onClick = vm::today) { Text("Сегодня") }
                    }
                    IconButton(onClick = { vm.shiftDay(1) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Следующий день")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SummaryCard(ui) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val meal = if (ui.day == today) defaultMeal() else Meal.LUNCH
                    AddButton("Фото еды", Icons.Outlined.PhotoCamera, Modifier.weight(1.3f), primary = true) {
                        onAdd(AddMethod.PHOTO, ui.day, meal)
                    }
                    AddButton("Штрихкод", Icons.Outlined.QrCodeScanner, Modifier.weight(1f)) {
                        onAdd(AddMethod.BARCODE, ui.day, meal)
                    }
                    AddButton("Вручную", Icons.Outlined.EditNote, Modifier.weight(1f)) {
                        onAdd(AddMethod.MANUAL, ui.day, meal)
                    }
                }
            }
            Meal.entries.forEach { meal ->
                val items = ui.entries.filter { it.meal == meal }
                item(key = meal.name) {
                    MealSection(
                        meal = meal,
                        entries = items,
                        onAdd = { sheetMeal = meal },
                        onOpen = { editing = it },
                    )
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    sheetMeal?.let { meal ->
        ModalBottomSheet(onDismissRequest = { sheetMeal = null }) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    "Добавить: ${meal.title.lowercase()}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                SheetOption("Сфотографировать еду", "Блюдо узнаётся на телефоне, без интернета", Icons.Outlined.PhotoCamera) {
                    sheetMeal = null
                    onAdd(AddMethod.PHOTO, ui.day, meal)
                }
                SheetOption("Сканировать штрихкод", "Найдём продукт в базе Open Food Facts", Icons.Outlined.QrCodeScanner) {
                    sheetMeal = null
                    onAdd(AddMethod.BARCODE, ui.day, meal)
                }
                SheetOption("Найти или ввести вручную", "Справочник блюд, свои продукты, только калории", Icons.Outlined.EditNote) {
                    sheetMeal = null
                    onAdd(AddMethod.MANUAL, ui.day, meal)
                }
            }
        }
    }

    editing?.let { entry ->
        EntrySheet(
            entry = entry,
            onDismiss = { editing = null },
            onSave = {
                vm.update(it)
                editing = null
            },
            onDelete = {
                editing = null
                vm.delete(entry)
                scope.launch {
                    val r = snackbar.showSnackbar(
                        "«${entry.name}» удалено",
                        actionLabel = "Вернуть",
                        duration = SnackbarDuration.Short,
                    )
                    if (r == SnackbarResult.ActionPerformed) vm.restore(entry)
                }
            },
        )
    }
}

private val weekdayDate = DateTimeFormatter.ofPattern("EEEE, d MMMM", RU)

@Composable
private fun SummaryCard(ui: DiaryUi) {
    val plan = ui.plan ?: return
    val c = LocalDataColors.current
    val eaten = ui.kcal
    val remaining = plan.targetKcal - eaten
    val over = remaining < 0
    SectionCard {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (over) "+${fmtInt(-remaining)}" else fmtInt(remaining),
                style = MaterialTheme.typography.displayMedium,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (over) "ккал сверх нормы" else "ккал осталось",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        Text(
            "Съедено ${fmtInt(eaten)} из ${fmtKcal(plan.targetKcal)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Meter(
            (eaten / plan.targetKcal).toFloat(),
            if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            height = 10.dp,
        )
        if (over) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Норма превышена. Один такой день не страшен — ориентируйтесь на среднее за неделю.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        MacroRow("Белки", ui.protein, plan.proteinG, c.protein)
        Spacer(Modifier.height(10.dp))
        MacroRow("Жиры", ui.fat, plan.fatG, c.fat)
        Spacer(Modifier.height(10.dp))
        MacroRow("Углеводы", ui.carbs, plan.carbsG, c.carbs)
    }
}

/** Кнопки добавления: фото — главный способ, поэтому основной цвет. */
@Composable
private fun AddButton(text: String, icon: ImageVector, modifier: Modifier, primary: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 60.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.medium,
        colors = if (primary) {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            ButtonDefaults.filledTonalButtonColors()
        },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null)
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun MealSection(
    meal: Meal,
    entries: List<FoodEntryEntity>,
    onAdd: () -> Unit,
    onOpen: (FoodEntryEntity) -> Unit,
) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(meal.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    if (entries.isEmpty()) "Пока пусто" else fmtKcal(entries.sumOf { it.kcal }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onAdd) {
                Icon(Icons.Outlined.Add, contentDescription = "Добавить в «${meal.title}»")
            }
        }
        entries.forEachIndexed { i, e ->
            if (i == 0) Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ListItem(
                onClick = { onOpen(e) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                supportingContent = {
                    Column {
                        if (e.grams > 0) Text("${fmtInt(e.grams)} г", style = MaterialTheme.typography.bodySmall)
                        MacroLegendInline(e.protein, e.fat, e.carbs)
                    }
                },
                trailingContent = { Text(fmtInt(e.kcal), style = MaterialTheme.typography.titleSmall) },
            ) { Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun SheetOption(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
    ) { Text(title) }
}

/** Правка записи: масса (калории и БЖУ пересчитываются пропорционально) или удаление. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntrySheet(
    entry: FoodEntryEntity,
    onDismiss: () -> Unit,
    onSave: (FoodEntryEntity) -> Unit,
    onDelete: () -> Unit,
) {
    val byGrams = entry.grams > 0
    var value by remember(entry.id) { mutableStateOf(fmtInt(if (byGrams) entry.grams else entry.kcal).replace(" ", "")) }
    var meal by remember(entry.id) { mutableStateOf(entry.meal) }
    val v = parseNumber(value)?.takeIf { it > 0 && it < 5000 }
    val k = v?.let { if (byGrams) it / entry.grams else it / entry.kcal.coerceAtLeast(1.0) } ?: 1.0
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.name, style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                NumberField(
                    if (byGrams) "Масса" else "Калории",
                    value,
                    { value = it },
                    Modifier.width(150.dp),
                    suffix = if (byGrams) "г" else "ккал",
                    error = if (v == null) "Введите число" else null,
                    decimal = false,
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(fmtKcal(entry.kcal * k), style = MaterialTheme.typography.titleLarge)
                    MacroLegendInline(entry.protein * k, entry.fat * k, entry.carbs * k)
                }
            }
            MealChoice(meal, { meal = it })
            Button(
                onClick = {
                    onSave(
                        entry.copy(
                            meal = meal,
                            grams = if (byGrams) v ?: entry.grams else entry.grams,
                            kcal = entry.kcal * k,
                            protein = entry.protein * k,
                            fat = entry.fat * k,
                            carbs = entry.carbs * k,
                        ),
                    )
                },
                enabled = v != null,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Сохранить") }
            TextButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Удалить из дневника")
            }
        }
    }
}
