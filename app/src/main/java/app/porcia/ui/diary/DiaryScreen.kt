package app.porcia.ui.diary

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import app.porcia.ui.components.HueBadge
import app.porcia.ui.components.SwipeToDelete
import app.porcia.ui.theme.AnimatedNumber
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.hue
import app.porcia.ui.theme.pressScale
import app.porcia.ui.theme.springClickable
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.Meal
import app.porcia.domain.food.Nutrients
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.ui.RU
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.MealChoice
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import app.porcia.ui.theme.ItemTitle
import app.porcia.ui.theme.LocalDataColors
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.domain.food.NutrientAnalysis
import app.porcia.domain.food.NutrientIntake
import app.porcia.domain.food.NutrientNorms
import app.porcia.domain.food.NutrientReport
import app.porcia.domain.Sex
import app.porcia.ui.nutrients.diaryNutrientsLine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.sqrt

data class DiaryUi(
    val day: LocalDate = LocalDate.now(),
    val entries: List<FoodEntryEntity> = emptyList(),
    val plan: NutritionPlan? = null,
    /** Витамины и минералы за день — для короткой строки под приёмами пищи. */
    val nutrients: NutrientReport? = null,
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
        container.userProfile,
    ) { d, all, profile ->
        val entries = all.filter { it.epochDay == d.toEpochDay() }
        val plan = profile?.let { NutritionCalculator.plan(it) }
        val report = if (entries.isEmpty()) {
            null
        } else {
            NutrientAnalysis.report(
                entries.map { NutrientIntake(it.epochDay, it.kcal, it.micros) },
                NutrientNorms.forPerson(profile?.sex ?: Sex.FEMALE, profile?.age ?: 30, plan?.targetKcal?.toDouble() ?: 2000.0),
            )
        }
        DiaryUi(d, entries, plan, report)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiaryUi())

    fun setDay(d: LocalDate) {
        day.value = d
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
fun DiaryScreen(
    vm: DiaryViewModel,
    onNutrients: (LocalDate) -> Unit = {},
    onAdd: (AddMethod, LocalDate, Meal) -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val day by vm.day.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var sheetMeal by remember { mutableStateOf<Meal?>(null) }
    var editing by remember { mutableStateOf<FoodEntryEntity?>(null) }
    val today = LocalDate.now()
    val defaultMeal = if (day == today) defaultMeal() else Meal.LUNCH
    val hues = LocalHues.current

    /** Удалить и предложить вернуть: и из листа записи, и после смахивания. */
    fun deleteWithUndo(entry: FoodEntryEntity) {
        vm.delete(entry)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(
                "«${entry.name}» удалено",
                actionLabel = "Вернуть",
                duration = SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) vm.restore(entry)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "header") {
                Column(Modifier.statusBarsPadding()) {
                    DayHeader(day, today, onToday = vm::today)
                    WeekStrip(day, today, onPick = vm::setDay)
                }
            }
            item(key = "summary") { ui.plan?.let { PlateSummary(ui, it) } }
            item(key = "actions") {
                Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AddAction("Фото еды", PlateIcons.Camera, hue = null, Modifier.weight(1f)) {
                        onAdd(AddMethod.PHOTO, day, defaultMeal)
                    }
                    AddAction("Штрихкод", PlateIcons.Barcode, hue = hues.berry, Modifier.weight(1f)) {
                        onAdd(AddMethod.BARCODE, day, defaultMeal)
                    }
                    AddAction("Вручную", PlateIcons.Pencil, hue = hues.sage, Modifier.weight(1f)) {
                        onAdd(AddMethod.MANUAL, day, defaultMeal)
                    }
                }
            }
            Meal.entries.forEach { meal ->
                item(key = meal.name) {
                    MealCard(
                        meal = meal,
                        entries = ui.entries.filter { it.meal == meal },
                        onAdd = { sheetMeal = meal },
                        onOpen = { editing = it },
                        onDelete = ::deleteWithUndo,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (meal == Meal.BREAKFAST) 20.dp else 12.dp),
                    )
                }
            }
            ui.nutrients?.let { report ->
                item(key = "nutrients") {
                    NutrientsTeaser(report, Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp)) { onNutrients(day) }
                }
            }
        }
    }

    sheetMeal?.let { meal ->
        ModalBottomSheet(onDismissRequest = { sheetMeal = null }) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    "Добавить: ${meal.title.lowercase()}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                SheetOption("Сфотографировать еду", "Блюдо узнаётся на телефоне, без интернета", PlateIcons.Camera) {
                    sheetMeal = null
                    onAdd(AddMethod.PHOTO, day, meal)
                }
                SheetOption("Сканировать штрихкод", "Найдём продукт по коду на упаковке", PlateIcons.Barcode) {
                    sheetMeal = null
                    onAdd(AddMethod.BARCODE, day, meal)
                }
                SheetOption("Найти или ввести вручную", "Справочник блюд, свои продукты, только калории", PlateIcons.Pencil) {
                    sheetMeal = null
                    onAdd(AddMethod.MANUAL, day, meal)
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
                deleteWithUndo(entry)
            },
        )
    }
}

