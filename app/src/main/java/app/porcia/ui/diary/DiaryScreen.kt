package app.porcia.ui.diary

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.animation.slideInHorizontally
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
import app.porcia.data.insights
import app.porcia.data.dayNutrients
import app.porcia.data.dayReview
import app.porcia.data.tipAfterLogging
import app.porcia.domain.advice.AdvicePlace
import app.porcia.domain.advice.DayReview
import app.porcia.domain.advice.Tip
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import app.porcia.domain.food.IdeaFood
import app.porcia.domain.food.Leftover
import app.porcia.domain.food.MealIdea
import app.porcia.domain.food.MealIdeas
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.Slot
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
import app.porcia.domain.food.NutrientReport
import app.porcia.domain.food.NutrientAnalysis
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
    /** Итог дня: вечером за сегодня, для прошедших дней — всегда. */
    val review: DayReview? = null,
    /** Что можно повторить одним нажатием в пустом приёме пищи: последний такой приём за неделю. */
    val repeat: Map<Meal, RepeatMeal> = emptyMap(),
) {
    val kcal get() = entries.sumOf { it.kcal }
    val protein get() = entries.sumOf { it.protein }
    val fat get() = entries.sumOf { it.fat }
    val carbs get() = entries.sumOf { it.carbs }
}

/** Приём пищи из недавнего дня — «как вчера». */
data class RepeatMeal(val from: LocalDate, val entries: List<FoodEntryEntity>) {
    val kcal get() = entries.sumOf { it.kcal }
}

/** Для каждого приёма — самый недавний день из [list], когда он был записан. */
internal fun repeatCandidates(list: List<FoodEntryEntity>): Map<Meal, RepeatMeal> =
    list.groupBy { it.meal }.mapValues { (_, entries) ->
        val last = entries.maxOf { it.epochDay }
        RepeatMeal(LocalDate.ofEpochDay(last), entries.filter { it.epochDay == last })
    }

/** «вчера», «в пятницу», «во вторник» — когда был повторяемый приём. */
internal fun whenLabel(from: LocalDate, day: LocalDate): String = when (ChronoUnit.DAYS.between(from, day)) {
    1L -> "вчера"
    else -> when (from.dayOfWeek) {
        DayOfWeek.MONDAY -> "в понедельник"
        DayOfWeek.TUESDAY -> "во вторник"
        DayOfWeek.WEDNESDAY -> "в среду"
        DayOfWeek.THURSDAY -> "в четверг"
        DayOfWeek.FRIDAY -> "в пятницу"
        DayOfWeek.SATURDAY -> "в субботу"
        DayOfWeek.SUNDAY -> "в воскресенье"
    }
}

/** Подсказка после записи: к каким строкам дневника она относится и за какой день. */
data class ShownTip(val tip: Tip, val ids: Set<Long>, val about: String, val day: LocalDate)

/** С этого часа за сегодня показывается итог дня. */
const val REVIEW_HOUR = 19

