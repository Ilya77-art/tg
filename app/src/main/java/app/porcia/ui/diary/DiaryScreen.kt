package app.porcia.ui.diary

import app.porcia.ui.components.GramField
import app.porcia.data.vision.ModelState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import app.porcia.ui.ChromeScroll
import app.porcia.ui.LocalChrome
import app.porcia.ui.TopBarHeight
import app.porcia.ui.chromeTopSpace
import kotlinx.coroutines.delay
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.porcia.ui.sheet.LocalSheets
import app.porcia.domain.food.Spread
import app.porcia.domain.food.VoiceMeal
import kotlinx.coroutines.withContext
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import app.porcia.data.db.FoodSource
import app.porcia.domain.food.FoodCatalog
import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.DisposableEffect
import app.porcia.ui.components.HueBadge
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.pressScale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.container
import app.porcia.domain.food.monday
import app.porcia.data.db.PlannedFood
import app.porcia.data.insights
import app.porcia.data.dayNutrients
import app.porcia.data.dayReview
import app.porcia.data.tipAfterLogging
import app.porcia.domain.advice.AdvicePlace
import app.porcia.domain.advice.DayReview
import app.porcia.domain.advice.Tip
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import app.porcia.domain.food.PantryMatch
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
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.diaryToday
import app.porcia.ui.fmtInt
import app.porcia.ui.isAfterMidnight
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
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
import java.time.temporal.ChronoUnit