private val weekdayDate = DateTimeFormatter.ofPattern("EEEE, d MMMM", RU)

/** «Сегодня, воскресенье, 6 декабря», «Вчера, суббота, 5 декабря», «Пятница, 4 декабря». */
fun dayTitle(day: LocalDate, today: LocalDate = LocalDate.now()): String {
    val rest = day.format(weekdayDate)
    return when (day) {
        today -> "Сегодня, $rest"
        today.minusDays(1) -> "Вчера, $rest"
        today.plusDays(1) -> "Завтра, $rest"
        else -> rest.replaceFirstChar { it.uppercase(RU) }
    }
}

@Composable
private fun DayHeader(day: LocalDate, today: LocalDate, onToday: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            dayTitle(day, today),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        AnimatedVisibility(
            day != today,
            enter = fadeIn(tween(PorciaMotion.SHORT)) + scaleIn(PorciaMotion.spatial(), initialScale = 0.8f),
            exit = fadeOut(tween(PorciaMotion.SHORT)) + scaleOut(tween(PorciaMotion.SHORT), targetScale = 0.8f),
        ) {
            TextButton(onClick = onToday) { Text("Сегодня") }
        }
    }
}

private const val WEEKS_BACK = 520
private val shortDays = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
private val fullDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", RU)

private fun weekStart(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/**
 * Неделя с понедельника по воскресенье. Листается вбок по неделям (на 10 лет назад и на
 * неделю вперёд); при перелистывании выбирается тот же день недели.
 */
@Composable
private fun WeekStrip(day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val thisWeek = weekStart(today)
    val count = WEEKS_BACK + 2
    fun pageOf(d: LocalDate) = (WEEKS_BACK + ChronoUnit.WEEKS.between(thisWeek, weekStart(d)).toInt()).coerceIn(0, count - 1)
    fun weekOf(page: Int) = thisWeek.plusWeeks((page - WEEKS_BACK).toLong())
    val pager = rememberPagerState(initialPage = pageOf(day)) { count }
    val current by rememberUpdatedState(day)

    LaunchedEffect(day) {
        val p = pageOf(day)
        if (pager.currentPage != p) pager.animateScrollToPage(p)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p ->
            if (p != pageOf(current)) onPick(weekOf(p).plusDays((current.dayOfWeek.value - 1).toLong()))
        }
    }

    HorizontalPager(pager, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp)) { page ->
        val start = weekOf(page)
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until 7) {
                val d = start.plusDays(i.toLong())
                DayCell(shortDays[i], d, selected = d == day, isToday = d == today, Modifier.weight(1f)) { onPick(d) }
            }
        }
    }
}

@Composable
private fun DayCell(label: String, d: LocalDate, selected: Boolean, isToday: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // Выбор дня: заливка проявляется, кружок чуть «подпрыгивает» пружиной.
    val fill by animateColorAsState(if (selected) cs.primary else cs.primary.copy(alpha = 0f), tween(PorciaMotion.SHORT), label = "dayFill")
    val ink by animateColorAsState(if (selected) cs.onPrimary else cs.onSurface, tween(PorciaMotion.SHORT), label = "dayInk")
    val pop by animateFloatAsState(if (selected) 1f else 0.86f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "dayPop")
    Column(
        modifier
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(16.dp))
            .springClickable(role = Role.Tab, pressed = 0.92f, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = d.format(fullDay) + if (isToday) ", сегодня" else ""
                this.selected = selected
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) cs.onSurface else cs.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        scaleX = pop
                        scaleY = pop
                    }
                    .clip(CircleShape)
                    .background(fill)
                    .then(if (isToday && !selected) Modifier.border(1.5.dp, cs.primary, CircleShape) else Modifier),
            )
            Text(
                d.dayOfMonth.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = ink,
            )
        }
    }
}

