package app.porcia.ui.progress

import app.porcia.ui.theme.heavyFling
import app.porcia.ui.reportShortcut
import app.porcia.QuickAction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import app.porcia.domain.advice.AdviceAction
import app.porcia.domain.advice.AdvicePlace
import app.porcia.ui.components.NudgeCard
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.ui.semantics.semantics
import app.porcia.ui.components.HueTile
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.pressScale
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalFireDepartment
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.appear
import app.porcia.ui.theme.ScreenTitle
import androidx.compose.foundation.layout.width

import androidx.compose.foundation.layout.size

import androidx.compose.foundation.clickable


import androidx.compose.material3.FilledTonalButton

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.Insights
import app.porcia.data.StoredProfile
import app.porcia.data.insights
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.db.DayTotal
import app.porcia.data.db.WeightEntity
import app.porcia.domain.ChallengeKind
import app.porcia.domain.ChallengeProgress
import app.porcia.domain.Challenges
import app.porcia.domain.DatedValue
import app.porcia.domain.Eaten
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.Nutrients
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.domain.ProgressMath
import app.porcia.ui.components.BarChart
import app.porcia.ui.components.BarDatum
import app.porcia.ui.components.ChartSeries
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.ReferenceLine
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SeriesStyle
import app.porcia.ui.components.TimeSeriesChart
import app.porcia.ui.fmt1
import app.porcia.ui.diaryToday
import app.porcia.ui.fmtDate
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.fmtKg
import app.porcia.ui.fmtShortDate
import app.porcia.ui.fmtSigned
import app.porcia.ui.parseNumber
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
import java.time.temporal.ChronoUnit
import kotlin.math.abs

enum class Range(val days: Long?, val title: String) {
    MONTH(30, "30 дней"),
    QUARTER(90, "3 месяца"),
    YEAR(365, "Год"),
    ALL(null, "Всё время"),
}

