package app.porcia.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.porcia.domain.DatedValue
import app.porcia.ui.fmtShortDate
import app.porcia.ui.theme.LocalDataColors
import app.porcia.ui.theme.TabularNumbers
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** DASHED — прогноз: та же величина, что и сплошная линия, но ещё не измеренная. */
enum class SeriesStyle { LINE, DOTS, DASHED }

data class ChartSeries(
    val name: String,
    val color: Color,
    val points: List<DatedValue>,
    val style: SeriesStyle,
    /** Заливка под линией — только для главной линии графика. */
    val fill: Boolean = false,
)

/** Опорная линия (цель, норма) — не серия данных, рисуется цветом текста. */
data class ReferenceLine(val value: Double, val label: String, val labelAtStart: Boolean = false)

/** «Красивые» деления оси: шаг 1, 2 или 5 × 10ⁿ. */
fun niceTicks(minValue: Double, maxValue: Double, count: Int = 4): List<Double> {
    var lo = minValue
    var hi = maxValue
    if (hi - lo < 1e-9) {
        lo -= 1.0
        hi += 1.0
    }
    val rough = (hi - lo) / count
    val mag = 10.0.pow(floor(log10(rough)))
    val norm = rough / mag
    val step = mag * when {
        norm < 1.5 -> 1.0
        norm < 3.0 -> 2.0
        norm < 7.0 -> 5.0
        else -> 10.0
    }
    val start = floor(lo / step) * step
    val end = ceil(hi / step) * step
    val ticks = mutableListOf<Double>()
    var v = start
    while (v <= end + step / 2) {
        ticks += v
        v += step
    }
    return ticks
}

private val PLOT_HEIGHT = 180.dp
private val X_AXIS_BAND = 24.dp

/**
 * Линейный график по датам. Нажатие или ведение пальцем ставит перекрестие на ближайшую дату,
 * а строка над графиком показывает значения всех серий на эту дату.
 */
@Composable
fun TimeSeriesChart(
    series: List<ChartSeries>,
    from: LocalDate,
    to: LocalDate,
    valueFormat: (Double) -> String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    reference: ReferenceLine? = null,
    tickFormat: (Double) -> String = valueFormat,
) {
    val dates = remember(series) { series.flatMap { s -> s.points.map { it.date } }.distinct().sorted() }
    var selected by remember(series) { mutableStateOf<LocalDate?>(null) }
    // Линии прорисовываются слева направо при первом показе и при смене периода.
    val reduced = LocalReducedMotion.current
    val reveal = remember(series.map { it.points.size }, from, to) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(PorciaMotion.XLONG + 150, easing = PorciaMotion.Heavy)) }
    val shownDate = selected ?: dates.lastOrNull()

    Column(modifier.fillMaxWidth()) {
        Readout(
            title = shownDate?.let { fmtShortDate(it) } ?: "",
            rows = series.mapNotNull { s ->
                val p = s.points.firstOrNull { it.date == shownDate } ?: return@mapNotNull null
                ReadoutRow(valueFormat(p.value), s.name, s.color, s.style)
            },
        )
        Spacer(Modifier.height(8.dp))

        val measurer = rememberTextMeasurer()
        val data = LocalDataColors.current
        val textColor = MaterialTheme.colorScheme.onSurfaceVariant
        val axisStyle = MaterialTheme.typography.labelSmall.merge(TabularNumbers).copy(color = textColor)
        val crosshairColor = MaterialTheme.colorScheme.onSurfaceVariant

        val all = series.flatMap { s -> s.points.map { it.value } } + listOfNotNull(reference?.value)
        val ticks = if (all.isEmpty()) listOf(0.0, 1.0) else niceTicks(all.min(), all.max())
        val yMin = ticks.first()
        val yMax = ticks.last()
        val span = max(1L, to.toEpochDay() - from.toEpochDay())

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(PLOT_HEIGHT + X_AXIS_BAND)
                .semantics { this.contentDescription = contentDescription }
                .pointerInput(dates, from, to) {
                    fun pick(x: Float) {
                        val left = 44.dp.toPx()
                        val w = size.width - left - 12.dp.toPx()
                        val day = from.toEpochDay() + ((x - left) / w * span).toDouble()
                        selected = dates.minByOrNull { abs(it.toEpochDay() - day) }
                    }
                    detectTapGestures { pick(it.x) }
                }
                .pointerInput(dates, from, to) {
                    detectHorizontalDragGestures { change, _ ->
                        val left = 44.dp.toPx()
                        val w = size.width - left - 12.dp.toPx()
                        val day = from.toEpochDay() + ((change.position.x - left) / w * span).toDouble()
                        selected = dates.minByOrNull { abs(it.toEpochDay() - day) }
                    }
                },
        ) {
            val left = 44.dp.toPx()
            val right = size.width - 12.dp.toPx()
            val top = 8.dp.toPx()
            val bottom = PLOT_HEIGHT.toPx()
            fun x(d: LocalDate) = left + (d.toEpochDay() - from.toEpochDay()).toFloat() / span * (right - left)
            fun y(v: Double) = (bottom - (v - yMin) / (yMax - yMin) * (bottom - top)).toFloat()

            drawGrid(ticks, ::y, left, right, data.grid, measurer, axisStyle, tickFormat)
            drawDateAxis(from, to, left, right, bottom, measurer, axisStyle)

            reference?.let { ref ->
                val yy = y(ref.value)
                drawLine(textColor.copy(alpha = 0.8f), Offset(left, yy), Offset(right, yy), strokeWidth = 1.5.dp.toPx())
                val layout = measurer.measure(ref.label, axisStyle)
                val lx = if (ref.labelAtStart) left + 4.dp.toPx() else right - layout.size.width
                drawText(layout, topLeft = Offset(lx, yy - layout.size.height - 2.dp.toPx()))
            }

            shownDate?.takeIf { selected != null }?.let { d ->
                drawLine(crosshairColor, Offset(x(d), top), Offset(x(d), bottom), strokeWidth = 1.dp.toPx())
            }

            clipRect(right = left + (right - left) * reveal.value + 8.dp.toPx()) {
            for (s in series) {
                val pts = s.points.sortedBy { it.date }
                when (s.style) {
                    SeriesStyle.LINE -> {
                        if (pts.size >= 2) {
                            val path = Path()
                            pts.forEachIndexed { i, p ->
                                if (i == 0) path.moveTo(x(p.date), y(p.value)) else path.lineTo(x(p.date), y(p.value))
                            }
                            if (s.fill) {
                                // Мягкая заливка под линией — тот же цвет, к оси сходит на нет.
                                val area = Path().apply {
                                    addPath(path)
                                    lineTo(x(pts.last().date), bottom)
                                    lineTo(x(pts.first().date), bottom)
                                    close()
                                }
                                drawPath(area, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.18f), s.color.copy(alpha = 0f)), startY = top, endY = bottom))
                            }
                            drawPath(
                                path,
                                s.color,
                                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                        pts.lastOrNull()?.let { drawMarker(Offset(x(it.date), y(it.value)), s.color, data.surface) }
                    }
                    SeriesStyle.DOTS -> pts.forEach { drawMarker(Offset(x(it.date), y(it.value)), s.color, data.surface) }
                    SeriesStyle.DASHED -> if (pts.size >= 2) {
                        val path = Path()
                        pts.forEachIndexed { i, p ->
                            if (i == 0) path.moveTo(x(p.date), y(p.value)) else path.lineTo(x(p.date), y(p.value))
                        }
                        drawPath(
                            path,
                            s.color,
                            style = Stroke(
                                2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                            ),
                        )
                    }
                }
                pts.firstOrNull { it.date == shownDate && selected != null }?.let {
                    drawMarker(Offset(x(it.date), y(it.value)), s.color, data.surface, radius = 5.dp.toPx())
                }
            }
            }
        }

        if (series.size >= 2) {
            Spacer(Modifier.height(8.dp))
            Legend(series.map { LegendItem(it.name, it.color, it.style) })
        }
    }
}