/**
 * Сводка дня: кольцо-тарелка с остатком калорий, рядом — сколько съедено; ниже полосы БЖУ.
 * Кольцо заливается градиентом шафран → терракота и доезжает до значения пружиной; числа
 * досчитывают. При смене дня всё перетекает от прежних значений к новым.
 */
@Composable
private fun PlateSummary(ui: DiaryUi, plan: NutritionPlan) {
    val plate = LocalPlateColors.current
    val hues = LocalHues.current
    val cs = MaterialTheme.colorScheme
    val c = LocalDataColors.current
    val reduced = LocalReducedMotion.current
    val eaten = ui.kcal
    val remaining = plan.targetKcal - eaten
    val over = remaining < 0
    val target = if (plan.targetKcal > 0) (eaten / plan.targetKcal).toFloat().coerceIn(0f, 1f) else 0f
    val sweep = remember { Animatable(if (reduced) target else 0f) }
    LaunchedEffect(target) {
        if (reduced) sweep.snapTo(target) else sweep.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 60f))
    }
    val ringStart = plate.ringStart
    val ringEnd = cs.primary
    Column {
        Row(
            Modifier
                .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(Brush.linearGradient(listOf(plate.oat, hues.clay.container)))
                .padding(20.dp)
                .clearAndSetSemantics {
                    contentDescription = (if (over) "Сверх нормы ${fmtInt(-remaining)} ккал" else "Осталось ${fmtInt(remaining)} ккал") +
                        ", съедено ${fmtInt(eaten)} из ${fmtKcal(plan.targetKcal)}"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(164.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(164.dp)) {
                    val ring = 12.dp.toPx()
                    val r = 70.dp.toPx()
                    drawCircle(plate.ringTrack, radius = r, style = Stroke(ring))
                    val f = sweep.value
                    if (f > 0.001f) {
                        // Градиент растягивается на длину дуги: начало всегда шафран, конец — терракота.
                        rotate(-90f) {
                            drawArc(
                                Brush.sweepGradient(0f to ringStart, f.coerceAtLeast(0.05f) to ringEnd, 1f to ringEnd),
                                startAngle = 0f,
                                sweepAngle = 360f * f,
                                useCenter = false,
                                topLeft = Offset(center.x - r, center.y - r),
                                size = Size(2 * r, 2 * r),
                                style = Stroke(ring, cap = StrokeCap.Butt),
                            )
                        }
                        // Скруглённые концы рисуем сами — иначе начальный конец берёт цвет конца градиента.
                        drawCircle(ringStart, radius = ring / 2, center = Offset(center.x, center.y - r))
                        val a = Math.toRadians((360.0 * f) - 90.0)
                        drawCircle(ringEnd, radius = ring / 2, center = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat()))
                    }
                    drawCircle(cs.background, radius = 56.dp.toPx())
                    drawCircle(plate.plateRim, radius = 56.dp.toPx(), style = Stroke(1.dp.toPx()))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val big = if (over) -remaining else remaining
                    AnimatedNumber(
                        big,
                        { (if (over) "+" else "") + fmtInt(it) },
                        style = if (fmtInt(big).length >= 5) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
                        from = plan.targetKcal.toDouble(),
                    )
                    Text(
                        if (over) "ккал сверх\nнормы" else "ккал осталось",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(104.dp),
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Съедено", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                AnimatedNumber(eaten, { fmtInt(it) }, style = MaterialTheme.typography.headlineMedium)
                Text("из ${fmtKcal(plan.targetKcal)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        AnimatedVisibility(over, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            NoteText(
                "Один такой день не страшен — ориентируйтесь на среднее за неделю.",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
            )
        }
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp)) {
            MacroLine("Белки", ui.protein, plan.proteinG, c.protein)
            MacroLine("Жиры", ui.fat, plan.fatG, c.fat)
            MacroLine("Углеводы", ui.carbs, plan.carbsG, c.carbs)
        }
    }
}