data class ProgressUi(
    val range: Range = Range.MONTH,
    val from: LocalDate = diaryToday().minusDays(29),
    val to: LocalDate = diaryToday(),
    val weights: List<WeightEntity> = emptyList(),
    val allWeights: List<WeightEntity> = emptyList(),
    val measurements: List<BodyMeasurementEntity> = emptyList(),
    val totals: List<DayTotal> = emptyList(),
    val profile: StoredProfile? = null,
    val plan: NutritionPlan? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressViewModel(private val container: AppContainer) : ViewModel() {
    val range = MutableStateFlow(Range.MONTH)

    private val window = combine(range, container.body.weights, container.profileStore.profile) { r, w, p ->
        val today = diaryToday()
        val from = r.days?.let { today.minusDays(it - 1) } ?: listOfNotNull(
            w.firstOrNull()?.let { LocalDate.ofEpochDay(it.epochDay) },
            p?.startEpochDay?.takeIf { it > 0 }?.let { LocalDate.ofEpochDay(it) },
        ).minOrNull()?.coerceAtMost(today.minusDays(6)) ?: today.minusDays(29)
        Triple(r, from, today)
    }

    val ui: StateFlow<ProgressUi> = combine(
        window,
        window.flatMapLatest { (_, from, to) -> container.diary.dailyTotals(from, to) },
        container.body.weights,
        container.body.measurements,
        combine(container.profileStore.profile, container.userProfile.map { it?.let(NutritionCalculator::plan) }) { a, b -> a to b },
    ) { (r, from, to), totals, weights, measurements, (profile, plan) ->
        val inRange = { day: Long -> day >= from.toEpochDay() && day <= to.toEpochDay() }
        ProgressUi(
            range = r,
            from = from,
            to = to,
            weights = weights.filter { inRange(it.epochDay) },
            allWeights = weights,
            measurements = measurements.filter { inRange(it.epochDay) },
            totals = totals,
            profile = profile,
            plan = plan,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProgressUi())

    /** Прогнозы, реальный расход, вехи и советы про темп. */
    val insights: StateFlow<Insights?> = container.insights()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Челленджи: записи дневника с первого дня самого раннего из них. */
    val challenges: StateFlow<ChallengesUi> = container.profileStore.challenges.flatMapLatest { list ->
        val today = diaryToday()
        val from = list.minOfOrNull { it.startDay }?.let(LocalDate::ofEpochDay)?.coerceAtMost(today) ?: today
        combine(
            container.diary.entriesBetween(from, today),
            container.userProfile.map { it?.let(NutritionCalculator::plan) },
            container.profileStore.challengesCompleted,
        ) { entries, plan, completed ->
            val byDay = entries.groupBy { it.epochDay }.mapValues { (_, day) ->
                day.map { e ->
                    val m = Nutrients.decode(e.micros)
                    Eaten(e.name, e.grams, e.kcal, e.protein, m[Nutrient.FIBER], m[Nutrient.SUGARS])
                }
            }
            ChallengesUi(
                active = list.sortedBy { it.startDay }.map {
                    Challenges.progress(it, byDay, today.toEpochDay(), plan?.targetKcal, plan?.proteinG)
                },
                completed = completed,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChallengesUi())

    fun startChallenge(kind: ChallengeKind, days: Int) = viewModelScope.launch {
        container.profileStore.startChallenge(newChallenge(kind, days, diaryToday().toEpochDay()))
    }

    fun stopChallenge(kind: ChallengeKind) = viewModelScope.launch { container.profileStore.removeChallenge(kind, completed = false) }

    fun finishChallenge(p: ChallengeProgress) = viewModelScope.launch {
        container.profileStore.removeChallenge(p.challenge.kind, completed = p.passed)
    }

    /** Ещё раз с сегодняшнего дня; законченный и засчитанный — в копилку. */
    fun repeatChallenge(p: ChallengeProgress) = viewModelScope.launch {
        if (p.passed) container.profileStore.removeChallenge(p.challenge.kind, completed = true)
        container.profileStore.startChallenge(newChallenge(p.challenge.kind, p.challenge.days, diaryToday().toEpochDay()))
    }

    fun calibrate(i: Insights) = viewModelScope.launch {
        i.expenditure?.let { container.profileStore.setCalibration(it.calibration, i.today.toEpochDay()) }
    }

    fun resetCalibration() = viewModelScope.launch { container.profileStore.setCalibration(1.0, 0L) }

    fun setWeight(day: LocalDate, kg: Double) = viewModelScope.launch { container.body.setWeight(day, kg) }
    fun deleteWeight(w: WeightEntity) = viewModelScope.launch { container.body.deleteWeight(w) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgressScreen(
    vm: ProgressViewModel,
    onAction: (AdviceAction) -> Unit = {},
    weighNow: Boolean = false,
    onWeighShown: () -> Unit = {},
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val insights by vm.insights.collectAsStateWithLifecycle()
    val challenges by vm.challenges.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val porcia = app.porcia.ui.theme.rememberPorciaHaptics()
    // Диалог веса: сегодня (новое взвешивание) или правка записи из списка.
    var weightDay by remember { mutableStateOf<LocalDate?>(null) }
    var fromList by remember { mutableStateOf(false) }
    // С ярлыка «Записать вес» — окно сразу открыто.
    LaunchedEffect(weighNow) {
        if (weighNow) {
            fromList = false
            weightDay = LocalDate.now()
            onWeighShown()
        }
    }
    var showAll by remember { mutableStateOf(false) }
    val data = LocalDataColors.current

    Scaffold(
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        val scroll = rememberScrollState()
        val nearTop = with(androidx.compose.ui.platform.LocalDensity.current) { app.porcia.ui.TopBarHeight.toPx() }
        // Шапка прячется при прокрутке вниз; повторное нажатие на раздел — плавно к началу.
        app.porcia.ui.ChromeScroll("progress", atTop = { scroll.value < nearTop }) { scroll.animateScrollTo(0) }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scroll, flingBehavior = heavyFling())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = app.porcia.ui.chromeTopSpace() + 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Один ряд фильтров над всеми графиками — период действует на всё ниже.
            val tick = androidx.compose.ui.platform.LocalHapticFeedback.current
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Range.entries.forEach { r ->
                    FilterChip(
                        selected = ui.range == r,
                        onClick = {
                            if (ui.range != r) tick.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                            vm.range.value = r
                        },
                        label = { Text(r.title) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = LocalHues.current.berry.container,
                            selectedLabelColor = LocalHues.current.berry.content,
                        ),
                    )
                }
            }

            val points = ui.allWeights.map { DatedValue(LocalDate.ofEpochDay(it.epochDay), it.weightKg) }
            val trend = ProgressMath.trend(points)
            val current = points.lastOrNull()?.value
            val profile = ui.profile

            StatsGrid(ui, current, trend.kgPerWeek, insights)

            // Советы про темп и взвешивания — только когда к ним есть повод. Уточнение нормы
            // по реальному расходу — в карточке прогноза ниже, здесь его не дублируем.
            insights?.let { i ->
                i.report.at(AdvicePlace.PROGRESS).filter { it.id != "calibrate" }.forEach { a ->
                    val canAct = a.action != AdviceAction.CALIBRATE || i.expenditure != null
                    NudgeCard(
                        a,
                        Modifier.appear(2),
                        onAction = if (!canAct) null else { action: AdviceAction ->
                            when (action) {
                                AdviceAction.WEIGH -> { fromList = false; weightDay = LocalDate.now() }
                                AdviceAction.CALIBRATE -> vm.calibrate(i)
                                else -> onAction(action)
                            }
                        },
                    )
                }
            }

            SectionCard(Modifier.appear(2), title = "Вес", icon = PlateIcons.Scale, hue = LocalHues.current.berry) {
                val inRange = trend.smoothed.filter { !it.date.isBefore(ui.from) }
                val raw = points.filter { !it.date.isBefore(ui.from) }
                if (raw.isEmpty()) {
                    GhostChart(bars = false)
                    NoteText("Взвешивайтесь утром после туалета, до еды — так цифры сравнимы между собой.")
                    FilledTonalButton(
                        onClick = {
                            fromList = false
                            weightDay = LocalDate.now()
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("Взвеситься") }
                } else {
                    TimeSeriesChart(
                        series = listOf(
                            ChartSeries("Взвешивания", data.series2, raw, SeriesStyle.DOTS),
                            ChartSeries("Среднее за 7 дней", data.series1, inRange, SeriesStyle.LINE, fill = true),
                        ),
                        from = ui.from,
                        to = ui.to,
                        valueFormat = { fmtKg(it) },
                        tickFormat = { fmt1(it) },
                        reference = profile?.let { ReferenceLine(it.targetWeightKg, "Цель ${fmtKg(it.targetWeightKg)}") },
                        contentDescription = "График веса: от ${fmtKg(raw.first().value)} до ${fmtKg(raw.last().value)} " +
                            "за период с ${fmtDate(ui.from)}. Значения — в списке взвешиваний ниже.",
                    )
                    Spacer(Modifier.height(8.dp))
                    NoteText("Вес колеблется на 0,5–1,5 кг из-за воды и соли. Смотрите на линию среднего, а не на отдельные точки.")
                }
            }

            insights?.let { i ->
                ForecastCard(i, trend.smoothed, onCalibrate = { vm.calibrate(i) }, onReset = vm::resetCalibration, modifier = Modifier.appear(3))
            }

            ChallengesCard(
                challenges,
                onStart = vm::startChallenge,
                onStop = vm::stopChallenge,
                // Пройденный челлендж — рекорд: нарастающая волна вибрации.
                onFinish = { p ->
                    if (p.passed) porcia.record()
                    vm.finishChallenge(p)
                },
                onRepeat = { p ->
                    if (p.passed) porcia.record()
                    vm.repeatChallenge(p)
                },
                modifier = Modifier.appear(4),
            )

            SectionCard(Modifier.appear(4), title = "Калории", icon = PlateIcons.Flame, hue = LocalHues.current.clay) {
                val plan = ui.plan
                val bars = calorieBars(ui)
                if (bars.none { it.value > 0 }) {
                    GhostChart(bars = true)
                    NoteText("Пока нет записей в дневнике за этот период.")
                } else {
                    val weekly = (ui.range.days ?: 999) > 31
                    BarChart(
                        bars = bars,
                        color = data.series1,
                        seriesName = if (weekly) "в среднем за день" else "за день",
                        valueFormat = { fmtKcal(it) },
                        tickFormat = { fmtInt(it) },
                        reference = plan?.let { ReferenceLine(it.targetKcal.toDouble(), "Норма ${fmtInt(it.targetKcal)}") },
                        contentDescription = "Столбчатый график калорий по ${if (weekly) "неделям" else "дням"} " +
                            "в сравнении с нормой ${plan?.targetKcal ?: ""} ккал.",
                    )
                    plan?.let { p ->
                        val logged = ui.totals.filter { it.kcal > 0 }
                        val within = logged.count { abs(it.kcal - p.targetKcal) <= p.targetKcal * 0.1 }
                        val avg = if (logged.isEmpty()) 0.0 else logged.sumOf { it.kcal } / logged.size
                        Spacer(Modifier.height(8.dp))
                        NoteText(
                            "В среднем ${fmtKcal(avg)} в день. В пределах ±10% от нормы — $within из ${logged.size} дн. с записями.",
                        )
                    }
                }
            }

            val fatPoints = ui.measurements.map { DatedValue(LocalDate.ofEpochDay(it.epochDay), it.finalPercent) }
                .groupBy { it.date }.map { (d, v) -> DatedValue(d, v.last().value) }
            if (fatPoints.size >= 2) {
                SectionCard(title = "Процент жира", icon = PlateIcons.Body, hue = LocalHues.current.sage) {
                    TimeSeriesChart(
                        series = listOf(ChartSeries("% жира", data.series3, fatPoints, SeriesStyle.LINE)),
                        from = ui.from,
                        to = ui.to,
                        valueFormat = { "${fmt1(it)} %" },
                        tickFormat = { fmt1(it) },
                        contentDescription = "График процента жира: от ${fmt1(fatPoints.first().value)} " +
                            "до ${fmt1(fatPoints.last().value)} процентов. Значения — на вкладке «Тело».",
                    )
                }
            }

            if (ui.allWeights.isNotEmpty()) {
                SectionCard(title = "Взвешивания", icon = Icons.Outlined.History, hue = LocalHues.current.plum) {
                    val list = ui.allWeights.reversed()
                    val shown = if (showAll) list else list.take(5)
                    shown.forEachIndexed { i, w ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val prev = list.getOrNull(list.indexOf(w) + 1)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable(onClickLabel = "Изменить") {
                                    fromList = true
                                    weightDay = LocalDate.ofEpochDay(w.epochDay)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(fmtDate(LocalDate.ofEpochDay(w.epochDay)), modifier = Modifier.weight(1f))
                            prev?.let {
                                Text(
                                    fmtSigned(w.weightKg - it.weightKg, "кг"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 12.dp),
                                )
                            }
                            Text(fmtKg(w.weightKg), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    if (list.size > 5) {
                        TextButton(onClick = { showAll = !showAll }) {
                            Text(if (showAll) "Свернуть" else "Показать все (${list.size})")
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    weightDay?.let { day ->
        val existing = ui.allWeights.firstOrNull { it.epochDay == day.toEpochDay() }
        val isToday = day == LocalDate.now() // вес — по календарю, как и weightDay
        var text by remember(day) {
            mutableStateOf((existing ?: ui.allWeights.lastOrNull())?.let { fmt1(it.weightKg) } ?: "")
        }
        val value = parseNumber(text)?.takeIf { it in 30.0..300.0 }
        AlertDialog(
            onDismissRequest = { weightDay = null },
            title = { Text(if (isToday) "Вес сегодня" else "Вес · ${fmtDate(day)}") },
            text = {
                NumberField(
                    "Вес",
                    text,
                    { text = it },
                    suffix = "кг",
                    error = if (text.isNotEmpty() && value == null) "От 30 до 300 кг" else null,
                    helper = if (isToday && existing != null && !fromList) "Сегодня уже взвешивались — значение заменится" else null,
                )
            },
            confirmButton = {
                TextButton(enabled = value != null, onClick = {
                    value?.let {
                        if (isWeightRecord(it, day, ui.allWeights, ui.profile)) porcia.record()
                        vm.setWeight(day, it)
                        if (!fromList) reportShortcut(context, QuickAction.WEIGH)
                    }
                    weightDay = null
                }) { Text("Сохранить") }
            },
            dismissButton = {
                if (existing != null && fromList) {
                    TextButton(
                        onClick = {
                            vm.deleteWeight(existing)
                            weightDay = null
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Удалить") }
                } else {
                    TextButton(onClick = { weightDay = null }) { Text("Отмена") }
                }
            },
        )
    }
}

@Composable
private fun StatsGrid(ui: ProgressUi, current: Double?, kgPerWeek: Double?, insights: Insights?) {
    val profile = ui.profile ?: return
    val today = diaryToday()
    val forecast = insights?.trend?.date?.takeIf { it.isAfter(today) }
        ?: current?.let { ProgressMath.forecast(it, profile.targetWeightKg, kgPerWeek, today) }
    val h = LocalHues.current
    val lost = current?.let { it - profile.startWeightKg }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.appear(0)) {
            StatTile("Сейчас", current?.let { fmtKg(it) } ?: "—", "цель ${fmtKg(profile.targetWeightKg)}", h.berry, Modifier.weight(1f))
            StatTile(
                "С начала",
                lost?.let { fmtSigned(it, "кг") } ?: "—",
                "с ${fmtShortDate(LocalDate.ofEpochDay(profile.startEpochDay))}",
                if (lost != null && lost < 0) h.sage else h.saffron,
                Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.appear(1)) {
            StatTile(
                "Темп",
                kgPerWeek?.let { fmtSigned(it, "кг/нед") } ?: "—",
                if (kgPerWeek == null) "нужно 2+ взвешивания" else "за 4 недели",
                h.mint,
                Modifier.weight(1f),
            )
            StatTile(
                "Прогноз",
                forecast?.let { fmtShortDate(it) } ?: ui.plan?.goalDate?.let { fmtShortDate(it) } ?: "—",
                when {
                    forecast != null -> "через ${ChronoUnit.WEEKS.between(today, forecast)} нед. при текущем темпе"
                    ui.plan?.goalDate != null -> "по плану"
                    else -> "цель достигнута"
                },
                h.plum,
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, sub: String, hue: Hue, modifier: Modifier = Modifier) {
    HueTile(hue, modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = hue.content)
        Text(value, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, minLines = 2)
    }
}

/** До месяца — столбец на день; дольше — среднее за неделю по дням с записями. */
private fun calorieBars(ui: ProgressUi): List<BarDatum> {
    val byDay = ui.totals.associate { it.epochDay to it.kcal }
    val days = ChronoUnit.DAYS.between(ui.from, ui.to) + 1
    if ((ui.range.days ?: days) <= 31) {
        return (0 until days).map { i ->
            val d = ui.from.plusDays(i)
            BarDatum(d, fmtShortDate(d), byDay[d.toEpochDay()] ?: 0.0)
        }
    }
    val weeks = ((days + 6) / 7).toInt()
    return (0 until weeks).map { w ->
        val start = ui.from.plusWeeks(w.toLong())
        val values = (0L until 7L).mapNotNull { byDay[start.plusDays(it).toEpochDay()] }.filter { it > 0 }
        BarDatum(start, "нед. ${fmtShortDate(start)}", if (values.isEmpty()) 0.0 else values.average())
    }
}

/**
 * Новый рекорд веса: меньше всех прежних взвешиваний, если цель — похудеть (больше всех — если
 * набрать). Нужны хотя бы два прежних взвешивания, иначе «рекордом» станет второе же.
 */
internal fun isWeightRecord(kg: Double, day: LocalDate, all: List<WeightEntity>, profile: StoredProfile?): Boolean {
    val p = profile ?: return false
    val before = all.filter { it.epochDay != day.toEpochDay() }.map { it.weightKg }
    if (before.size < 2 || p.targetWeightKg == p.startWeightKg) return false
    return if (p.targetWeightKg < p.startWeightKg) kg < before.min() - 0.05 else kg > before.max() + 0.05
}

/**
 * «Призрак» графика для пустого раздела: пунктир цели и бледные точки (вес) или столбики (калории)
 * на 15% яркости. Показывает, что здесь появится, без иллюстраций. Для TalkBack не существует —
 * смысл несёт подпись под ним.
 */
@Composable
private fun GhostChart(bars: Boolean) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    androidx.compose.foundation.Canvas(
        Modifier
            .fillMaxWidth()
            .height(88.dp)
            .clearAndSetSemantics {},
    ) {
        val faint = ink.copy(alpha = 0.15f)
        val goalY = size.height * 0.62f
        drawLine(
            ink.copy(alpha = 0.22f),
            start = androidx.compose.ui.geometry.Offset(0f, goalY),
            end = androidx.compose.ui.geometry.Offset(size.width, goalY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
        if (bars) {
            val heights = floatArrayOf(0.55f, 0.7f, 0.48f, 0.66f, 0.6f, 0.74f, 0.52f)
            val slot = size.width / heights.size
            val w = slot * 0.46f
            heights.forEachIndexed { i, h ->
                val top = size.height * (1f - h)
                drawRoundRect(
                    faint,
                    topLeft = androidx.compose.ui.geometry.Offset(slot * i + (slot - w) / 2f, top),
                    size = androidx.compose.ui.geometry.Size(w, size.height - top),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                )
            }
        } else {
            val ys = floatArrayOf(0.18f, 0.26f, 0.3f, 0.4f, 0.45f, 0.52f)
            val step = size.width / (ys.size + 1)
            ys.forEachIndexed { i, y ->
                drawCircle(faint, radius = 4.dp.toPx(), center = androidx.compose.ui.geometry.Offset(step * (i + 1), size.height * y))
            }
        }
    }
}
