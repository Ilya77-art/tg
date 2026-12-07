package app.porcia.ui.diary

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import kotlin.math.PI
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.porcia.R
import app.porcia.domain.NutritionPlan
import app.porcia.ui.components.NoteText
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.AnimatedNumber
import app.porcia.ui.theme.LocalDataColors
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import kotlin.math.cos
import kotlin.math.sin

/** Одно кольцо на тарелке: сколько съедено из нормы и чем рисовать. */
private class Ring(
    val name: String,
    val eaten: Double,
    val target: Int,
    val unit: String,
    /** Начало и конец заливки: кольцо светлеет к началу, как на фитнес-браслете. */
    val start: Color,
    val end: Color,
    val stroke: Dp,
) {
    /** Доля нормы; второй круг — перебор, дальше не рисуем. */
    val fraction: Float get() = if (target > 0) (eaten / target).toFloat().coerceIn(0f, 2f) else 0f
    val overBy: Double? get() = (eaten - target).takeIf { target > 0 && it >= 0.5 }
}

private val PlateSize = 236.dp
private val KcalStroke = 14.dp
private val MacroStroke = 10.dp
private val RingGap = 3.dp

/**
 * Сводка дня — тарелка на скатерти. За тарелкой баннер, на тарелке, как на фитнес-браслете,
 * отдельные кольца: снаружи калории, дальше белки, жиры и углеводы. Каждое заполняется
 * до своей нормы; перебор — второй, более тёмный круг. В центре — сколько ккал осталось.
 * Под тарелкой — подписи колец в том же порядке, чтобы цвет не был единственной подсказкой.
 */
@Composable
internal fun PlateSummary(ui: DiaryUi, plan: NutritionPlan, slide: Modifier = Modifier, justLogged: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val plate = LocalPlateColors.current
    val data = LocalDataColors.current
    val dark = cs.background.luminance() < 0.4f
    val eaten = ui.kcal
    val remaining = plan.targetKcal - eaten
    val over = remaining < 0
    val rings = listOf(
        Ring("Калории", eaten, plan.targetKcal, "ккал", plate.ringStart, cs.primary, KcalStroke),
        Ring("Белки", ui.protein, plan.proteinG, "г", data.protein.lighten(dark), data.protein, MacroStroke),
        Ring("Жиры", ui.fat, plan.fatG, "г", data.fat.lighten(dark), data.fat, MacroStroke),
        Ring("Углеводы", ui.carbs, plan.carbsG, "г", data.carbs.lighten(dark), data.carbs, MacroStroke),
    )

    // Параллакс: при прокрутке скатерть уезжает медленнее карточки, тарелка чуть отдаляется.
    // Положение читаем только в слое отрисовки — прокрутка не перестраивает экран.
    var cardY by remember { mutableFloatStateOf(Float.NaN) }
    val restY = remember { floatArrayOf(Float.NaN) }
    fun scrolled(): Float {
        val y = cardY
        if (y.isNaN()) return 0f
        if (restY[0].isNaN() || y > restY[0]) restY[0] = y
        return (restY[0] - y).coerceAtLeast(0f)
    }
    val reduced = LocalReducedMotion.current

    Column(slide) {
        Box(
            Modifier
                .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                .fillMaxWidth()
                .height(PlateSize + 40.dp)
                .onGloballyPositioned { cardY = it.positionInRoot().y }
                .clip(RoundedCornerShape(32.dp))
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
            Image(
                painterResource(R.drawable.plate_banner),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    // Запас по краям, чтобы при сдвиге не показался край картинки.
                    scaleX = 1.18f
                    scaleY = 1.18f
                    if (!reduced) translationY = (scrolled() * 0.4f).coerceAtMost(size.height * 0.09f)
                },
            )
            // В тёмной теме яркая скатерть приглушена, чтобы не слепила.
            if (dark) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)))
            Plate(
                rings,
                remaining,
                from = plan.targetKcal.toDouble(),
                day = ui.day,
                justLogged = justLogged,
                modifier = Modifier.graphicsLayer {
                    if (reduced) return@graphicsLayer
                    val d = scrolled()
                    val k = (d / size.height).coerceIn(0f, 1f)
                    scaleX = 1f - 0.1f * k
                    scaleY = 1f - 0.1f * k
                    translationY = (d * 0.18f).coerceAtMost(18.dp.toPx())
                },
            )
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

