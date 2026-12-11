package app.porcia.ui

import androidx.compose.runtime.getValue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import app.porcia.ui.theme.PorciaMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.pressScale
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

/** Зелёный акцент навигации: черта под выбранным разделом и кольцо вокруг профиля. */
@Composable
internal fun navAccent(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.4f) Color(0xFF4CC47E) else Color(0xFF22A45D)

private val TabText = TextStyle(fontFamily = Golos, fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.sp, fontFeatureSettings = "tnum")
private val PillLabel = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")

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

/**
 * Верх главных разделов: слева — то, что относится к разделу (день дневника, «+ Вес»), справа —
 * капсула разделов и профиль. Выбранный раздел — белая плашка с зелёной чертой, она переезжает
 * к нажатому разделу.
 */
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
        // На узких экранах (360 dp и меньше) дата сокращается, чтобы всё поместилось в строку.
        val compact = maxWidth < 384.dp
        Row(
            Modifier.fillMaxWidth().height(TopBarHeight).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Уходят вверх по очереди — сначала левая плашка, следом капсула; возвращаются в обратном порядке.
            Box(Modifier.graphicsLayer { chromeOut(hide(), 0, statusTop.toPx() + TopBarHeight.toPx()) }) { leading(compact) }
            Spacer(Modifier.weight(1f).width(6.dp))
            Box(Modifier.graphicsLayer { chromeOut(hide(), 1, statusTop.toPx() + TopBarHeight.toPx()) }) {
                TabsPill(
                    tabs,
                    selected,
                    onTab = { i ->
                        // Лёгкий щелчок под пальцем — как переключатель.
                        haptics.performHapticFeedback(if (i == selected) HapticFeedbackType.ContextClick else HapticFeedbackType.SegmentTick)
                        onTab(i)
                    },
                    onProfile = onProfile,
                    profileBadge = profileBadge,
                )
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
private fun TabsPill(tabs: List<TopTab>, selected: Int, onTab: (Int) -> Unit, onProfile: () -> Unit, profileBadge: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val accent = navAccent()
    val chip = if (dark) cs.surfaceContainerHighest else cs.surfaceContainerLowest
    // Где лежит каждый раздел внутри капсулы — плашка выбранного переезжает к нему.
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val target = bounds[selected]
    val xAnim = remember { Animatable(0f) }
    val wAnim = remember { Animatable(0f) }
    LaunchedEffect(target) {
        val (tx, tw) = target ?: return@LaunchedEffect
        // Первый раз плашка сразу на месте; дальше — переезжает к выбранному разделу.
        if (wAnim.value == 0f) {
            xAnim.snapTo(tx)
            wAnim.snapTo(tw)
        } else {
            val spec = spring<Float>(dampingRatio = 0.82f, stiffness = 520f)
            launch { xAnim.animateTo(tx, spec) }
            wAnim.animateTo(tw, spec)
        }
    }
    Row(
        Modifier
            .shadow(if (dark) 0.dp else 4.dp, CircleShape, ambientColor = Color(0x14000000), spotColor = Color(0x26000000))
            .clip(CircleShape)
            .background(if (dark) cs.surfaceContainerHigh else cs.surfaceContainer)
            .drawBehind {
                // Читается при рисовании, а не при компоновке: переезд плашки не пересобирает капсулу.
                val x = xAnim.value
                val w = wAnim.value
                if (w <= 0f) return@drawBehind
                // Разделы — во всю высоту капсулы (48 dp — удобно попасть пальцем), плашка — чуть меньше.
                val inset = 5.dp.toPx()
                val h = size.height - inset * 2
                // Положение разделов отсчитано от содержимого капсулы — внутри её отступа слева.
                val left = x + 4.dp.toPx()
                drawRoundRect(chip, Offset(left, inset), Size(w, h), CornerRadius(h / 2))
                val line = 18.dp.toPx()
                drawRoundRect(
                    accent,
                    Offset(left + (w - line) / 2, size.height - inset - 5.dp.toPx()),
                    Size(line, 2.5.dp.toPx()),
                    CornerRadius(2.dp.toPx()),
                )
            }
            .height(48.dp)
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, tab ->
            val on = i == selected
            Box(
                Modifier
                    .onPlaced { bounds[i] = it.positionInParent().x to it.size.width.toFloat() }
                    .clip(CircleShape)
                    .clickable(role = Role.Tab, onClick = { onTab(i) })
                    .semantics { this.selected = on }
                    .height(48.dp)
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tab.title,
                    style = TabText,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        ProfileButton(onProfile, profileBadge)
    }
}

/** Профиль — кружок с зелёным кольцом в конце капсулы разделов. */
@Composable
private fun ProfileButton(onClick: () -> Unit, badge: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val accent = navAccent()
    val source = remember { MutableInteractionSource() }
    val badgeColor = LocalHues.current.clay.accent
    // Точка «есть новое» не выскакивает, а вырастает с лёгкой отдачей.
    val dot by animateFloatAsState(
        if (badge) 1f else 0f,
        if (LocalReducedMotion.current) snap() else PorciaMotion.detent(),
        label = "badge",
    )
    Box(
        Modifier
            .size(48.dp)
            .pressScale(source, 0.92f)
            .clip(CircleShape)
            .clickable(interactionSource = source, indication = ripple(bounded = false, radius = 22.dp), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (badge) "Профиль и норма. Есть обновление" else "Профиль и норма" }
            .drawWithContent {
                drawContent()
                if (dot > 0.01f) {
                    val r = 4.5.dp.toPx() * dot
                    val c = Offset(size.width / 2 + 13.dp.toPx(), size.height / 2 - 13.dp.toPx())
                    drawCircle(cs.surfaceContainerHighest, radius = r + 2.dp.toPx() * dot, center = c)
                    drawCircle(badgeColor, radius = r, center = c)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .border(2.dp, accent, CircleShape)
                .padding(3.dp)
                .clip(CircleShape)
                .background(cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(PlateIcons.Profile, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

/** Плашка слева в верхней строке: день дневника или «+ Вес». */
@Composable
internal fun TopPill(
    text: String,
    description: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    /** Порядок значения (например, номер дня): новое большее значение въезжает снизу, меньшее — сверху. */
    order: Long = 0,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val source = remember { MutableInteractionSource() }
    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .pressScale(source, 0.95f)
                .shadow(if (dark) 0.dp else 4.dp, CircleShape, ambientColor = Color(0x14000000), spotColor = Color(0x26000000))
                .clip(CircleShape)
                .background(if (dark) cs.surfaceContainerHigh else cs.surfaceContainer)
                .clickable(interactionSource = source, indication = ripple(), role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .height(44.dp)
                .padding(start = if (icon != null) 10.dp else 14.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = cs.onSurface, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
            }
            // Смена дня — «перелистывание» цифр: следующий день въезжает снизу, прошлый — сверху;
            // ширина плашки подстраивается плавно.
            AnimatedContent(
                targetState = text to order,
                transitionSpec = {
                    val forward = targetState.second >= initialState.second
                    (slideInVertically(PorciaMotion.spatial()) { h -> if (forward) h / 2 else -h / 2 } + fadeIn(tween(PorciaMotion.SHORT, delayMillis = 60)))
                        .togetherWith(slideOutVertically(PorciaMotion.spatial()) { h -> if (forward) -h / 2 else h / 2 } + fadeOut(tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate)))
                        .using(SizeTransform(clip = true))
                },
                label = "pill",
            ) { (t, _) ->
                Text(t, style = PillLabel, color = cs.onSurface, maxLines = 1, softWrap = false)
            }
        }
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