data class BarDatum(val date: LocalDate, val label: String, val value: Double)

/** Столбцы ≤24dp, скругление 4dp только сверху, зазор 2dp. Нажатие выделяет столбец. */
@Composable
fun BarChart(
    bars: List<BarDatum>,
    color: Color,
    seriesName: String,
    valueFormat: (Double) -> String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    reference: ReferenceLine? = null,
    tickFormat: (Double) -> String = valueFormat,
) {
    var selected by remember(bars) { mutableStateOf<Int?>(null) }
    val shown = selected ?: bars.indexOfLast { it.value > 0 }.takeIf { it >= 0 }
    // Столбцы вырастают волной слева направо.
    val reduced = LocalReducedMotion.current
    val grow = remember(bars.size, bars.firstOrNull()?.date) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(grow) { grow.animateTo(1f, tween(PorciaMotion.XLONG, easing = PorciaMotion.Heavy)) }

    Column(modifier.fillMaxWidth()) {
        Readout(
            title = shown?.let { bars[it].label } ?: "",
            rows = shown?.let { listOf(ReadoutRow(valueFormat(bars[it].value), seriesName, color, null)) } ?: emptyList(),
        )
        Spacer(Modifier.height(8.dp))

        val measurer = rememberTextMeasurer()
        val data = LocalDataColors.current
        val textColor = MaterialTheme.colorScheme.onSurfaceVariant
        val axisStyle = MaterialTheme.typography.labelSmall.merge(TabularNumbers).copy(color = textColor)
        val maxV = max(bars.maxOfOrNull { it.value } ?: 0.0, reference?.value ?: 0.0)
        val ticks = niceTicks(0.0, max(maxV, 1.0))
        val yMax = ticks.last()

        Canvas(
            Modifier
                .fillMaxWidth()
                .height(PLOT_HEIGHT + X_AXIS_BAND)
                .semantics { this.contentDescription = contentDescription }
                .pointerInput(bars) {
                    detectTapGestures { pos ->
                        val left = 44.dp.toPx()
                        val slot = (size.width - left - 12.dp.toPx()) / max(1, bars.size)
                        val i = ((pos.x - left) / slot).toInt()
                        selected = if (i in bars.indices) i else null
                    }
                },
        ) {
            val left = 44.dp.toPx()
            val right = size.width - 12.dp.toPx()
            val top = 8.dp.toPx()
            val bottom = PLOT_HEIGHT.toPx()
            fun y(v: Double) = (bottom - v / yMax * (bottom - top)).toFloat()

            drawGrid(ticks, ::y, left, right, data.grid, measurer, axisStyle, tickFormat)

            val slot = (right - left) / max(1, bars.size)
            val barW = min(24.dp.toPx(), slot - 2.dp.toPx()).coerceAtLeast(1f)
            val radius = min(4.dp.toPx(), barW / 2)
            bars.forEachIndexed { i, b ->
                if (b.value <= 0) return@forEachIndexed
                val cx = left + slot * (i + 0.5f)
                val wave = ((grow.value * 1.6f - i.toFloat() / max(1, bars.size) * 0.6f)).coerceIn(0f, 1f)
                if (wave <= 0f) return@forEachIndexed
                val yTop = bottom - (bottom - y(b.value)) * wave
                val alpha = if (selected == null || selected == i) 1f else 0.45f
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = cx - barW / 2,
                            top = yTop,
                            right = cx + barW / 2,
                            bottom = bottom,
                            topLeftCornerRadius = CornerRadius(radius),
                            topRightCornerRadius = CornerRadius(radius),
                        ),
                    )
                }
                drawPath(path, color.copy(alpha = alpha))
            }

            reference?.let { ref ->
                val yy = y(ref.value)
                drawLine(textColor.copy(alpha = 0.8f), Offset(left, yy), Offset(right, yy), strokeWidth = 1.5.dp.toPx())
                val layout = measurer.measure(ref.label, axisStyle)
                drawText(layout, topLeft = Offset(right - layout.size.width, yy - layout.size.height - 2.dp.toPx()))
            }

            // Подписи оси X: первая, средняя, последняя.
            val labelIdx = listOf(0, bars.size / 2, bars.size - 1).distinct().filter { it in bars.indices }
            labelIdx.forEach { i ->
                val layout = measurer.measure(bars[i].label, axisStyle)
                val cx = left + slot * (i + 0.5f)
                val xPos = (cx - layout.size.width / 2).coerceIn(left, right - layout.size.width)
                drawText(layout, topLeft = Offset(xPos, bottom + 6.dp.toPx()))
            }
        }
    }
}