@Composable
private fun Plate(rings: List<Ring>, remaining: Double, from: Double, day: LocalDate, justLogged: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val plate = LocalPlateColors.current
    val reduced = LocalReducedMotion.current
    val dark = cs.background.luminance() < 0.4f
    val dish = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val well = if (dark) cs.surfaceContainer else cs.surfaceContainerLow
    // Каждое кольцо доезжает до значения своей пружиной; разная жёсткость — естественная лесенка.
    val shown = rings.mapIndexed { i, r ->
        val a = remember { Animatable(if (reduced) r.fraction else 0f) }
        LaunchedEffect(r.fraction, reduced) {
            if (reduced) a.snapTo(r.fraction) else a.animateTo(r.fraction, spring(dampingRatio = 0.9f, stiffness = 70f - i * 8f))
        }
        a
    }
    val overShade = if (dark) Color.White else Color.Black
    // Кольцо закрылось после записи — по нему пробегает блик, кольцо на миг «вдыхает»,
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

    Box(
        modifier.size(PlateSize).shadow(14.dp, CircleShape, ambientColor = Color(0xFF3A2010), spotColor = Color(0xFF3A2010)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val outer = size.minDimension / 2
            drawCircle(dish, radius = outer)
            drawCircle(plate.plateRim, radius = outer - 3.dp.toPx(), style = Stroke(1.dp.toPx()))
            var edge = outer - 9.dp.toPx()
            rings.forEachIndexed { i, r ->
                val stroke = r.stroke.toPx()
                val radius = edge - stroke / 2
                drawRing(
                    radius = radius,
                    width = stroke,
                    fraction = shown[i].value,
                    start = r.start,
                    end = r.end,
                    track = r.end.copy(alpha = if (dark) 0.24f else 0.16f),
                    over = lerp(r.end, overShade, 0.3f),
                    glint = glints[i].value,
                )
                edge = radius - stroke / 2 - RingGap.toPx()
            }
            // Донышко тарелки — чуть другой тон и тонкий обод.
            drawCircle(well, radius = edge - 2.dp.toPx())
            drawCircle(plate.plateRim, radius = edge - 2.dp.toPx(), style = Stroke(1.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val over = remaining < 0
            val big = if (over) -remaining else remaining
            AnimatedNumber(
                big,
                { (if (over) "+" else "") + fmtInt(it) },
                style = if (fmtInt(big).length >= 5) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineLarge,
                from = from,
            )
            Text(
                if (over) "ккал сверх\nнормы" else "ккал\nосталось",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(88.dp),
            )
        }
    }
}

/**
 * Кольцо от 12 часов по часовой. Первый круг — градиент [start] → [end] со скруглёнными концами,
 * перебор — второй круг цветом [over]; у его конца тень, чтобы было видно, где круг закончился.
 */
private fun DrawScope.drawRing(
    radius: Float,
    width: Float,
    fraction: Float,
    start: Color,
    end: Color,
    track: Color,
    over: Color,
    glint: Float = 0f,
) {
    val pulse = if (glint > 0f) sin(PI * glint).toFloat() else 0f
    val stroke = width * (1f + 0.22f * pulse)
    drawCircle(track, radius = radius, style = Stroke(width))
    if (fraction <= 0.002f) return
    val topLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(2 * radius, 2 * radius)
    fun pointAt(f: Float): Offset {
        val a = Math.toRadians(360.0 * f - 90.0)
        return Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
    }
    val first = fraction.coerceAtMost(1f)
    rotate(-90f) {
        drawArc(
            Brush.sweepGradient(0f to start, first.coerceAtLeast(0.05f) to end, 1f to end, center = center),
            startAngle = 0f,
            sweepAngle = 360f * first,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(stroke, cap = StrokeCap.Butt),
        )
    }
    // Концы скругляем сами: у градиентной дуги начальный конец иначе взял бы цвет конца.
    drawCircle(start, radius = stroke / 2, center = pointAt(0f))
    drawCircle(end, radius = stroke / 2, center = pointAt(first))
    if (fraction > 1f) {
        val second = fraction - 1f
        val tip = pointAt(second)
        val a = Math.toRadians(360.0 * second - 90.0)
        // Тень под концом второго круга — сдвинута по ходу кольца.
        val shadowAt = Offset(tip.x - sin(a).toFloat() * stroke * 0.18f, tip.y + cos(a).toFloat() * stroke * 0.18f)
        drawCircle(Color.Black.copy(alpha = 0.22f), radius = stroke / 2 + 1f, center = shadowAt)
        rotate(-90f) {
            drawArc(over, 0f, 360f * second, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
        }
        drawCircle(over, radius = stroke / 2, center = pointAt(0f))
        drawCircle(over, radius = stroke / 2, center = tip)
    }
    if (pulse > 0f) {
        // Блик — светлая «комета» с затухающим хвостом, обегает кольцо от 12 часов.
        val head = 360f * glint
        rotate(-90f) {
            for (k in 0 until 10) {
                val a = 0.75f * pulse * (1f - k / 10f)
                drawArc(
                    Color.White.copy(alpha = a),
                    startAngle = head - (k + 1) * 5f,
                    sweepAngle = 5.5f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(stroke * 0.55f, cap = StrokeCap.Butt),
                )
            }
        }
    }
}

/** Начало кольца — светлее, как на фитнес-браслете; в тёмной теме сдвиг меньше. */
private fun Color.lighten(dark: Boolean) = lerp(this, Color.White, if (dark) 0.22f else 0.35f)

/** Подписи колец в порядке снаружи внутрь: точка цвета кольца, название, съедено и норма. */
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
