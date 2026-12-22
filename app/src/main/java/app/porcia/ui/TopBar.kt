package app.porcia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.Golos
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
internal fun navAccent(): Color = MaterialTheme.colorScheme.primary

private val TabText = TextStyle(fontFamily = Golos, fontSize = 14.sp, lineHeight = 19.sp)
private val PillLabel = TabText.copy(fontWeight = FontWeight.SemiBold)

private val SHORT_MONTHS = listOf("янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")
private val LONG_MONTHS = listOf(
    "января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря",
)

private val DayOfWeek.short: String
    get() = when (this) {
        DayOfWeek.MONDAY -> "Пн"
        DayOfWeek.TUESDAY -> "Вт"
        DayOfWeek.WEDNESDAY -> "Ср"
        DayOfWeek.THURSDAY -> "Чт"
        DayOfWeek.FRIDAY -> "Пт"
        DayOfWeek.SATURDAY -> "Сб"
        DayOfWeek.SUNDAY -> "Вс"
    }

/** «Сегодня», «Вчера», «Вт, 8 дек»; на узком экране — «8 дек»; в другом году — «8 дек 2025». */
internal fun pillDate(d: LocalDate, today: LocalDate = diaryToday(), compact: Boolean = false): String {
    val date = "${d.dayOfMonth} ${SHORT_MONTHS[d.monthValue - 1]}"
    return when {
        compact -> if (d.year != today.year) "$date ${d.year}" else date
        d == today -> "Сегодня"
        d == today.minusDays(1) -> "Вчера"
        d.year != today.year -> "$date ${d.year}"
        compact -> date
        else -> "${d.dayOfWeek.short}, $date"
    }
}

/** Для TalkBack: «Сегодня, 8 декабря», «Вчера, 7 декабря», «5 декабря». */
internal fun spokenDate(d: LocalDate, today: LocalDate = diaryToday()): String {
    val date = "${d.dayOfMonth} ${LONG_MONTHS[d.monthValue - 1]}" + if (d.year != today.year) " ${d.year}" else ""
    return when (d) {
        today -> "Сегодня, $date"
        today.minusDays(1) -> "Вчера, $date"
        else -> date
    }
}

internal data class TopTab(val title: String, val route: String)

