package app.porcia.ui.diary

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.porcia.domain.NutritionPlan
import app.porcia.ui.components.NoteText
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.AnimatedNumber
import app.porcia.ui.theme.LocalDataColors
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Одна дорожка: сколько съедено из нормы и чем рисовать. */
private class Ring(
    val name: String,
    /** Подпись на самой дорожке. */
    val label: String,
    val eaten: Double,
    val target: Int,
    val unit: String,
    /** Начало и конец заливки: дорожка светлеет к началу, как на фитнес-браслете. */
    val start: Color,
    val end: Color,
    val stroke: Dp,
) {
    /** Доля нормы; второй круг — перебор, дальше не рисуем. */
    val fraction: Float get() = if (target > 0) (eaten / target).toFloat().coerceIn(0f, 2f) else 0f
    val overBy: Double? get() = (eaten - target).takeIf { target > 0 && it >= 0.5 }
}

private val HeroHeight = 276.dp
private val KcalStroke = 22.dp
private val MacroStroke = 16.dp
private val RingGap = 5.dp

/** Скругление внешнего края; внутренние дорожки — меньше, но не острее [MinCorner]. */
private val OuterCorner = 60.dp
private val MinCorner = 22.dp

/**
 * Сводка дня — четыре вложенные дорожки во всю ширину экрана: снаружи калории, дальше белки, жиры
 * и углеводы. Форма — прямоугольник со скруглёнными углами, как место под ней, поэтому дорожки
 * длинные и толстые, а подписи помещаются прямо на них. Каждая заполняется от середины верхнего края
 * по часовой стрелке до своей нормы; перебор — второй, более тёмный круг. В центре — сколько ккал осталось.
 *
 * При прокрутке вниз дорожки расходятся в глубину, как телескоп: зазоры растут, внутренние уходят
 * к центру и бледнеют, число в центре тает первым, а вся сводка уезжает чуть медленнее списка.
 */
