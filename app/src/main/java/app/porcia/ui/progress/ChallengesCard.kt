package app.porcia.ui.progress

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.porcia.domain.Challenge
import app.porcia.domain.ChallengeKind
import app.porcia.domain.ChallengeProgress
import app.porcia.domain.DayMark
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion

/** Идущие челленджи и сколько пройдено всего. */
data class ChallengesUi(val active: List<ChallengeProgress> = emptyList(), val completed: Int = 0)

private val ChallengeKind.hue: Hue
    @Composable get() = LocalHues.current.let {
        when (this) {
            ChallengeKind.PROTEIN -> it.berry
            ChallengeKind.VEGGIES -> it.sage
            ChallengeKind.NO_SWEET_DRINKS -> it.plum
            ChallengeKind.FIBER -> it.saffron
            ChallengeKind.ON_TARGET -> it.clay
        }
    }

/** «62 из 110 г белка» — сколько сегодня. */
private fun ChallengeProgress.todayText(): String? {
    val v = today ?: return null
    val g = goal ?: return null
    return when (challenge.kind) {
        ChallengeKind.PROTEIN -> "сегодня ${fmtInt(v)} из ${fmtInt(g)} г белка"
        ChallengeKind.VEGGIES -> "сегодня ${fmtInt(v)} из ${fmtInt(g)} г"
        ChallengeKind.FIBER -> "сегодня ${fmtInt(v)} из ${fmtInt(g)} г клетчатки"
        ChallengeKind.ON_TARGET -> "сегодня ${fmtInt(v)} из ${fmtInt(g)} ккал, итог — вечером"
        ChallengeKind.NO_SWEET_DRINKS -> null
    }
}

private fun ChallengeProgress.status(): String {
    if (finished) {
        return when {
            perfect -> "Пройден без пропусков: $done из ${days.size} дней"
            passed -> "Пройден: $done из ${days.size} дней"
            else -> "Итог: $done из ${days.size} дней. Засчитывается от 80 % — попробуйте ещё раз"
        }
    }
    val head = "День $dayNumber из ${days.size}"
    val todayMark = days.getOrNull(dayNumber - 1)?.mark
    val tail = when {
        slip != null -> "сегодня — «$slip», день не засчитан"
        todayMark == DayMark.DONE -> "сегодня выполнено"
        challenge.kind == ChallengeKind.NO_SWEET_DRINKS -> "пока без сладких напитков"
        else -> todayText()
    }
    return listOfNotNull(head, tail).joinToString(" · ")
}