/** «Белки ━━━━━━━━──── 78 / 107 г». Перебор — заштрихованный хвост полосы и метка «+1». */
@Composable
private fun MacroLine(name: String, eaten: Double, target: Int, color: Color) {
    val density = LocalDensity.current
    // Колонки растут вместе с системным размером шрифта, чтобы полосы оставались на одной линии.
    val labelW = with(density) { 76.sp.toDp() }
    val valueW = with(density) { 112.sp.toDp() }
    val overBy = (eaten - target).takeIf { target > 0 && it >= 0.5 }
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clearAndSetSemantics {
                contentDescription = "$name: ${fmtInt(eaten)} из $target г" + (overBy?.let { ", на ${fmtInt(it)} г больше" } ?: "")
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.width(labelW), maxLines = 1)
        MacroBar(eaten, target, color, Modifier.weight(1f))
        Row(Modifier.width(valueW), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(overBy != null, enter = fadeIn() + scaleIn(initialScale = 0.6f), exit = fadeOut()) {
                Text(
                    "+${fmtInt(overBy ?: 0.0)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .border(BorderStroke(1.dp, cs.onSurfaceVariant), RoundedCornerShape(8.dp))
                        .padding(horizontal = 5.dp),
                )
            }
            AnimatedNumber(eaten, { "${fmtInt(it)} / $target г" }, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun MacroBar(eaten: Double, target: Int, color: Color, modifier: Modifier) {
    val track = LocalPlateColors.current.meterTrack
    val reduced = LocalReducedMotion.current
    val shown = remember { Animatable(if (reduced) eaten.toFloat() else 0f) }
    LaunchedEffect(eaten) {
        if (reduced) shown.snapTo(eaten.toFloat()) else shown.animateTo(eaten.toFloat(), tween(700, easing = PorciaMotion.Emphasized))
    }
    Canvas(modifier.height(8.dp)) {
        val value = shown.value.toDouble()
        val radius = CornerRadius(size.height / 2)
        val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, radius)) }
        clipPath(shape) {
            drawRect(track)
            if (target <= 0 || value <= 0) return@clipPath
            if (value <= target) {
                drawRoundRect(color, size = Size(size.width * (value / target).toFloat(), size.height), cornerRadius = radius)
            } else {
                // Норма — сплошная заливка, перебор — штриховка (видна и без различения цвета).
                val solid = (size.width * (target / value).toFloat()).coerceAtMost(size.width - 12.dp.toPx())
                drawRect(color, size = Size(solid, size.height))
                clipRect(left = solid) {
                    val step = 4.dp.toPx() * sqrt(2f)
                    var x = solid - size.height
                    while (x < size.width) {
                        drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 2.dp.toPx())
                        x += step
                    }
                }
            }
        }
    }
}

/** Способ добавить еду: круглая кнопка 56 dp и подпись под ней. Фото — главный способ, залит терракотой. */
@Composable
private fun AddAction(text: String, icon: ImageVector, hue: Hue?, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier
            .heightIn(min = 88.dp)
            .clip(RoundedCornerShape(16.dp))
            .springClickable(pressed = 0.92f, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(hue?.container ?: cs.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = hue?.content ?: cs.onPrimary)
        }
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, textAlign = TextAlign.Center)
    }
}

private val Meal.icon: ImageVector
    get() = when (this) {
        Meal.BREAKFAST -> PlateIcons.Breakfast
        Meal.LUNCH -> PlateIcons.Lunch
        Meal.DINNER -> PlateIcons.Dinner
        Meal.SNACK -> PlateIcons.Snack
    }

/**
 * Приём пищи: свой значок и оттенок, калории — цветной плашкой. Записи можно смахнуть влево,
 * чтобы удалить; карточка плавно меняет высоту, когда записи добавляются или исчезают.
 */