@OptIn(ExperimentalCoroutinesApi::class)
class DiaryViewModel(
    private val container: AppContainer,
    /** Выбранный день — общий с кнопкой «+» на панели: она добавляет в тот день, что открыт. */
    val day: MutableStateFlow<LocalDate> = MutableStateFlow(LocalDate.now()),
) : ViewModel() {
    private val weekly = container.insights().map { i -> i?.report?.at(AdvicePlace.DIARY).orEmpty() }

    private val repeats = day.flatMapLatest { d ->
        container.diary.entriesBetween(d.minusDays(7), d.minusDays(1)).map(::repeatCandidates)
    }

    val ui: StateFlow<DiaryUi> = combine(
        day,
        day.flatMapLatest { container.diary.entries(it) },
        container.userProfile,
        weekly,
        repeats,
    ) { d, all, profile, week, rep ->
        val entries = all.filter { it.epochDay == d.toEpochDay() }
        val plan = profile?.let { NutritionCalculator.plan(it) }
        val report = dayNutrients(entries, profile, plan)
        val today = LocalDate.now()
        val evening = d.isBefore(today) || (d == today && LocalTime.now().hour >= REVIEW_HOUR)
        val review = if (evening && plan != null) dayReview(entries, plan, report, week, isToday = d == today) else null
        DiaryUi(d, entries, plan, report, review, rep)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiaryUi())

    val eveningSummary: StateFlow<Boolean> = container.profileStore.eveningSummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val lastTip = MutableStateFlow<ShownTip?>(null)

    /** Подсказка видна, пока открыт её день и в дневнике есть запись, к которой она относится. */
    val tip: StateFlow<ShownTip?> = combine(lastTip, ui) { t, u ->
        t?.takeIf { u.day == it.day && u.entries.any { e -> e.id in it.ids } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val shownToday = mutableSetOf<String>()
    private var shownDay: LocalDate? = null

    init {
        viewModelScope.launch {
            // Только то, что записано, пока дневник открыт в этой сессии: старое не всплывает заново.
            var lastSeq = container.diary.lastLogged.value?.seq ?: 0L
            container.diary.lastLogged.collect { logged ->
                if (logged == null || logged.seq <= lastSeq) return@collect
                lastSeq = logged.seq
                val today = LocalDate.now()
                if (logged.entries.any { it.epochDay != today.toEpochDay() }) return@collect
                val profile = container.userProfile.first() ?: return@collect
                val plan = NutritionCalculator.plan(profile)
                val dayEntries = container.diary.entries(today).first().filter { it.epochDay == today.toEpochDay() }
                if (shownDay != today) {
                    shownToday.clear()
                    shownDay = today
                }
                val tip = tipAfterLogging(logged, dayEntries, plan, LocalTime.now(), shownToday)
                if (tip == null) {
                    lastTip.value = null
                    return@collect
                }
                shownToday += tip.id
                val about = logged.entries.singleOrNull()?.name?.let { "К записи «$it»" } ?: "К записи с фото"
                lastTip.value = ShownTip(tip, logged.ids, about, today)
            }
        }
    }

    /** Что записали последним — эти строки дневника на миг подсвечиваются. */
    val lastLogged = container.diary.lastLogged

    private val catalogIdeas by lazy { MealIdeas.catalogFoods(container.catalog) }

    /** «Что съесть на оставшееся» — только за сегодня, пока норма не набрана. */
    val ideas: StateFlow<IdeasUi?> = combine(
        ui,
        container.diary.entriesBetween(LocalDate.now().minusDays(45), LocalDate.now().minusDays(1)),
        container.diary.recentProducts(),
    ) { u, history, products ->
        val plan = u.plan ?: return@combine null
        if (u.day != LocalDate.now()) return@combine null
        val left = Leftover(plan.targetKcal - u.kcal, plan.proteinG - u.protein, plan.fatG - u.fat, plan.carbsG - u.carbs)
        val fromDiary = MealIdeas.mineFromDiary(
            history.map { MealIdeas.Logged(it.name, it.grams, it.kcal, it.protein, it.fat, it.carbs, it.meal.slot, it.micros) },
        )
        val known = fromDiary.map { it.name.lowercase() }.toSet()
        val fromProducts = products.asSequence()
            .filter { it.name.lowercase() !in known }
            .filter { p ->
                val g = p.servingGrams ?: 100.0
                MealIdeas.suitable(p.name, g, p.kcal100 * g / 100, Nutrients.decode(p.micros)[Nutrient.SUGARS]?.let { it * g / 100 })
            }
            .take(15)
            .map { p ->
                IdeaFood(
                    key = "product:" + p.id, name = p.name, kcal100 = p.kcal100, protein100 = p.protein100, fat100 = p.fat100,
                    carbs100 = p.carbs100, portion = p.servingGrams ?: 100.0, roles = emptySet(), mine = true,
                    slots = setOf(Slot.SNACK), micros100 = p.micros, barcode = p.barcode,
                )
            }.toList()
        val ideas = MealIdeas.plan(left, LocalTime.now().hour, u.entries.map { it.meal.slot }.toSet(), catalogIdeas, fromDiary + fromProducts)
        ideas?.takeIf { it.ideas.isNotEmpty() }?.let { IdeasUi(it, left.kcal, left.protein) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Записать вариант в сегодняшний дневник; вернёт номера строк для «Отменить». */
    suspend fun addIdea(idea: MealIdea, meal: Meal): Set<Long> =
        container.diary.log(idea.entries(LocalDate.now().toEpochDay(), meal))

    /** Повторить приём из недавнего дня в выбранный день; вернёт номера новых строк для «Отменить». */
    suspend fun repeat(meal: Meal, from: RepeatMeal, into: LocalDate): Set<Long> {
        val now = System.currentTimeMillis()
        val copies = from.entries.mapIndexed { i, e -> e.copy(id = 0, epochDay = into.toEpochDay(), createdAt = now + i) }
        return container.diary.log(copies)
    }

    fun undoRepeat(ids: Set<Long>) = viewModelScope.launch {
        ui.value.entries.filter { it.id in ids }.forEach { container.diary.delete(it) }
    }

    fun dismissTip() {
        lastTip.value = null
    }

    fun setEveningSummary(on: Boolean) = viewModelScope.launch { container.profileStore.setEveningSummary(on) }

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
    /** Включить итог дня в 21:00: спросить разрешение на уведомления и запланировать. */
    onEnableSummary: () -> Unit = {},
    onAdd: (AddMethod, LocalDate, Meal) -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val day by vm.day.collectAsStateWithLifecycle()
    val tip by vm.tip.collectAsStateWithLifecycle()
    val summaryOn by vm.eveningSummary.collectAsStateWithLifecycle()
    val ideas by vm.ideas.collectAsStateWithLifecycle()
    val logged by vm.lastLogged.collectAsStateWithLifecycle()
    val reduced = LocalReducedMotion.current
    // Только что записанное (последние секунды) — эти строки на миг подсвечиваются.
    val freshIds = logged?.takeIf { System.currentTimeMillis() - it.at < 8_000 }?.ids.orEmpty()

    // Смена дня читается направлением: более поздний день въезжает справа, более ранний — слева.
    val dayShift = remember { Animatable(0f) }
    var shownDay by remember { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(ui.day, ui.plan != null) {
        if (ui.plan == null) return@LaunchedEffect
        val prev = shownDay
        shownDay = ui.day
        if (prev != null && prev != ui.day && !reduced) {
            dayShift.snapTo(if (ui.day.isAfter(prev)) 1f else -1f)
            dayShift.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 300f))
        }
    }
    val daySlide = Modifier.graphicsLayer {
        val f = dayShift.value
        translationX = f * 72.dp.toPx()
        alpha = 1f - kotlin.math.abs(f) * 0.8f
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var sheetMeal by remember { mutableStateOf<Meal?>(null) }
    var editing by remember { mutableStateOf<FoodEntryEntity?>(null) }
    val today = LocalDate.now()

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
            item(key = "summary") { ui.plan?.let { DayRings(ui, it, daySlide, justLogged = freshIds.isNotEmpty()) } }
            item(key = "tip") {
                // Подсказка въезжает сбоку и уходит туда же, куда её смахнули; место под ней
                // раскрывается и схлопывается вместе с ней.
                var last by remember { mutableStateOf(tip) }
                if (tip != null) last = tip
                AnimatedVisibility(
                    visible = tip != null,
                    enter = expandVertically(PorciaMotion.spatial()) + slideInHorizontally(PorciaMotion.spatial()) { it / 3 } +
                        fadeIn(tween(PorciaMotion.MEDIUM)),
                    exit = shrinkVertically(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized)) + fadeOut(tween(PorciaMotion.SHORT)),
                ) {
                    last?.let { t ->
                        TipCard(t.tip, t.about, onDismiss = vm::dismissTip, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                    }
                }
            }
            ui.review?.let { review ->
                item(key = "review") {
                    DayReviewCard(
                        review,
                        onNotify = if (summaryOn) null else onEnableSummary,
                        modifier = Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp).then(daySlide),
                    )
                }
            }
            Meal.entries.forEach { meal ->
                item(key = meal.name) {
                    val entries = ui.entries.filter { it.meal == meal }
                    MealCard(
                        meal = meal,
                        entries = entries,
                        fresh = freshIds,
                        repeat = ui.repeat[meal]?.takeIf { entries.isEmpty() },
                        day = ui.day,
                        onAdd = { sheetMeal = meal },
                        onRepeat = { from ->
                            scope.launch {
                                val ids = vm.repeat(meal, from, ui.day)
                                snackbar.currentSnackbarData?.dismiss()
                                val r = snackbar.showSnackbar(
                                    "${meal.title} — как ${whenLabel(from.from, ui.day)}: ${fmtKcal(from.kcal)}",
                                    actionLabel = "Отменить",
                                    duration = SnackbarDuration.Short,
                                )
                                if (r == SnackbarResult.ActionPerformed) vm.undoRepeat(ids)
                            }
                        },
                        onOpen = { editing = it },
                        onDelete = ::deleteWithUndo,
                        modifier = Modifier
                            .padding(start = 16.dp, end = 16.dp, top = if (meal == Meal.BREAKFAST) 20.dp else 12.dp)
                            .then(daySlide),
                    )
                }
            }
            ideas?.takeIf { ui.day == today }?.let { ideasUi ->
                item(key = "ideas") {
                    MealIdeasCard(
                        ideasUi,
                        onAdd = { idea ->
                            val meal = ideasUi.plan.slot.meal
                            scope.launch {
                                val ids = vm.addIdea(idea, meal)
                                snackbar.currentSnackbarData?.dismiss()
                                val r = snackbar.showSnackbar(
                                    "${meal.title}: добавлено ${fmtKcal(idea.kcal)}",
                                    actionLabel = "Отменить",
                                    duration = SnackbarDuration.Short,
                                )
                                if (r == SnackbarResult.ActionPerformed) vm.undoRepeat(ids)
                            }
                        },
                        modifier = Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp).then(daySlide),
                    )
                }
            }
            ui.nutrients?.let { report ->
                item(key = "nutrients") {
                    NutrientsTeaser(report, Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp).then(daySlide)) { onNutrients(day) }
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
    fresh: Set<Long>,
    repeat: RepeatMeal?,
    day: LocalDate,
    onAdd: () -> Unit,
    onRepeat: (RepeatMeal) -> Unit,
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
                if (repeat != null) RepeatRow(meal, repeat, day) { onRepeat(repeat) }
            } else {
                entries.forEach { e ->
                    key(e.id) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = divider)
                        SwipeToDelete(onDelete = { onDelete(e) }, actionLabel = "Удалить «${e.name}»") {
                            EntryRow(e, fresh = e.id in fresh, hue = hue) { onOpen(e) }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/**
 * «Как вчера»: последний такой приём за неделю — одним нажатием. Видно, что именно повторится
 * и сколько это калорий; после нажатия можно отменить из уведомления внизу.
 */
@Composable
private fun RepeatRow(meal: Meal, repeat: RepeatMeal, day: LocalDate, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val hue = meal.hue
    val names = repeat.entries.joinToString(", ") { it.name }
    Row(
        Modifier
            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(hue.container.copy(alpha = 0.55f))
            .springClickable(pressed = 0.97f, onClickLabel = "Повторить", onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PlateIcons.Repeat, contentDescription = null, tint = hue.content, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Как ${whenLabel(repeat.from, day)} · ${fmtKcal(repeat.kcal)}",
                style = MaterialTheme.typography.titleSmall,
                color = hue.content,
            )
            Text(names, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text("Повторить", style = MaterialTheme.typography.labelLarge, color = hue.content)
    }
}

/**
 * Строка записи. Только что добавленная на секунду подсвечивается цветом приёма и гаснет —
 * глаз сразу находит, куда легла еда.
 */
@Composable
private fun EntryRow(e: FoodEntryEntity, fresh: Boolean, hue: Hue, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val reduced = LocalReducedMotion.current
    val glow = remember { Animatable(if (fresh && !reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (glow.value > 0f) {
            kotlinx.coroutines.delay(450)
            glow.animateTo(0f, tween(1800, easing = PorciaMotion.EmphasizedDecelerate))
        }
    }
    val glowColor = hue.container
    val barColor = hue.accent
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
            .drawBehind {
                val g = glow.value
                if (g > 0f) {
                    drawRect(glowColor.copy(alpha = g))
                    drawRect(barColor.copy(alpha = g), size = Size(3.dp.toPx(), size.height))
                }
            }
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