@Composable
fun ChallengesCard(
    ui: ChallengesUi,
    onStart: (ChallengeKind, Int) -> Unit,
    onStop: (ChallengeKind) -> Unit,
    onFinish: (ChallengeProgress) -> Unit,
    onRepeat: (ChallengeProgress) -> Unit,
    modifier: Modifier = Modifier,
) {
    var picking by remember { mutableStateOf<ChallengeKind?>(null) }
    var stopping by remember { mutableStateOf<ChallengeKind?>(null) }
    var showMore by rememberSaveable { mutableStateOf(false) }
    val available = ChallengeKind.entries.filter { k -> ui.active.none { it.challenge.kind == k } }

    SectionCard(
        modifier,
        title = "Челленджи",
        icon = PlateIcons.Flag,
        hue = LocalHues.current.saffron,
        trailing = if (ui.completed > 0) {
            { Text("Пройдено: ${ui.completed}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            null
        },
    ) {
        if (ui.active.isEmpty()) {
            NoteText("Одна привычка на 7–14 дней. Дни отмечаются сами — по записям в дневнике.")
            Spacer(Modifier.height(4.dp))
        }
        ui.active.forEachIndexed { i, p ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ChallengeRow(p, onStop = { stopping = p.challenge.kind }, onFinish = { onFinish(p) }, onRepeat = { onRepeat(p) })
        }
        if (available.isNotEmpty()) {
            if (ui.active.isEmpty() || showMore) {
                if (ui.active.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Text("Начать ещё", style = MaterialTheme.typography.titleSmall)
                }
                available.forEach { k -> OfferRow(k) { picking = k } }
            } else {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { showMore = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp)) {
                    Text("Начать ещё один")
                }
            }
        }
    }

    picking?.let { kind ->
        var days by remember(kind) { mutableStateOf(kind.days) }
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(kind.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(kind.rule, style = MaterialTheme.typography.bodyLarge)
                    NoteText(kind.why)
                    Text("Сколько дней", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(7, 14).forEach { n ->
                            FilterChip(
                                selected = days == n,
                                onClick = { days = n },
                                label = { Text("$n дней") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = kind.hue.container,
                                    selectedLabelColor = kind.hue.content,
                                ),
                            )
                        }
                    }
                    NoteText("Засчитывается, если выполнено 80 % дней: один пропуск в неделю не страшен.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onStart(kind, days)
                    picking = null
                    showMore = false
                }) { Text("Начать") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Отмена") } },
        )
    }

    stopping?.let { kind ->
        AlertDialog(
            onDismissRequest = { stopping = null },
            title = { Text("Остановить челлендж?") },
            text = { Text("«${kind.title}» уберётся с экрана, отмеченные дни не сохранятся.") },
            confirmButton = {
                TextButton(onClick = {
                    onStop(kind)
                    stopping = null
                }) { Text("Остановить") }
            },
            dismissButton = { TextButton(onClick = { stopping = null }) { Text("Продолжить") } },
        )
    }
}

@Composable
private fun ChallengeRow(p: ChallengeProgress, onStop: () -> Unit, onFinish: () -> Unit, onRepeat: () -> Unit) {
    val hue = p.challenge.kind.hue
    Column {
        Row(verticalAlignment = Alignment.Top) {
            ProgressRing(p, hue)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(p.challenge.kind.title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(p.status(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                DayStrip(p, hue)
            }
            if (!p.finished) {
                IconButton(onClick = onStop, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Остановить «${p.challenge.kind.title}»",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        if (p.finished) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 78.dp)) {
                FilledTonalButton(onClick = onRepeat) { Text("Ещё раз") }
                TextButton(onClick = onFinish) { Text(if (p.passed) "Готово" else "Убрать") }
            }
        }
    }
}

/** Кольцо прогресса: доля выполненных дней, в центре — «3/7». */
@Composable
private fun ProgressRing(p: ChallengeProgress, hue: Hue) {
    val reduced = LocalReducedMotion.current
    val sweep = remember { Animatable(if (reduced) p.fraction else 0f) }
    LaunchedEffect(p.fraction) {
        if (reduced) sweep.snapTo(p.fraction) else sweep.animateTo(p.fraction, tween(PorciaMotion.LONG, easing = PorciaMotion.Emphasized))
    }
    val track = hue.container
    val color = hue.accent
    Box(
        Modifier
            .size(64.dp)
            .clearAndSetSemantics { contentDescription = "Выполнено ${p.done} из ${p.days.size} дней" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(64.dp)) {
            val w = 6.dp.toPx()
            val inset = w / 2
            val arcSize = Size(size.width - w, size.height - w)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
            if (sweep.value > 0f) {
                drawArc(color, -90f, 360f * sweep.value, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
        Text(
            "${p.done}/${p.days.size}",
            style = MaterialTheme.typography.titleSmall,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Дни челленджа в ряд. Различаются формой, а не только цветом: выполнено — закрашенный кружок,
 * не выполнено — черта, не записано — пустой кружок, сегодня — толстое кольцо, впереди — точка.
 */
@Composable
private fun DayStrip(p: ChallengeProgress, hue: Hue) {
    val muted = MaterialTheme.colorScheme.outline
    val faint = MaterialTheme.colorScheme.outlineVariant
    val missed = p.days.count { it.mark == DayMark.MISSED }
    val empty = p.days.count { it.mark == DayMark.EMPTY }
    val described = buildString {
        append("Выполнено ${p.done}")
        if (missed > 0) append(", не выполнено $missed")
        if (empty > 0) append(", без записей $empty")
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(14.dp)
            .semantics { contentDescription = described },
    ) {
        val n = p.days.size
        val r = 5.dp.toPx().coerceAtMost(size.width / (n * 3f))
        // Первая точка — вровень с текстом над ней.
        val slot = if (n > 1) ((size.width - 2 * r) / (n - 1)).coerceAtMost(22.dp.toPx()) else 0f
        val cy = size.height / 2
        p.days.forEachIndexed { i, d ->
            val c = Offset(r + slot * i, cy)
            when (d.mark) {
                DayMark.DONE -> drawCircle(hue.accent, r, c)
                DayMark.MISSED -> drawLine(muted, Offset(c.x - r, cy), Offset(c.x + r, cy), 2.dp.toPx(), StrokeCap.Round)
                DayMark.EMPTY -> drawCircle(muted, r - 0.6.dp.toPx(), c, style = Stroke(1.2.dp.toPx()))
                DayMark.TODAY -> drawCircle(hue.accent, r - 1.dp.toPx(), c, style = Stroke(2.dp.toPx()))
                DayMark.AHEAD -> drawCircle(faint, r * 0.45f, c)
            }
        }
    }
}

@Composable
private fun OfferRow(kind: ChallengeKind, onClick: () -> Unit) {
    val hue = kind.hue
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = "Начать", onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp)) {
            Canvas(Modifier.size(12.dp)) { drawCircle(hue.accent, size.minDimension / 2, style = Stroke(2.dp.toPx())) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(kind.title, style = MaterialTheme.typography.titleSmall)
            Text(kind.rule, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Text("${kind.days} дн.", style = MaterialTheme.typography.labelLarge, color = hue.content)
    }
}

/** Новый челлендж с сегодняшнего дня. */
fun newChallenge(kind: ChallengeKind, days: Int, today: Long) = Challenge(kind, today, days)