@Composable
private fun MealCard(
    meal: Meal,
    entries: List<FoodEntryEntity>,
    onAdd: () -> Unit,
    onOpen: (FoodEntryEntity) -> Unit,
    onDelete: (FoodEntryEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hue = meal.hue
    val divider = LocalPlateColors.current.rowDivider
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant),
    ) {
        Column(Modifier.animateContentSize(PorciaMotion.spatial())) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = if (entries.isEmpty()) 8.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HueBadge(meal.icon, hue, size = 36.dp)
                Spacer(Modifier.width(12.dp))
                Text(meal.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                val kcal = entries.sumOf { it.kcal }
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (kcal > 0) hue.container else Color.Transparent)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    AnimatedNumber(
                        kcal,
                        { fmtKcal(it) },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (kcal > 0) hue.content else cs.onSurfaceVariant,
                        from = null,
                    )
                }
                if (entries.isNotEmpty()) {
                    // В макете «Добавить» есть только у пустого приёма; здесь — тихий плюс, чтобы
                    // дописать блюдо именно в этот приём, не выбирая его заново.
                    IconButton(onClick = onAdd, modifier = Modifier.size(48.dp)) {
                        Icon(PlateIcons.Plus, contentDescription = "Добавить в «${meal.title}»", tint = cs.onSurfaceVariant)
                    }
                } else {
                    Spacer(Modifier.width(8.dp))
                }
            }
            if (entries.isEmpty()) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = divider)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(PlateIcons.EmptyPlate, contentDescription = null, tint = hue.accent.copy(alpha = 0.7f), modifier = Modifier.size(40.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Пока ничего не записано",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    val source = remember { MutableInteractionSource() }
                    Button(
                        onClick = onAdd,
                        interactionSource = source,
                        modifier = Modifier
                            .height(48.dp)
                            .pressScale(source)
                            .semantics { contentDescription = "Добавить в «${meal.title}»" },
                        contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = hue.container, contentColor = hue.content),
                    ) {
                        Icon(PlateIcons.Plus, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Добавить")
                    }
                }
            } else {
                entries.forEach { e ->
                    key(e.id) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = divider)
                        SwipeToDelete(onDelete = { onDelete(e) }, actionLabel = "Удалить «${e.name}»") {
                            EntryRow(e) { onOpen(e) }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun EntryRow(e: FoodEntryEntity, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val details = listOfNotNull(
        if (e.grams > 0) "${fmtInt(e.grams)} г" else null,
        "Б ${fmtInt(e.protein)}",
        "Ж ${fmtInt(e.fat)}",
        "У ${fmtInt(e.carbs)}",
    ).joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(e.name, style = ItemTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(details, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            buildAnnotatedString {
                append(fmtInt(e.kcal))
                withStyle(SpanStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = cs.onSurfaceVariant)) { append(" ккал") }
            },
            style = ItemTitle,
            maxLines = 1,
        )
    }
}

@Composable
private fun SheetOption(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    ListItem(
        onClick = onClick,
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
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
                            micros = Nutrients.decode(entry.micros).scaled(k).encode(),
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

/** Ссылка на витамины и минералы: главное одной строкой и что стоит добрать. */
@Composable
private fun NutrientsTeaser(report: NutrientReport, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Surface(
        onClick = onOpen,
        interactionSource = source,
        modifier = modifier.fillMaxWidth().pressScale(source, 0.98f),
        shape = MaterialTheme.shapes.large,
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            HueBadge(PlateIcons.Leaf, LocalHues.current.mint, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Витамины и минералы", style = MaterialTheme.typography.titleMedium)
                val gaps = report.gaps.take(3).joinToString(", ") { it.nutrient.title.replaceFirstChar(Char::lowercase) }
                val excess = report.excess.take(2).joinToString(", ") { it.nutrient.title.replaceFirstChar(Char::lowercase) }
                val line = when {
                    excess.isNotEmpty() -> "Больше нормы: $excess"
                    gaps.isNotEmpty() -> "Добрать: $gaps"
                    report.coverage < NutrientAnalysis.MIN_COVERAGE -> "Мало данных о составе — откройте, чтобы узнать подробнее"
                    else -> "По известным данным всё в норме"
                }
                Text(line, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                diaryNutrientsLine(report).takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Icon(PlateIcons.ChevronRight, contentDescription = null, tint = cs.onSurfaceVariant)
        }
    }
}