@Composable
internal fun DayRings(ui: DiaryUi, plan: NutritionPlan, slide: Modifier = Modifier, justLogged: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val plate = LocalPlateColors.current
    val data = LocalDataColors.current
    val dark = cs.background.luminance() < 0.4f
    val eaten = ui.kcal
    val remaining = plan.targetKcal - eaten
    val over = remaining < 0
    val rings = listOf(
        Ring("Калории", "Калории", eaten, plan.targetKcal, "ккал", plate.ringStart, cs.primary, KcalStroke),
        Ring("Белки", "Белки", ui.protein, plan.proteinG, "г", data.protein.lighten(dark), data.protein, MacroStroke),
        Ring("Жиры", "Жиры", ui.fat, plan.fatG, "г", data.fat.lighten(dark), data.fat, MacroStroke),
        Ring("Углеводы", "Углеводы", ui.carbs, plan.carbsG, "г", data.carbs.lighten(dark), data.carbs, MacroStroke),
    )

    // Насколько сводка ушла вверх при прокрутке. Читаем только в слоях отрисовки — прокрутка
    // перерисовывает дорожки, но не перестраивает экран.
    var cardY by remember { mutableFloatStateOf(Float.NaN) }
    val restY = remember { floatArrayOf(Float.NaN) }
    fun scrolled(): Float {
        val y = cardY
        if (y.isNaN()) return 0f
        if (restY[0].isNaN() || y > restY[0]) restY[0] = y
        return (restY[0] - y).coerceAtLeast(0f)
    }
    val reduced = LocalReducedMotion.current
    val heroPx = with(LocalDensity.current) { HeroHeight.toPx() }

    // Вся сводка с подписями уезжает чуть медленнее списка и бледнеет — карточки приёмов пищи наезжают на неё.
    val maxLift = with(LocalDensity.current) { 56.dp.toPx() }
    Column(
        slide.graphicsLayer {
            if (reduced) return@graphicsLayer
            val d = scrolled()
            translationY = (d * 0.3f).coerceAtMost(maxLift)
            alpha = 1f - 0.45f * (d / heroPx).coerceIn(0f, 1f)
        },
    ) {
        Box(
            Modifier
                .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                .fillMaxWidth()
                .height(HeroHeight)
                .onGloballyPositioned { cardY = it.positionInRoot().y }
                .clearAndSetSemantics {
                    contentDescription = buildString {
                        append(if (over) "Сверх нормы ${fmtInt(-remaining)} ккал" else "Осталось ${fmtInt(remaining)} ккал")
                        rings.forEach { r ->
                            append(". ${r.name}: ${fmtInt(r.eaten)} из ${fmtInt(r.target)} ${r.unit}")
                            r.overBy?.let { append(", на ${fmtInt(it)} больше") }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Tracks(
                rings,
                day = ui.day,
                justLogged = justLogged,
                depth = { if (reduced) 0f else (scrolled() / heroPx).coerceIn(0f, 1f) },
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    if (reduced) return@graphicsLayer
                    val k = (scrolled() / heroPx).coerceIn(0f, 1f)
                    // Центр отдаляется глубже дорожек: мельчает и тает быстрее них.
                    scaleX = 1f - 0.2f * k
                    scaleY = 1f - 0.2f * k
                    alpha = (1f - 2.2f * k).coerceIn(0f, 1f)
                },
            ) {
                val big = if (over) -remaining else remaining
                AnimatedNumber(
                    big,
                    { (if (over) "+" else "") + fmtInt(it) },
                    style = MaterialTheme.typography.displayMedium,
                    from = plan.targetKcal.toDouble(),
                )
                Text(
                    if (over) "ккал сверх нормы" else "ккал осталось",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        // Совет «не страшно» — только при заметном переборе; +5% — это и так в пределах точности.
        AnimatedVisibility(-remaining > plan.targetKcal * 0.1, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            NoteText(
                "Один такой день не страшен — ориентируйтесь на среднее за неделю.",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
            )
        }
        RingLegend(rings, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp))
    }
}

/** Геометрия дорожки: путь от середины верха по часовой стрелке и его длина. */
private class Track(val path: Path, val measure: PathMeasure, val length: Float, val bounds: Rect, val corner: Float) {
    val center: Offset get() = bounds.center
}

@Composable
private fun Tracks(
    rings: List<Ring>,
    day: LocalDate,
    justLogged: Boolean,
    depth: () -> Float,
) {
    val cs = MaterialTheme.colorScheme
    val reduced = LocalReducedMotion.current
    val dark = cs.background.luminance() < 0.4f
    // Каждая дорожка доезжает до значения своей пружиной; разная жёсткость — естественная лесенка.
    val shown = rings.mapIndexed { i, r ->
        val a = remember { Animatable(if (reduced) r.fraction else 0f) }
        LaunchedEffect(r.fraction, reduced) {
            if (reduced) a.snapTo(r.fraction) else a.animateTo(r.fraction, spring(dampingRatio = 0.9f, stiffness = 70f - i * 8f))
        }
        a
    }
    val overShade = if (dark) Color.White else Color.Black
    // Дорожка закрылась после записи — по ней пробегает блик, она на миг «вдыхает»,
    // телефон отвечает коротким подтверждением. Смена дня и первое открытие — без этого.
    val haptics = LocalHapticFeedback.current
    val logged by rememberUpdatedState(justLogged)
    val glints = rings.mapIndexed { i, r ->
        val g = remember { Animatable(0f) }
        val last = remember(day) { floatArrayOf(r.fraction) }
        LaunchedEffect(r.fraction, day) {
            val before = last[0]
            last[0] = r.fraction
            if (reduced || !logged || before >= 1f || r.fraction < 1f) return@LaunchedEffect
            withTimeoutOrNull(2_500) { snapshotFlow { shown[i].value }.first { it >= 0.985f } }
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            g.snapTo(0f)
            g.animateTo(1f, tween(1_100, easing = LinearEasing))
            g.snapTo(0f)
        }
        g
    }
    val text = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val onTrack = cs.onSurfaceVariant
    val onFill = cs.surface

    Canvas(Modifier.fillMaxSize()) {
        val d = depth()
        var edge = 0f
        rings.forEachIndexed { i, r ->
            val stroke = r.stroke.toPx()
            // Глубина: зазоры растут, внутренние дорожки уходят к центру и бледнеют сильнее внешних.
            val gap = RingGap.toPx() * (1f + 1.3f * d)
            val inset = edge + stroke / 2
            edge = inset + stroke / 2 + gap
            if (inset * 2 >= size.height - stroke) return@forEachIndexed
            val track = track(inset, max(MinCorner.toPx(), OuterCorner.toPx() - inset))
            val fade = (1f - d * (0.15f + 0.12f * i)).coerceIn(0f, 1f)
            drawTrack(
                track,
                width = stroke,
                fraction = shown[i].value,
                start = r.start,
                end = r.end,
                trackColor = r.end.copy(alpha = if (dark) 0.22f else 0.15f),
                over = lerp(r.end, overShade, 0.3f),
                glint = glints[i].value,
                alpha = fade,
            )
            drawLabel(text, r.label, labelStyle, track, stroke, shown[i].value, onTrack, onFill, fade)
        }
    }
}

/** Прямоугольник со скруглёнными углами, отступивший на [inset] от краёв, — от середины верха по часовой. */
private fun DrawScope.track(inset: Float, corner: Float): Track {
    val r = Rect(inset, inset, size.width - inset, size.height - inset)
    val c = min(corner, min(r.width, r.height) / 2)
    val p = Path().apply {
        moveTo(r.center.x, r.top)
        lineTo(r.right - c, r.top)
        arcTo(Rect(r.right - 2 * c, r.top, r.right, r.top + 2 * c), -90f, 90f, false)
        lineTo(r.right, r.bottom - c)
        arcTo(Rect(r.right - 2 * c, r.bottom - 2 * c, r.right, r.bottom), 0f, 90f, false)
        lineTo(r.left + c, r.bottom)
        arcTo(Rect(r.left, r.bottom - 2 * c, r.left + 2 * c, r.bottom), 90f, 90f, false)
        lineTo(r.left, r.top + c)
        arcTo(Rect(r.left, r.top, r.left + 2 * c, r.top + 2 * c), 180f, 90f, false)
        close()
    }
    val m = PathMeasure().apply { setPath(p, false) }
    return Track(p, m, m.length, r, c)
}

/**
 * Дорожка и её заливка. Первый круг — градиент [start] → [end] вдоль пути, концы скруглены
 * вручную (иначе начальный конец взял бы цвет конца); перебор — второй круг цветом [over] с тенью у конца.
 */
private fun DrawScope.drawTrack(
    t: Track,
    width: Float,
    fraction: Float,
    start: Color,
    end: Color,
    trackColor: Color,
    over: Color,
    glint: Float,
    alpha: Float,
) {
    val pulse = if (glint > 0f) sin(PI * glint).toFloat() else 0f
    val stroke = width * (1f + 0.2f * pulse)
    drawPath(t.path, trackColor, alpha = alpha, style = Stroke(width))
    if (fraction <= 0.002f) return
    val first = fraction.coerceAtMost(1f)
    val firstLen = t.length * first
    val seg = Path()
    t.measure.getSegment(0f, firstLen, seg, true)
    drawPath(seg, alongPath(t, firstLen, start, end), alpha = alpha, style = Stroke(stroke, cap = StrokeCap.Butt))
    drawCircle(start, radius = stroke / 2, center = t.measure.getPosition(0f), alpha = alpha)
    drawCircle(end, radius = stroke / 2, center = t.measure.getPosition(firstLen), alpha = alpha)
    if (fraction > 1f) {
        val secondLen = t.length * (fraction - 1f)
        val tip = t.measure.getPosition(secondLen)
        val dir = t.measure.getTangent(secondLen)
        // Тень под концом второго круга — сдвинута по ходу дорожки.
        drawCircle(Color.Black.copy(alpha = 0.22f * alpha), radius = stroke / 2 + 1f, center = tip + dir * (stroke * 0.18f))
        val second = Path()
        t.measure.getSegment(0f, secondLen, second, true)
        drawPath(second, over, alpha = alpha, style = Stroke(stroke, cap = StrokeCap.Butt))
        drawCircle(over, radius = stroke / 2, center = t.measure.getPosition(0f), alpha = alpha)
        drawCircle(over, radius = stroke / 2, center = tip, alpha = alpha)
    }
    if (pulse > 0f) {
        // Блик — светлая «комета» с затухающим хвостом, обегает дорожку от середины верха.
        val head = t.length * glint
        val piece = t.length / 70f
        for (k in 0 until 10) {
            val a = 0.75f * pulse * (1f - k / 10f)
            val from = head - (k + 1) * piece
            if (from < 0f) break
            val p = Path()
            t.measure.getSegment(from, from + piece * 1.1f, p, true)
            drawPath(p, Color.White.copy(alpha = a * alpha), style = Stroke(stroke * 0.55f, cap = StrokeCap.Butt))
        }
    }
}

/**
 * Градиент вдоль пути. Sweep-градиент вокруг центра с точками, взятыми на самом пути: у вытянутого
 * прямоугольника угол растёт неравномерно, а так цвет меняется равномерно по длине.
 */
private fun alongPath(t: Track, filled: Float, start: Color, end: Color): Brush {
    val steps = 16
    val positions = FloatArray(steps + 2)
    val colors = IntArray(steps + 2)
    var last = 0f
    for (s in 0..steps) {
        val f = s / steps.toFloat()
        val p = t.measure.getPosition(t.length * f)
        // Угол от 12 часов по часовой, 0…1.
        var a = ((atan2(p.y - t.center.y, p.x - t.center.x) * 180 / PI + 90 + 360) % 360 / 360).toFloat()
        if (s == 0) a = 0f
        if (s == steps) a = 1f
        a = max(a, last)
        last = a
        positions[s] = a
        colors[s] = lerp(start, end, (t.length * f / filled.coerceAtLeast(1f)).coerceIn(0f, 1f)).toArgb()
    }
    positions[steps + 1] = 1f
    colors[steps + 1] = end.toArgb()
    return object : ShaderBrush() {
        override fun createShader(size: Size): Shader =
            android.graphics.SweepGradient(t.center.x, t.center.y, colors, positions).apply {
                setLocalMatrix(android.graphics.Matrix().apply { setRotate(-90f, t.center.x, t.center.y) })
            }
    }
}

/**
 * Подпись на верхнем крае дорожки, слева от старта. Заливка доходит туда последней; когда дошла —
 * текст светлый, на цвете дорожки.
 */
private fun DrawScope.drawLabel(
    measurer: TextMeasurer,
    label: String,
    style: androidx.compose.ui.text.TextStyle,
    t: Track,
    stroke: Float,
    fraction: Float,
    onTrack: Color,
    onFill: Color,
    alpha: Float,
) {
    val layout: TextLayoutResult = measurer.measure(label, style)
    val startPoint = t.measure.getPosition(0f)
    val right = startPoint.x - stroke / 2 - 8.dp.toPx()
    val left = right - layout.size.width
    // Подпись — только на прямом участке верхнего края.
    if (left < t.bounds.left + t.corner) return
    // Путь идёт от середины верха вправо и возвращается слева: точка левее старта на x — в конце пути.
    val middle = t.length - (startPoint.x - (left + right) / 2)
    val covered = fraction * t.length >= middle
    drawText(
        layout,
        color = if (covered) onFill else onTrack,
        topLeft = Offset(left, startPoint.y - layout.size.height / 2f),
        alpha = alpha,
    )
}

/** Начало дорожки — светлее, как на фитнес-браслете; в тёмной теме сдвиг меньше. */
private fun Color.lighten(dark: Boolean) = lerp(this, Color.White, if (dark) 0.22f else 0.35f)

/** Подписи дорожек в порядке снаружи внутрь: точка цвета дорожки, название, съедено и норма. */
@Composable
private fun RingLegend(rings: List<Ring>, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        rings.forEach { r ->
            Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Brush.linearGradient(listOf(r.start, r.end))))
                    Spacer(Modifier.width(6.dp))
                    Text(r.name, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1)
                }
                AnimatedNumber(
                    r.eaten,
                    { if (r.unit == "г") "${fmtInt(it)} г" else fmtInt(it) },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 2.dp),
                )
                val overBy = r.overBy
                Text(
                    if (overBy != null) "+${fmtInt(overBy)} сверх" else "из ${fmtInt(r.target)}" + if (r.unit == "г") " г" else "",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (overBy != null) FontWeight.SemiBold else null,
                    color = if (overBy != null) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