data class DiaryUi(
    val day: LocalDate = diaryToday(),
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
    val day: MutableStateFlow<LocalDate> = MutableStateFlow(diaryToday()),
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
        val today = diaryToday()
        // После полуночи и до 04:00 — всё ещё вечер вчерашнего дня.
        val now = LocalTime.now()
        val evening = d.isBefore(today) || (d == today && (now.hour >= REVIEW_HOUR || isAfterMidnight(now)))
        val review = if (evening && plan != null) dayReview(entries, plan, report, week, isToday = d == today) else null
        DiaryUi(d, entries, plan, report, review, rep)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiaryUi())

    val eveningSummary: StateFlow<Boolean> = container.profileStore.eveningSummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Касание сводки меняет остаток на съеденное. Выбор запоминается. */
    val heroEaten: StateFlow<Boolean> = container.profileStore.heroEaten
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val foodModelState = container.foodModelState

    val ringSummary = container.profileStore.ringSummary
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun toggleHero() = viewModelScope.launch { container.profileStore.setHeroEaten(!heroEaten.value) }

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
                val today = diaryToday()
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
        container.diary.entriesBetween(diaryToday().minusDays(45), diaryToday().minusDays(1)),
        container.diary.recentProducts(),
        container.pantry.items(),
    ) { u, history, products, pantry ->
        val plan = u.plan ?: return@combine null
        if (u.day != diaryToday()) return@combine null
        val left = Leftover(plan.targetKcal - u.kcal, plan.proteinG - u.protein, plan.fatG - u.fat, plan.carbsG - u.carbs)
        val fromDiary = MealIdeas.mineFromDiary(
            history.map { MealIdeas.Logged(it.name, it.grams, it.kcal, it.protein, it.fat, it.carbs, it.meal.slot, it.micros, it.spread) },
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
                    slots = setOf(Slot.SNACK), micros100 = p.micros, barcode = p.barcode, spread = p.spread,
                )
            }.toList()
        // Что дома: блюда справочника из этих продуктов и готовое из кладовой идут в варианты первыми.
        val home = pantry.map { it.product.name }
        val catalog = if (home.isEmpty()) catalogIdeas else catalogIdeas.map { f -> if (PantryMatch.atHome(f.key, home)) f.copy(atHome = true) else f }
        val homeIds = pantry.map { "product:" + it.product.id }.toSet()
        val fromPantry = pantry.asSequence()
            .map { it.product }
            .filter { p ->
                val g = p.servingGrams ?: 100.0
                MealIdeas.suitable(p.name, g, p.kcal100 * g / 100, Nutrients.decode(p.micros)[Nutrient.SUGARS]?.let { it * g / 100 })
            }
            .map { p ->
                IdeaFood(
                    key = "product:" + p.id, name = p.name, kcal100 = p.kcal100, protein100 = p.protein100, fat100 = p.fat100,
                    carbs100 = p.carbs100, portion = p.servingGrams ?: 100.0, roles = emptySet(), mine = true,
                    slots = setOf(Slot.SNACK), micros100 = p.micros, barcode = p.barcode, spread = p.spread, atHome = true,
                )
            }.toList()
        val mine = fromPantry + (fromDiary + fromProducts).filter { it.key !in homeIds }
        val ideas = MealIdeas.plan(left, LocalTime.now().hour, u.entries.map { it.meal.slot }.toSet(), catalog, mine)
        ideas?.takeIf { it.ideas.isNotEmpty() }?.let { IdeasUi(it, left.kcal, left.protein, pantry.size) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Повтор недавней записи из собственного дневника. */
    val quick: StateFlow<List<QuickFood>> = day.flatMapLatest { selected ->
        container.diary.entriesBetween(selected.minusDays(30), selected.minusDays(1))
    }.map { quickFoods(it, container.catalog) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Записать быстрое блюдо в открытый день; вернёт номера строк для «Отменить». */
    suspend fun quickAdd(food: QuickFood, meal: Meal): Set<Long> = container.diary.log(food.entry(day.value, meal))

    /**
     * Разобрать сказанное: блюда и количество — сначала среди своего, что записывали за два месяца
     * (частое — раньше), потом во всём справочнике.
     */
    suspend fun understand(said: String): VoiceMeal.Result = container.understandFood(said)

    /** Записать сказанное в открытый день; вернёт номера строк для «Отменить». */
    suspend fun addVoice(picks: List<Pair<VoiceMeal.Food, Double>>, meal: Meal): Set<Long> = container.logFoods(picks, day.value, meal)

    /** Ещё одна такая же порция (вторая чашка кофе); вернёт номер строки для «Отменить». */
    suspend fun again(entry: FoodEntryEntity): Set<Long> =
        container.diary.log(entry.copy(id = 0, createdAt = System.currentTimeMillis()))

    /** Записать вариант в сегодняшний дневник; вернёт номера строк для «Отменить». */
    suspend fun addIdea(idea: MealIdea, meal: Meal): Set<Long> =
        container.diary.log(idea.entries(diaryToday().toEpochDay(), meal))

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
        day.value = diaryToday()
    }

    fun delete(entry: FoodEntryEntity) = viewModelScope.launch { container.diary.delete(entry) }

    fun restore(entry: FoodEntryEntity) = viewModelScope.launch { container.diary.add(entry.copy(id = 0)) }

    fun update(entry: FoodEntryEntity) = viewModelScope.launch { container.diary.update(entry) }

    /**
     * Перенести запись в другой приём того же дня. Встаёт последней в нём: время записи — сразу
     * после последней записи приёма (у приёма остаётся его время), в пустой приём — своё прежнее.
     */
    fun move(entry: FoodEntryEntity, to: Meal) = viewModelScope.launch {
        if (entry.meal == to) return@launch
        val last = ui.value.entries.filter { it.meal == to && it.id != entry.id }.maxOfOrNull { it.createdAt }
        container.diary.update(entry.copy(meal = to, createdAt = last?.plus(1) ?: entry.createdAt))
    }
}

/** Приём пищи по времени суток — чтобы не выбирать вручную каждый раз. */
fun defaultMeal(now: LocalTime = LocalTime.now()): Meal = when (now.hour) {
    in 4..10 -> Meal.BREAKFAST
    in 11..15 -> Meal.LUNCH
    in 16..21 -> Meal.DINNER
    else -> Meal.SNACK
}

enum class AddMethod { PHOTO, BARCODE, MANUAL }

/** Подпись кнопки: длинное название обрезается по слову. */
internal fun chipLabel(name: String, max: Int = 22): String {
    val clean = name.trim().replace(Regex("\\s+"), " ")
    if (clean.length <= max) return clean
    val cut = clean.take(max).substringBeforeLast(' ', clean.take(max)).trimEnd(',', ' ', '·')
    return "$cut…"
}