private fun DrawScope.drawMarker(center: Offset, color: Color, surface: Color, radius: Float = 4.dp.toPx()) {
    drawCircle(surface, radius + 2.dp.toPx(), center)
    drawCircle(color, radius, center)
}

private fun DrawScope.drawGrid(
    ticks: List<Double>,
    y: (Double) -> Float,
    left: Float,
    right: Float,
    gridColor: Color,
    measurer: TextMeasurer,
    style: TextStyle,
    format: (Double) -> String,
) {
    ticks.forEach { t ->
        val yy = y(t)
        drawLine(gridColor, Offset(left, yy), Offset(right, yy), strokeWidth = 1f)
        val layout = measurer.measure(format(t), style)
        drawText(layout, topLeft = Offset(left - layout.size.width - 6.dp.toPx(), yy - layout.size.height / 2))
    }
}

private fun DrawScope.drawDateAxis(
    from: LocalDate,
    to: LocalDate,
    left: Float,
    right: Float,
    bottom: Float,
    measurer: TextMeasurer,
    style: TextStyle,
) {
    val span = to.toEpochDay() - from.toEpochDay()
    val dates = if (span <= 0) listOf(from) else listOf(from, from.plusDays(span / 2), to)
    dates.forEach { d ->
        val layout = measurer.measure(fmtShortDate(d), style)
        val x = if (span <= 0) left else left + (d.toEpochDay() - from.toEpochDay()).toFloat() / span * (right - left)
        val xPos = (x - layout.size.width / 2).coerceIn(left, right - layout.size.width)
        drawText(layout, topLeft = Offset(xPos, bottom + 6.dp.toPx()))
    }
}

private data class ReadoutRow(val value: String, val name: String, val color: Color, val style: SeriesStyle?)

/** Значение — главное, название серии — второстепенное, ключ — короткий штрих цвета серии. */
@Composable
private fun Readout(title: String, rows: List<ReadoutRow>) {
    Column(Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            rows.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Box(Modifier.width(12.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(r.color))
                    Spacer(Modifier.width(6.dp))
                    Text(r.value, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(6.dp))
                    Text(r.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

data class LegendItem(val name: String, val color: Color, val style: SeriesStyle)

@Composable
fun Legend(items: List<LegendItem>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (item.style) {
                    SeriesStyle.LINE -> Box(
                        Modifier.width(16.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(item.color),
                    )
                    SeriesStyle.DOTS -> Box(Modifier.size(8.dp).clip(CircleShape).background(item.color))
                    SeriesStyle.DASHED -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        repeat(3) { Box(Modifier.width(4.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(item.color)) }
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(item.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
