package app.porcia.ui.advice

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import app.porcia.domain.advice.AdviceArea
import app.porcia.ui.components.HueBadge
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.appear
import app.porcia.ui.theme.hue
import app.porcia.ui.theme.pressScale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.Insights
import app.porcia.data.insights
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.advice.Advice
import app.porcia.domain.advice.AdviceAction
import app.porcia.domain.advice.Indicator
import app.porcia.domain.advice.Level
import app.porcia.domain.advice.NormSource
import app.porcia.domain.advice.Priority
import app.porcia.domain.advice.RoutineItem
import app.porcia.ui.components.Disclosure
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtShortDate
import app.porcia.ui.theme.ScreenTitle
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class AdviceViewModel(private val container: AppContainer) : ViewModel() {
    val insights: StateFlow<Insights?> = container.insights()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun setCalibration(value: Double, day: Long) = container.profileStore.setCalibration(value, day)
}

/** Куда ведёт кнопка совета. Уточнение нормы делается прямо здесь. */
enum class AdviceDestination { DIARY, PROGRESS, BODY, PROFILE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdviceScreen(vm: AdviceViewModel, onNavigate: (AdviceDestination) -> Unit) {
    val insights by vm.insights.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text("Советы", style = ScreenTitle) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val i = insights
        if (i == null) {
            Box(Modifier.fillMaxSize().padding(padding))
            return@Scaffold
        }

        fun calibrate() {
            val e = i.expenditure ?: return
            val before = i.stored.tdeeCalibration
            val beforeDay = i.stored.calibratedEpochDay
            scope.launch {
                vm.setCalibration(e.calibration, i.today.toEpochDay())
                val target = NutritionCalculator.plan(i.profile.copy(tdeeCalibration = e.calibration), i.today).targetKcal
                val result = snackbar.showSnackbar(
                    "Норма уточнена: ${fmtInt(target)} ккал в день",
                    actionLabel = "Отменить",
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) vm.setCalibration(before, beforeDay)
            }
        }

        fun act(action: AdviceAction) = when (action) {
            AdviceAction.WEIGH -> onNavigate(AdviceDestination.PROGRESS)
            AdviceAction.MEASURE -> onNavigate(AdviceDestination.BODY)
            AdviceAction.LOG_FOOD -> onNavigate(AdviceDestination.DIARY)
            AdviceAction.PROFILE -> onNavigate(AdviceDestination.PROFILE)
            AdviceAction.CALIBRATE -> calibrate()
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NoteText(
                "Советы по международным нормам с учётом ваших взвешиваний, замеров и дневника. " +
                    "Обновляются сами, когда появляются новые записи. Откуда нормы — в «Профиль → Источники данных».",
            )

            IndicatorsCard(i.report.indicators, Modifier.appear(0))

            val groups = i.report.advice.groupBy { it.priority }
            Priority.entries.forEach { p ->
                val list = groups[p].orEmpty()
                if (list.isEmpty()) return@forEach
                GroupTitle(
                    when (p) {
                        Priority.HIGH -> "Важно сейчас"
                        Priority.MEDIUM -> "Стоит сделать"
                        Priority.LOW -> "Поддерживать"
                    },
                )
                list.forEachIndexed { n, a -> AdviceCard(a, onAction = ::act, modifier = Modifier.appear(n + 1)) }
            }

            RoutineCard(i.report.routine, i.today)

            NoteText(
                "Это общие рекомендации для здоровых взрослых, а не медицинский совет. При хронических болезнях, " +
                    "беременности, в подростковом возрасте или после 65 лет план питания и нагрузок стоит обсудить с врачом.",
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

@Composable
private fun IndicatorsCard(indicators: List<Indicator>, modifier: Modifier = Modifier) {
    SectionCard(modifier, title = "Ваши показатели", icon = PlateIcons.Body, hue = LocalHues.current.berry) {
        indicators.forEachIndexed { index, ind ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ind.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(ind.value, style = MaterialTheme.typography.headlineSmall)
                }
                LevelPill(ind.level)
            }
            Text(ind.verdict, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            Text(
                "Норма: ${ind.norm}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Оценка показателя: цвет всегда вместе со словом и значком. */
@Composable
fun LevelPill(level: Level, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val h = LocalHues.current
    val (bg, fg) = when (level) {
        Level.GOOD -> h.sage.container to h.sage.content
        Level.WATCH -> h.saffron.container to h.saffron.content
        Level.RISK -> cs.errorContainer to cs.onErrorContainer
        Level.HIGH_RISK -> cs.error to cs.onError
    }
    val icon = when (level) {
        Level.GOOD -> Icons.Outlined.Check
        Level.WATCH -> Icons.Outlined.Info
        else -> Icons.Outlined.WarningAmber
    }
    Pill(level.label, icon, bg, fg, modifier)
}

@Composable
private fun Pill(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(bg).padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@Composable
private fun AdviceCard(advice: Advice, onAction: (AdviceAction) -> Unit, modifier: Modifier = Modifier) {
    val hue = advice.area.hue
    SectionCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HueBadge(advice.area.icon, hue, size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                advice.area.title,
                style = MaterialTheme.typography.labelLarge,
                color = hue.content,
                modifier = Modifier.weight(1f),
            )
            if (advice.priority == Priority.HIGH) {
                Pill("важно", Icons.Outlined.WarningAmber, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        Text(advice.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
        Text(advice.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        advice.howOften?.let {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = hue.content, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Как часто: ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(it, style = MaterialTheme.typography.titleSmall)
            }
        }
        advice.action?.let { a ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                val source = remember { MutableInteractionSource() }
                FilledTonalButton(
                    onClick = { onAction(a) },
                    interactionSource = source,
                    modifier = Modifier.pressScale(source),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = hue.container, contentColor = hue.content),
                ) { Text(a.label) }
            }
        }
    }
}

@Composable
private fun RoutineCard(items: List<RoutineItem>, today: LocalDate) {
    SectionCard(title = "Режим: что и как часто", icon = Icons.Outlined.Schedule, hue = LocalHues.current.mint) {
        items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(item.howOften, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val last = when {
                    item.due == null -> null
                    item.lastDone == null -> "ещё не было"
                    else -> "последний раз ${ago(item.lastDone, today)}"
                }
                Text(
                    listOfNotNull(item.note, last).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                when (item.due) {
                    true -> Pill("пора", Icons.Outlined.Schedule, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                    false -> Pill("сделано", Icons.Outlined.Check, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                    null -> Unit
                }
            }
        }
    }
}

private fun ago(date: LocalDate, today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(date, today).toInt()
    return when {
        days <= 0 -> "сегодня"
        days == 1 -> "вчера"
        days < 7 -> "$days ${plural(days, "день", "дня", "дней")} назад"
        else -> fmtShortDate(date)
    }
}

private fun plural(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10
    val m100 = n % 100
    return when {
        m10 == 1 && m100 != 11 -> one
        m10 in 2..4 && m100 !in 12..14 -> few
        else -> many
    }
}

/** Значок темы совета. */
private val AdviceArea.icon: ImageVector
    get() = when (this) {
        AdviceArea.HEALTH -> Icons.Outlined.FavoriteBorder
        AdviceArea.FOOD -> Icons.Outlined.Restaurant
        AdviceArea.MOVE -> Icons.AutoMirrored.Outlined.DirectionsWalk
        AdviceArea.TRACK -> Icons.Outlined.Straighten
        AdviceArea.REST -> Icons.Outlined.Bedtime
    }