/** Только то, что человек уже записывал. Сохраняем массу последней порции. */
internal fun quickFoods(recent: List<FoodEntryEntity>, catalog: FoodCatalog, max: Int = 6): List<QuickFood> =
    recent.asSequence()
        .filter { it.kcal > 0 && it.name.isNotBlank() && it.grams > 0 }
        .sortedByDescending { it.createdAt }
        .distinctBy { it.barcode ?: FoodCatalog.normalize(it.name) }
        .take(max.coerceAtLeast(0))
        .map { e ->
            QuickFood(chipLabel(e.name), e.name.trim(), e.grams, e.kcal, e.protein, e.fat, e.carbs, e.micros, e.barcode, e.spread)
        }.toList()

/** Запись дневника из быстрого блюда. */
internal fun QuickFood.entry(day: LocalDate, meal: Meal) = FoodEntryEntity(
    epochDay = day.toEpochDay(),
    meal = meal,
    name = name,
    grams = grams,
    kcal = kcal,
    protein = protein,
    fat = fat,
    carbs = carbs,
    source = if (barcode != null) FoodSource.BARCODE else FoodSource.MANUAL,
    barcode = barcode,
    micros = micros,
    spread = spread,
)

/** Сказанное вслух: что искать и, если прозвучало, в какой приём. */
internal data class Spoken(val query: String, val meal: Meal?)

// Границы слова — явно по буквам и цифрам: \b в JVM 19+ видит только латиницу, а на Android — любые буквы.
private const val WB = "(?<![\\p{L}\\p{N}])"
private const val WE = "(?![\\p{L}\\p{N}])"
private val SPOKEN_MEALS = listOf(
    Regex("${WB}на\\s+завтрак$WE") to Meal.BREAKFAST,
    Regex("${WB}на\\s+обед$WE") to Meal.LUNCH,
    Regex("${WB}на\\s+ужин$WE") to Meal.DINNER,
    Regex("${WB}на\\s+перекус$WE") to Meal.SNACK,
)
private val SPOKEN_FILLER = Regex(
    "$WB(я|сегодня|только что|добавь(те)?|запиши(те)?|съел[аи]?|съесть|поел[аи]?|выпил[аи]?|скушал[аи]?)$WE",
)
private val SPOKEN_AMOUNT = Regex(
    "$WB\\d+([.,]\\d+)?\\s*(г|гр|грамм(а|ов)?|мл|миллилитр(а|ов)?|кг|л|литр(а|ов)?|шт|штук(а|и)?|ложк(а|и)|стакан(а|ов)?|кусо?к(а|ов)?)?\\.?$WE",
)

/**
 * «Я съел на завтрак 200 грамм творога» → поиск «творога» в завтрак. Количество и служебные слова
 * убираются: поиск находит блюдо, а массу человек выбирает на карточке продукта.
 */