/** Одна строка навигации. На узком экране вкладки можно прокрутить. */
@Composable
internal fun MainTopBar(
    tabs: List<TopTab>,
    selected: Int,
    onTab: (Int) -> Unit,
    onProfile: () -> Unit,
    modifier: Modifier = Modifier,
    /** Точка на профиле: в настройках ждёт новое (например, обновление). */
    profileBadge: Boolean = false,
    /** 0 — шапка на месте, 1 — спрятана (листают вниз). */
    hide: () -> Float = { 0f },
    /** Насколько видна линия под шапкой: 0 — у начала списка, 1 — содержимое под шапкой. */
    edge: () -> Float = { 0f },
    leading: @Composable (compact: Boolean) -> Unit = {},
) {
    val bg = MaterialTheme.colorScheme.background
    val hairline = MaterialTheme.colorScheme.outlineVariant
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val haptics = LocalHapticFeedback.current
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .drawBehind {
                // Подложка: под строкой состояния — фон, ниже — плавно в прозрачность. Содержимое,
                // уехавшее под шапку, тает, а не режется краем. Когда шапка спрятана, подложка
                // сжимается до строки состояния.
                val p = hide()
                val solid = statusTop.toPx()
                val end = solid + (TopBarHeight.toPx() + 6.dp.toPx()) * (1f - p) + 14.dp.toPx()
                drawRect(
                    Brush.verticalGradient(
                        0f to bg.copy(alpha = 0.97f),
                        (solid / end).coerceIn(0f, 1f) to bg.copy(alpha = 0.94f),
                        ((solid + (end - solid) * 0.55f) / end).coerceIn(0f, 1f) to bg.copy(alpha = 0.72f),
                        1f to bg.copy(alpha = 0f),
                        endY = end,
                    ),
                    size = Size(size.width, end),
                )
                // Линия-граница в полпикселя, как в iOS: появляется, только когда под шапкой есть
                // содержимое, и уходит вместе с шапкой. Без тени и без смены фона.
                val e = edge() * (1f - p)
                if (e > 0.01f) {
                    val y = solid + TopBarHeight.toPx()
                    drawLine(
                        hairline.copy(alpha = hairline.alpha * e),
                        start = androidx.compose.ui.geometry.Offset(0f, y),
                        end = androidx.compose.ui.geometry.Offset(size.width, y),
                        strokeWidth = (0.5.dp.toPx()).coerceAtLeast(1f),
                    )
                }
            }
            .statusBarsPadding(),
    ) {
        val compact = maxWidth < 378.dp
        val leadingLimit = maxWidth * 0.31f
        Row(
            Modifier.fillMaxWidth().height(TopBarHeight).padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.widthIn(max = leadingLimit).graphicsLayer {
                chromeOut(hide(), 0, statusTop.toPx() + TopBarHeight.toPx())
            }) { leading(compact) }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Row(Modifier.graphicsLayer { chromeOut(hide(), 1, statusTop.toPx() + TopBarHeight.toPx()) }
                    .horizontalScroll(rememberScrollState())) {
                    val cs = MaterialTheme.colorScheme
                    tabs.forEachIndexed { index, tab ->
                        val active = index == selected
                        Box(
                            Modifier.height(48.dp).widthIn(min = 48.dp)
                                .padding(vertical = 4.dp)
                                .clip(CircleShape)
                                .background(if (active) cs.surfaceContainerLow else Color.Transparent)
                                .clickable(role = Role.Tab) {
                                    haptics.performHapticFeedback(if (active) HapticFeedbackType.ContextClick else HapticFeedbackType.SegmentTick)
                                    onTab(index)
                                }.semantics { this.selected = active }
                                .padding(horizontal = if (compact) 5.dp else 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                tab.title, style = TabText,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) cs.onSurface else cs.onSurfaceVariant, maxLines = 1,
                            )
                            if (active) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp)
                                .width(20.dp).height(3.dp).background(cs.primary, CircleShape))
                        }
                    }
                }
            }
            Box(Modifier.size(48.dp).graphicsLayer { chromeOut(hide(), 1, statusTop.toPx() + TopBarHeight.toPx()) }
                .clip(CircleShape).clickable(role = Role.Button, onClick = onProfile), contentAlignment = Alignment.Center) {
                Icon(PlateIcons.Profile, if (profileBadge) "Профиль, есть обновление" else "Профиль и норма",
                    tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(36.dp).border(1.7.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(7.dp))
                if (profileBadge) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 8.dp)
                    .size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
        }
    }
}

/** Уход шапки: вверх, растворяясь и чуть уменьшаясь; [order] — очередь (второй трогается позже). */
private fun GraphicsLayerScope.chromeOut(p: Float, order: Int, lift: Float) {
    val q = ((p - order * 0.14f) / 0.86f).coerceIn(0f, 1f)
    translationY = -lift * 0.85f * q
    alpha = (1f - q * 1.35f).coerceIn(0f, 1f)
    val s = 1f - 0.07f * q
    scaleX = s
    scaleY = s
    transformOrigin = TransformOrigin(0.5f, 0f)
}

@Composable
internal fun TopPill(
    text: String,
    description: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    order: Long = 0,
) {
    val ink = MaterialTheme.colorScheme.primary
    Row(Modifier.height(48.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 5.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
        .padding(horizontal = 9.dp)
        .semantics { contentDescription = description }, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(18.dp))
        Text(text, style = PillLabel, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        if (icon == null) Icon(PlateIcons.ChevronDown, null, tint = ink, modifier = Modifier.size(18.dp))
    }
}

/** Выбор дня дневника: будущие дни недоступны, «Сегодня» — одним нажатием. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPickerDialog(day: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val today = diaryToday()
    // После полуночи календарный сегодняшний день тоже можно открыть.
    val last = LocalDate.now()
    val lastMillis = last.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = (today.year - 5)..last.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= lastMillis
            override fun isSelectableYear(year: Int) = year <= last.year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L))) }
                onDismiss()
            }) { Text("Открыть") }
        },
        dismissButton = {
            TextButton(onClick = {
                onPick(today)
                onDismiss()
            }) { Text("Сегодня") }
        },
    ) {
        DatePicker(
            state,
            showModeToggle = false,
            title = { Text("Какой день открыть", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
        )
    }
}
