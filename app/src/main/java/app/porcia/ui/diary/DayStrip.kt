package app.porcia.ui.diary

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.porcia.ui.RU
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.springClickable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.max
import kotlin.math.min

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

/**
 * Заголовок дня. Смена дня читается направлением: более поздний день въезжает снизу вверх,
 * более ранний — сверху вниз, как страницы календаря.
 */
@Composable
internal fun DayHeader(day: LocalDate, today: LocalDate, onToday: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedContent(
            targetState = day,
            transitionSpec = {
                val dir = if (targetState.isAfter(initialState)) 1 else -1
                (slideInVertically(PorciaMotion.spatial()) { h -> h * dir } + fadeIn(tween(PorciaMotion.MEDIUM))) togetherWith
                    (slideOutVertically(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedAccelerate)) { h -> -h * dir } +
                        fadeOut(tween(PorciaMotion.SHORT))) using SizeTransform(clip = true)
            },
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.weight(1f),
            label = "dayTitle",
        ) { d ->
            Text(
                dayTitle(d, today),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
                modifier = Modifier.semantics { heading() },
            )
        }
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
 *
 * Выбранный день отмечен одной «каплей», которая перетекает к новому дню: передний край
 * догоняет палец быстрее заднего, капля на миг вытягивается и снова становится кругом.
 */
@Composable
internal fun WeekStrip(day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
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
        val sel = ChronoUnit.DAYS.between(start, day).toInt().takeIf { it in 0..6 }
        WeekRow(start, sel, day, today, onPick)
    }
}

@Composable
private fun WeekRow(start: LocalDate, sel: Int?, day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val reduced = LocalReducedMotion.current
    // Два края капли: передний — жёсткая пружина, задний — мягкая; между ними капля и тянется.
    val head = remember(start) { Animatable((sel ?: 0).toFloat()) }
    val tail = remember(start) { Animatable((sel ?: 0).toFloat()) }
    val shown = remember(start) { Animatable(if (sel != null) 1f else 0f) }
    LaunchedEffect(sel, reduced) {
        if (sel == null) {
            shown.animateTo(0f, tween(PorciaMotion.SHORT))
            return@LaunchedEffect
        }
        val to = sel.toFloat()
        if (reduced) {
            head.snapTo(to)
            tail.snapTo(to)
            shown.snapTo(1f)
            return@LaunchedEffect
        }
        coroutineScope {
            launch { shown.animateTo(1f, tween(PorciaMotion.SHORT)) }
            launch { head.animateTo(to, spring(dampingRatio = 0.8f, stiffness = 900f)) }
            launch { tail.animateTo(to, spring(dampingRatio = 0.85f, stiffness = 260f)) }
        }
    }
    // Где по высоте стоит кружок с числом — меряем по первой ячейке, чтобы капля совпала с ним
    // при любом размере шрифта.
    var dotY by remember { mutableFloatStateOf(-1f) }
    val fill = cs.primary
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (dotY < 0f || shown.value <= 0f) return@drawBehind
                val cell = size.width / 7f
                val r = 20.dp.toPx()
                val a = cell * (min(head.value, tail.value) + 0.5f) - r
                val b = cell * (max(head.value, tail.value) + 0.5f) + r
                // Пока тянется — чуть тоньше, как настоящая капля.
                val stretch = ((b - a) - 2 * r) / cell
                val h = 2 * r * (1f - 0.12f * stretch.coerceIn(0f, 1f))
                drawRoundRect(
                    fill.copy(alpha = fill.alpha * shown.value),
                    topLeft = Offset(a, dotY - h / 2),
                    size = Size(b - a, h),
                    cornerRadius = CornerRadius(h / 2),
                )
            },
    ) {
        for (i in 0 until 7) {
            val d = start.plusDays(i.toLong())
            DayCell(
                shortDays[i], d, selected = d == day, isToday = d == today, Modifier.weight(1f),
                // Ячейки одной высоты и стоят вверху ряда: положение кружка в ячейке = положение в ряду.
                onDot = if (i == 0) { c -> dotY = c.positionInParent().y + c.size.height / 2f } else null,
            ) { onPick(d) }
        }
    }
}

@Composable
private fun DayCell(
    label: String,
    d: LocalDate,
    selected: Boolean,
    isToday: Boolean,
    modifier: Modifier,
    onDot: ((LayoutCoordinates) -> Unit)?,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ink by animateColorAsState(if (selected) cs.onPrimary else cs.onSurface, tween(PorciaMotion.SHORT), label = "dayInk")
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
        Box(
            Modifier
                .size(40.dp)
                .then(if (onDot != null) Modifier.onGloballyPositioned(onDot) else Modifier)
                .then(if (isToday && !selected) Modifier.border(1.5.dp, cs.primary, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                d.dayOfMonth.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = ink,
            )
        }
    }
}