internal fun spokenQuery(said: String): Spoken {
    var text = said.lowercase().replace('ё', 'е')
    val meal = SPOKEN_MEALS.firstOrNull { (re, _) -> re.containsMatchIn(text) }?.second
    SPOKEN_MEALS.forEach { (re, _) -> text = text.replace(re, " ") }
    text = text.replace(SPOKEN_AMOUNT, " ").replace(SPOKEN_FILLER, " ")
        .replace(Regex("[,.!?]"), " ").replace(Regex("\\s+"), " ").trim()
    return Spoken(text.ifEmpty { said.trim() }, meal)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryScreen(
    vm: DiaryViewModel,
    onNutrients: (LocalDate) -> Unit = {},
    /** Включить итог дня в 21:00: спросить разрешение на уведомления и запланировать. */
    onEnableSummary: () -> Unit = {},
    /** Сказали вслух, что съели: открыть поиск с этими словами. */
    onSay: (String, LocalDate, Meal) -> Unit = { _, _, _ -> },
    /** Кладовая: что есть дома. */
    onPantry: () -> Unit = {},
    onAdd: (AddMethod, LocalDate, Meal) -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val day by vm.day.collectAsStateWithLifecycle()
    val tip by vm.tip.collectAsStateWithLifecycle()
    val summaryOn by vm.eveningSummary.collectAsStateWithLifecycle()
    val ring by vm.ringSummary.collectAsStateWithLifecycle()
    val heroEaten by vm.heroEaten.collectAsStateWithLifecycle()
    val ideas by vm.ideas.collectAsStateWithLifecycle()
    val quick by vm.quick.collectAsStateWithLifecycle()
    val logged by vm.lastLogged.collectAsStateWithLifecycle()
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    val porcia = app.porcia.ui.theme.rememberPorciaHaptics()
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
            dayShift.animateTo(0f, spring(dampingRatio = 0.84f, stiffness = 150f))
        } else if (dayShift.value != 0f) {
            dayShift.animateTo(0f, PorciaMotion.settle())
        }
    }
    val daySlide = Modifier.graphicsLayer {
        val f = dayShift.value
        translationX = f * 72.dp.toPx()
        alpha = 1f - kotlin.math.abs(f) * 0.8f
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var weekPage by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var sheetMeal by remember { mutableStateOf<Meal?>(null) }
    var editing by remember { mutableStateOf<FoodEntryEntity?>(null) }
    val today = diaryToday()
    val afterMidnight = day == today && isAfterMidnight()
    // Нижняя строка и быстрые кнопки добавляют в приём по времени суток; в прошлый день — в обед.
    var showExtras by rememberSaveable(day.toEpochDay()) { mutableStateOf(false) }
    val addMeal = if (day == today) defaultMeal() else Meal.LUNCH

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

    /** Записано одним нажатием — внизу «Отменить». */
    fun undoable(message: String, ids: Set<Long>) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(message, actionLabel = "Отменить", duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) vm.undoRepeat(ids)
        }
    }

    /** Запись перенесли в другой приём — внизу «Вернуть» на прежнее место. */
    fun moveWithUndo(entry: FoodEntryEntity, to: Meal) {
        if (entry.meal == to) return
        vm.move(entry, to)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar("«${entry.name}» — в ${to.title.lowercase()}", actionLabel = "Вернуть", duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) vm.update(entry)
        }
    }

    fun goTo(next: LocalDate) {
        if (next.isAfter(today)) return
        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        vm.setDay(next)
    }

    // Голос: сказанное разбирается на блюда и количество, затем — лист «Записать сказанное».
    val voice = rememberVoiceInput()
    var heard by remember { mutableStateOf<VoiceMeal.Result?>(null) }
    var heardMeal by remember { mutableStateOf(addMeal) }

    fun understand(said: String) {
        scope.launch {
            val r = vm.understand(said)
            heardMeal = r.meal?.let { Meal.valueOf(it.name) } ?: addMeal
            heard = r
        }
    }

    fun voiceFailed(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (r.resultCode == Activity.RESULT_OK && !said.isNullOrEmpty()) understand(said)
    }

    /** Запасной путь: системное окно распознавания (нет разрешения на микрофон или своего распознавания). */
    fun listenWithSystem() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Что вы съели?")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            speech.launch(intent)
        } catch (e: ActivityNotFoundException) {
            voiceFailed("На телефоне нет распознавания речи — найдите еду поиском")
        }
    }

    fun startVoice() {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        voice.start(onDone = ::understand, onFail = ::voiceFailed)
    }

    val context = LocalContext.current
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice() else listenWithSystem()
    }

    /** Голос: прямо в строке, если можно слушать самим; иначе — системное окно. */
    fun listen() {
        when {
            !voice.available -> listenWithSystem()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startVoice()
            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    BackHandler(enabled = voice.active) { voice.cancel() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice.cancel() }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val topSpace = chromeTopSpace()
    val nearTop = with(density) { TopBarHeight.toPx() }
    // Шапка: у начала списка видна всегда; повторное нажатие на «Дневник» — плавно вверх,
    // а если и так вверху, но открыт другой день — вернуться к сегодня.
    ChromeScroll(
        route = "diary",
        atTop = { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < nearTop },
    ) {
        if (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) {
            list.animateScrollToItem(0)
        } else if (vm.day.value != diaryToday()) {
            goTo(diaryToday())
        }
    }

    val week = weekAt(monday(ui.day.toEpochDay()))
    val planned = week.rows.filter { it.epochDay == ui.day.toEpochDay() }.groupBy { it.meal }
    var plannedEdit by remember { mutableStateOf<PlannedFood?>(null) }
    val diaryApp = context.container
    val byMeal = ui.entries.groupBy { it.meal }
    // Все четыре приёма доступны и для первой записи, и при переносе еды.
    val meals = Meal.entries

    // Только что записали (с камеры, из поиска, кнопкой) — список сам доезжает до карточки, куда
    // легла еда, если её не видно. Один раз на запись; старые записи при возврате не трогают.
    var handledSeq by rememberSaveable { mutableLongStateOf(logged?.seq ?: 0L) }
    LaunchedEffect(logged?.seq, ui.entries) {
        val l = logged ?: return@LaunchedEffect
        if (l.seq <= handledSeq) return@LaunchedEffect
        if (System.currentTimeMillis() - l.at > 8_000) {
            handledSeq = l.seq
            return@LaunchedEffect
        }
        val target = ui.entries.firstOrNull { it.id in l.ids } ?: return@LaunchedEffect
        handledSeq = l.seq
        // Запись легла — мягкий двойной щелчок, откуда бы её ни добавили.
        porcia.added()
        delay(260)
        val key = target.meal.name
        val info = list.layoutInfo
        val seen = info.visibleItemsInfo.firstOrNull { it.key == key }
        val bottom = info.viewportEndOffset - info.afterContentPadding
        if (seen != null && seen.offset >= 0 && seen.offset + seen.size <= bottom) return@LaunchedEffect
        // Порядок строк списка: сводка, меню, ночная подсказка (если есть), приёмы пищи.
        val index = 2 + (if (afterMidnight) 1 else 0) + meals.indexOf(target.meal)
        if (!reduced) list.animateScrollToItem(index) else list.scrollToItem(index)
    }

    // Потянуть дневник вниз от самого верха — открыть поиск с клавиатурой.
    val pull = rememberPullToSearch(scope)
    pull.canPull = { !list.canScrollBackward && editing == null }
    val sheets = LocalSheets.current
    pull.onOpen = {
        sheets?.markOrigin("pull")
        onAdd(AddMethod.MANUAL, day, addMeal)
    }
    // Лист поиска закрыл дневник целиком — оттянутый дневник незаметно встаёт на место под ним.
    LaunchedEffect(sheets?.visible) {
        if (sheets?.visible == true && pull.opened) {
            snapshotFlow { sheets.coverage }.first { it > 0.95f }
            pull.reset()
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) pull.reset()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = 86.dp + navBottom)) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).nestedScroll(pull.connection)) {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { if (!reduced) translationY = pull.visual },
                state = list,
                // Открыт прошлый день — снизу ещё и «К сегодня»: последняя карточка не прячется под ней.
                contentPadding = PaddingValues(top = topSpace, bottom = 102.dp + navBottom + if (day != today) TodayPillHeight else 0.dp),
                // Список с весом: после взмаха проезжает меньше и раньше оседает.
                flingBehavior = app.porcia.ui.theme.heavyFling(),
            ) {
                item(key = "hero") {
                    ui.plan?.let { plan ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .pointerInput(day) {
                                    // Смахнуть сводку вбок — соседний день; за пальцем всё содержимое дня
                                    // едет с сопротивлением, в «завтра» — упирается.
                                    val limit = 56.dp.toPx()
                                    val travel = 72.dp.toPx()
                                    var total = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = { total = 0f },
                                        onDragEnd = {
                                            when {
                                                total <= -limit && day.isBefore(today) -> goTo(day.plusDays(1))
                                                total >= limit -> goTo(day.minusDays(1))
                                                else -> scope.launch { dayShift.animateTo(0f, spring(dampingRatio = 0.66f, stiffness = 260f)) }
                                            }
                                        },
                                        onDragCancel = { scope.launch { dayShift.animateTo(0f, PorciaMotion.settle()) } },
                                    ) { change, dx ->
                                        change.consume()
                                        total += dx
                                        if (reduced) return@detectHorizontalDragGestures
                                        val blocked = total < 0 && !day.isBefore(today)
                                        val f = total / travel * if (blocked) 0.12f else 0.45f
                                        scope.launch { dayShift.snapTo(f.coerceIn(-0.6f, 0.6f)) }
                                    }
                                }
                                .semantics {
                                    customActions = listOfNotNull(
                                        CustomAccessibilityAction("Предыдущий день") { goTo(day.minusDays(1)); true },
                                        if (day.isBefore(today)) CustomAccessibilityAction("Следующий день") { goTo(day.plusDays(1)); true } else null,
                                    )
                                }
                                .graphicsLayer {
                                    // Сводка уходит медленнее страницы, тает и чуть уменьшается —
                                    // карточки приёмов наезжают на них сверху.
                                    if (reduced || list.firstVisibleItemIndex != 0) return@graphicsLayer
                                    val off = list.firstVisibleItemScrollOffset.toFloat()
                                    val f = (off / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    translationY = off * 0.4f
                                    alpha = 1f - f * 0.9f
                                    val sc = 1f - 0.06f * f
                                    scaleX = sc
                                    scaleY = sc
                                }
                                .then(daySlide),
                        ) {
                            DaySummary(ui, plan, eaten = heroEaten, ring = ring, onToggle = vm::toggleHero)
                        }
                    }
                }
                item(key = "week") {
                    WeekShortcuts(week) { weekPage = it }
                }
                // Ночью над первым приёмом — почему запись уходит во вчерашний день.
                if (afterMidnight) {
                    item(key = "afterMidnight") {
                        Text(
                            "До 4:00 записи идут во вчерашний день",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.animateItem().padding(start = 20.dp, end = 20.dp, top = 16.dp).then(daySlide),
                        )
                    }
                }
                meals.forEachIndexed { i, meal ->
                    val entries = byMeal[meal]
                    val top = if (i == 0) 8.dp else 0.dp
                    item(key = meal.name) {
                        val cardModifier = Modifier
                            .animateItem()
                            .padding(top = top)
                            .then(daySlide)
                        if (entries != null) {
                            MealPhotoCard(
                                meal = meal,
                                entries = entries,
                                fresh = freshIds,
                                onOpen = { editing = it },
                                onWeight = { vm.update(it) },
                                onAgain = { e ->
                                    scope.launch {
                                        val ids = vm.again(e)
                                        undoable("Ещё «${e.name}» — ${fmtKcal(e.kcal)}", ids)
                                    }
                                },
                                onDelete = ::deleteWithUndo,
                                onMove = ::moveWithUndo,
                                onAdd = { sheetMeal = meal },
                                modifier = cardModifier,
                            )
                        } else {
                            EmptyMealCard(
                                meal = meal,
                                repeat = ui.repeat[meal]?.takeIf { planned[meal].isNullOrEmpty() },
                                day = ui.day,
                                onAdd = { sheetMeal = meal },
                                onRepeat = { from ->
                                    scope.launch {
                                        val ids = vm.repeat(meal, from, ui.day)
                                        undoable("${meal.title} — как ${whenLabel(from.from, ui.day)}: ${fmtKcal(from.kcal)}", ids)
                                    }
                                },
                                modifier = cardModifier,
                            )
                        }
                        planned[meal].orEmpty().forEach { portion ->
                            PlannedLine(portion, edit = { plannedEdit = portion }, log = {
                                scope.launch { diaryApp.logPortion(portion, diaryToday().toEpochDay()) }
                            })
                        }
                    }
                }
                if (quick.isNotEmpty()) {
                    item(key = "quick") {
                        QuickAddRow(
                            quick,
                            onAdd = { food ->
                                val meal = addMeal
                                scope.launch {
                                    val ids = vm.quickAdd(food, meal)
                                    undoable("${meal.title}: «${food.label}», ${fmtKcal(food.kcal)}", ids)
                                }
                            },
                            onMore = { onAdd(AddMethod.MANUAL, day, addMeal) },
                            modifier = Modifier.animateItem().padding(top = 10.dp),
                        )
                    }
                }
                ui.nutrients?.let { report ->
                    item(key = "nutrients") {
                        NutrientsTeaser(report, Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp).then(daySlide)) { onNutrients(day) }
                    }
                }
                if (tip != null || ui.review != null || (ideas != null && day == today)) {
                    item(key = "details") {
                        Row(
                            Modifier.fillMaxWidth().clickable { showExtras = !showExtras }
                                .heightIn(min = 54.dp).padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (day == today) "Итоги и идеи на день" else "Итоги дня",
                                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Icon(if (showExtras) PlateIcons.ChevronUp else PlateIcons.ChevronDown,
                                if (showExtras) "Свернуть" else "Раскрыть", modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (showExtras) {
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
                    ideas?.takeIf { ui.day == today }?.let { ideasUi ->
                        item(key = "ideas") {
                            MealIdeasCard(
                                ideasUi,
                                onPantry = onPantry,
                                onAdd = { idea ->
                                    val meal = ideasUi.plan.slot.meal
                                    scope.launch {
                                        val ids = vm.addIdea(idea, meal)
                                        undoable("${meal.title}: добавлено ${fmtKcal(idea.kcal)}", ids)
                                    }
                                },
                                modifier = Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 12.dp).then(daySlide),
                            )
                        }
                    }
                }
            }
            PullSearchCapsule(pull, top = topSpace, reduced = reduced, modifier = Modifier.align(Alignment.TopCenter))
            // Открыт прошлый день — над строкой поиска кнопка «К сегодня», как в календаре. Листают вниз —
            // она уезжает вместе с шапкой, вверх — возвращается.
            val chrome = LocalChrome.current
            val chromeHidden by remember(chrome) { derivedStateOf { chrome != null && chrome.target > 0.5f } }
            AnimatedVisibility(
                visible = day != today && !chromeHidden,
                enter = fadeIn(tween(PorciaMotion.MEDIUM)) + scaleIn(PorciaMotion.spatial(), initialScale = 0.85f) +
                    androidx.compose.animation.slideInVertically(PorciaMotion.spatial()) { it / 2 },
                exit = fadeOut(tween(PorciaMotion.SHORT)) + scaleOut(tween(PorciaMotion.SHORT), targetScale = 0.9f) +
                    androidx.compose.animation.slideOutVertically(tween(PorciaMotion.SHORT)) { it / 2 },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 86.dp + navBottom),
            ) {
                TodayPill(onClick = { goTo(diaryToday()) })
            }
            // Говорят — над строкой сказанное, крупно и с подсветкой понятых слов.
            AnimatedVisibility(
                visible = voice.active,
                enter = fadeIn(tween(PorciaMotion.MEDIUM)) + androidx.compose.animation.slideInVertically(PorciaMotion.spatial()) { it / 3 },
                exit = fadeOut(tween(PorciaMotion.SHORT)),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp + navBottom),
            ) {
                VoiceTranscript(voice.text)
            }
            androidx.compose.animation.AnimatedContent(
                targetState = voice.active,
                transitionSpec = {
                    (fadeIn(tween(PorciaMotion.MEDIUM)) + scaleIn(PorciaMotion.spatial(), initialScale = 0.97f))
                        .togetherWith(fadeOut(tween(PorciaMotion.SHORT)))
                },
                contentAlignment = Alignment.BottomCenter,
                label = "voice",
                modifier = Modifier.align(Alignment.BottomCenter),
            ) { listening ->
                if (listening) {
                    VoiceBar(
                        voice,
                        onCancel = {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            voice.cancel()
                        },
                        onDone = { scope.launch { voice.finish() } },
                    )
                } else {
                    DiarySearchBar(
                        onSearch = { onAdd(AddMethod.MANUAL, day, addMeal) },
                        onVoice = ::listen,
                        onCamera = { onAdd(AddMethod.PHOTO, day, addMeal) },
                        onScan = { onAdd(AddMethod.BARCODE, day, addMeal) },
                    )
                }
            }
        }
    }

    heard?.let { result ->
        VoiceSheet(
            result = result,
            meal = heardMeal,
            onMeal = { heardMeal = it },
            onAdd = { picks ->
                heard = null
                val meal = heardMeal
                scope.launch {
                    val ids = vm.addVoice(picks.mapNotNull { p -> p.line.food?.let { it to p.grams } }, meal)
                    val names = picks.mapNotNull { it.line.food?.name }
                    val what = if (names.size == 1) "«${names.single()}»" else "${names.size} ${dishWord(names.size)}"
                    undoable("Записано: $what в ${meal.title.lowercase()}", ids)
                }
            },
            onSearch = { q ->
                heard = null
                onSay(q, day, heardMeal)
            },
            onRetry = {
                heard = null
                listen()
            },
            onDismiss = { heard = null },
        )
    }

    plannedEdit?.let { row ->
        PortionSheet(row, dismiss = { plannedEdit = null }) { plannedEdit = null }
    }

    weekPage?.let { basket ->
        WeekSheet(ui.day, basket, ui.plan?.targetKcal) { weekPage = null }
    }

    sheetMeal?.let { meal ->
        val model by vm.foodModelState.collectAsStateWithLifecycle(initialValue = null)
        val note = when (val state = model) {
            is ModelState.Ready -> "Распознавание на телефоне без интернета"
            is ModelState.Missing -> "Для распознавания нужна модель · ${(state.total + 500_000L) / 1_000_000L} МБ"
            is ModelState.Downloading -> "Модель загружается"
            is ModelState.Waiting -> "Ожидаем подключения для загрузки"
            null -> "Проверяем, загружена ли модель…"
        }
        ModalBottomSheet(onDismissRequest = { sheetMeal = null }) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    meal.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                SheetOption("Найти продукт", "Из справочника или вручную", PlateIcons.Search) {
                    sheetMeal = null
                    onAdd(AddMethod.MANUAL, day, meal)
                }
                SheetOption("Сфотографировать еду", note, PlateIcons.Camera) {
                    sheetMeal = null
                    onAdd(AddMethod.PHOTO, day, meal)
                }
                SheetOption("Сканировать штрихкод", "Найдём продукт по коду на упаковке", PlateIcons.Barcode) {
                    sheetMeal = null
                    onAdd(AddMethod.BARCODE, day, meal)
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
    var value by remember(entry.id) { mutableStateOf(app.porcia.ui.food.fieldText(if (byGrams) entry.grams else entry.kcal)) }
    var meal by remember(entry.id) { mutableStateOf(entry.meal) }
    val v = parseNumber(value)?.takeIf { it in 0.1..10000.0 }
    val k = v?.let { if (byGrams) it / entry.grams else it / entry.kcal.coerceAtLeast(1.0) } ?: 1.0
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.name, style = MaterialTheme.typography.titleLarge)
            if (byGrams) {
                // Граммы — степпером: держать «+» — порция растёт всё быстрее, круглые 100 и 200 г чувствуются щелчком.
                GramField(value, { value = it }, Modifier.fillMaxWidth(), start = entry.grams, foodName = entry.name, error = if (v == null) "Введите число" else null)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtKcal(entry.kcal * k), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    MacroLegendInline(entry.protein * k, entry.fat * k, entry.carbs * k)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumberField(
                        "Калории",
                        value,
                        { value = it },
                        Modifier.width(150.dp),
                        suffix = "ккал",
                        error = if (v == null) "Введите число" else null,
                        decimal = false,
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(fmtKcal(entry.kcal * k), style = MaterialTheme.typography.titleLarge)
                        MacroLegendInline(entry.protein * k, entry.fat * k, entry.carbs * k)
                    }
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
                Icon(PlateIcons.Trash, contentDescription = null, modifier = Modifier.size(18.dp))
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
                    excess.isNotEmpty() -> "Выше ориентира — $excess"
                    gaps.isNotEmpty() -> "Ниже ориентира — $gaps"
                    report.lines.none { it.enoughData } -> "Мало данных о составе — откройте, чтобы узнать подробнее"
                    else -> "Полнота данных по каждому показателю"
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

/** «1 блюдо», «2 блюда», «5 блюд». */
internal fun dishWord(n: Int): String = when {
    n % 100 in 11..14 -> "блюд"
    n % 10 == 1 -> "блюдо"
    n % 10 in 2..4 -> "блюда"
    else -> "блюд"
}
