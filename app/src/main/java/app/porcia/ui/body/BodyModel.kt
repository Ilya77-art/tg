package app.porcia.ui.body

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import app.porcia.ui.components.Disclosure
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import kotlinx.coroutines.Job
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.domain.body.BodyShape
import app.porcia.domain.body.BodyZone
import app.porcia.domain.body.ShapePart
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Готовые ракурсы: для тех, кому неудобно крутить пальцем, и для TalkBack. */
private enum class ModelView(val title: String, val yaw: Float) {
    FRONT("Анфас", 0f),
    HALF("Наискось", (PI / 4).toFloat()),
    SIDE("Профиль", (PI / 2).toFloat()),
}

/**
 * Объёмная модель по силуэтам: поворачивается пальцем, кольца показывают срезы, а пунктир — прошлый
 * замер. Ниже — обхваты зон и изменение. Это реконструкция по двум фото, а не скан глубины.
 */
@Composable
fun BodyModelCard(
    title: String,
    shape: BodyShape,
    previous: BodyShape?,
    previousLabel: String?,
    modifier: Modifier = Modifier,
) {
    // Поворот: пока палец на модели — ровно за пальцем; отпустили — модель докручивается по
    // инерции со скоростью пальца и плавно тормозит. Вращение можно поймать на ходу.
    var yaw by rememberSaveable { mutableFloatStateOf(ModelView.HALF.yaw) }
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    val spin = remember { arrayOfNulls<Job>(1) }
    var spinning by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(1f) }
    val drag = rememberDraggableState { dx -> yaw += dx / width * PI.toFloat() }
    val zones = BodyZone.entries.mapNotNull { z -> shape.circumference(z)?.let { Triple(z, it, previous?.circumference(z)) } }
    val description = "Объёмная модель тела по фото. " + zones.joinToString(", ") { (z, v, _) -> "${z.title.lowercase()} ${fmtInt(v)} см" }

    SectionCard(modifier = modifier, title = title, icon = Icons.Outlined.ViewInAr, hue = LocalHues.current.sage) {
        val cs = MaterialTheme.colorScheme
        val hues = LocalHues.current
        val fill = hues.clay.container
        val edge = lerp(hues.clay.accent, cs.outline, 0.5f)
        val ring = hues.clay.content.copy(alpha = 0.25f)
        val accent = cs.primary
        val ghost = hues.berry.accent
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(340.dp)
                .semantics { contentDescription = description }
                .onSizeChanged { width = it.width.coerceAtLeast(1).toFloat() }
                .draggable(
                    drag,
                    Orientation.Horizontal,
                    // Сразу ловим касание, только пока модель крутится по инерции; в покое вертикальный
                    // жест остаётся прокрутке страницы.
                    startDragImmediately = spinning,
                    onDragStarted = {
                        spin[0]?.cancel()
                        spinning = false
                    },
                    onDragStopped = { velocity ->
                        if (reduced) return@draggable
                        spinning = true
                        spin[0] = scope.launch {
                            try {
                                // Скорость пальца в пикселях → угловая скорость; торможение — экспоненциальное.
                                animateDecay(yaw, velocity / width * PI.toFloat(), FloatExponentialDecaySpec(frictionMultiplier = 2.2f)) { v, _ -> yaw = v }
                            } finally {
                                spinning = false
                            }
                        }
                    },
                ),
        ) {
            val geo = Geometry(this, shape)
            previous?.let { drawOutline(Geometry(this, it, geo.scale), it, yaw.toDouble(), ghost) }
            drawBody(geo, shape, yaw.toDouble(), fill, edge, ring, accent)
        }
        val current by remember { derivedStateOf { ModelView.entries.minBy { v -> angleDistance(v.yaw, yaw) } } }
        SegmentedChoice(ModelView.entries, current, { it.title }, { v ->
            spin[0]?.cancel()
            spin[0] = scope.launch {
                // Кнопка — без отскока: силы не было, модель просто встаёт в ракурс.
                val target = nearestEquivalent(v.yaw, yaw)
                if (reduced) yaw = target else animate(yaw, target, animationSpec = spring(dampingRatio = 1f, stiffness = 140f)) { x, _ -> yaw = x }
            }
        }, Modifier.padding(top = 8.dp))
        NoteText("Крутите модель пальцем — после взмаха она докрутится сама.", Modifier.padding(top = 6.dp))
        if (previous != null && previousLabel != null) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                LegendLine(cs.outline, dashed = false)
                Text(" сейчас", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(16.dp))
                LegendLine(ghost, dashed = true)
                Text(" $previousLabel", style = MaterialTheme.typography.labelMedium)
            }
        }

        Spacer(Modifier.height(8.dp))
        zones.forEach { (z, v, before) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(z.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("≈ ${fmtInt(v)} см", style = MaterialTheme.typography.titleSmall)
                if (before != null) {
                    val d = v - before
                    Text(
                        if (abs(d) < 0.5) "  без изменений" else "  ${if (d > 0) "+" else "−"}${fmt1(abs(d))}",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.width(112.dp).padding(start = 4.dp),
                    )
                }
            }
        }
        Disclosure("Насколько это точно", Modifier.padding(top = 4.dp)) {
            NoteText(
                buildString {
                    append("Модель собрана по контуру тела на фото")
                    append(if (shape.hasSide) " анфас и в профиль" else " анфас")
                    append(". Это не скан глубины, как Face ID: обхваты приблизительные (±3–5 см), руки не учитываются. ")
                    if (!shape.hasSide) append("Без фото в профиль глубина тела взята по типичным пропорциям. ")
                    append("Изменения от замера к замеру видны надёжнее, если снимать в той же одежде, позе и с того же места.")
                },
            )
        }
    }
}

@Composable
private fun LegendLine(color: Color, dashed: Boolean) {
    Canvas(Modifier.width(24.dp).height(10.dp)) {
        drawLine(
            color,
            Offset(0f, size.height / 2),
            Offset(size.width, size.height / 2),
            strokeWidth = 2.dp.toPx(),
            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6f, 4f)) else null,
            cap = StrokeCap.Round,
        )
    }
}

private fun angleDistance(a: Float, b: Float): Float {
    val twoPi = (2 * PI).toFloat()
    var d = (b - a) % twoPi
    if (d < 0) d += twoPi
    // Анфас и спина, профиль слева и справа выглядят одинаково — сравниваем по модулю π.
    val half = PI.toFloat()
    d %= half
    return minOf(d, half - d)
}

private fun nearestEquivalent(target: Float, current: Float): Float {
    val half = PI.toFloat()
    val k = Math.round((current - target) / half)
    return target + k * half
}

/** Масштаб и привязка модели к холсту: рост по высоте, ось тела по центру. */
private class Geometry(scope: DrawScope, shape: BodyShape, fixedScale: Float? = null) {
    val pitch = 0.17 // смотрим чуть сверху — кольца срезов видны эллипсами
    val top: Float
    val cx: Float = scope.size.width / 2
    val scale: Float

    init {
        val pad = 12f
        val maxHalf = shape.rows.flatMap { it.parts }.maxOfOrNull { abs(it.x) + maxOf(it.width, it.depth) / 2 } ?: 30.0
        scale = fixedScale ?: minOf(
            ((scope.size.height - 2 * pad) / (shape.heightCm * cos(pitch) + maxHalf * sin(pitch))).toFloat(),
            ((scope.size.width / 2 - pad) / maxHalf).toFloat(),
        )
        top = pad
    }

    fun x(cm: Double) = cx + (cm * scale).toFloat()
    fun y(cm: Double, depth: Double = 0.0) = top + ((cm * cos(pitch) + depth * sin(pitch)) * scale).toFloat()
}

/** Цепочки срезов одной части тела (туловище, левая и правая нога) — чтобы ноги не слились в одну фигуру. */
private fun chains(shape: BodyShape): List<List<Pair<Double, ShapePart>>> {
    val out = ArrayList<MutableList<Pair<Double, ShapePart>>>()
    var open: List<MutableList<Pair<Double, ShapePart>>> = emptyList()
    var lastCount = -1
    for (row in shape.rows) {
        if (row.parts.isEmpty()) {
            lastCount = -1
            continue
        }
        val parts = row.parts.sortedBy { it.x }
        val y = row.t * shape.heightCm
        if (parts.size != lastCount) {
            val prev = open
            open = parts.map { mutableListOf<Pair<Double, ShapePart>>() }
            // Ноги начинаются от нижнего среза туловища, без щели.
            if (prev.size == 1 && parts.size == 2) {
                val (py, _) = prev[0].last()
                open.forEachIndexed { i, c -> c += py to parts[i] }
            }
            out += open
            lastCount = parts.size
        }
        parts.forEachIndexed { i, p -> open[i] += y to p }
    }
    return out.filter { it.size >= 2 }
}

private fun chainPath(g: Geometry, chain: List<Pair<Double, ShapePart>>, yaw: Double): Path {
    val path = Path()
    val left = chain.map { (y, p) -> Offset(g.x(projX(p, yaw) - BodyShape.halfExtent(p, yaw)), g.y(y)) }
    val right = chain.map { (y, p) -> Offset(g.x(projX(p, yaw) + BodyShape.halfExtent(p, yaw)), g.y(y)) }
    path.moveTo(left.first().x, left.first().y)
    left.drop(1).forEach { path.lineTo(it.x, it.y) }
    right.asReversed().forEach { path.lineTo(it.x, it.y) }
    path.close()
    return path
}

private fun projX(p: ShapePart, yaw: Double) = p.x * cos(yaw) + p.z * sin(yaw)

private fun DrawScope.drawBody(g: Geometry, shape: BodyShape, yaw: Double, fill: Color, edge: Color, ring: Color, accent: Color) {
    val chains = chains(shape)
    val strokeWidth = 1.2.dp.toPx()
    for ((index, chain) in chains.withIndex()) {
        val path = chainPath(g, chain, yaw)
        val minX = chain.minOf { (_, p) -> g.x(projX(p, yaw) - BodyShape.halfExtent(p, yaw)) }
        val maxX = chain.maxOf { (_, p) -> g.x(projX(p, yaw) + BodyShape.halfExtent(p, yaw)) }
        // Светлее к середине, темнее к краям — объём без теней и бликов.
        val shade = Brush.horizontalGradient(
            listOf(lerp(fill, edge, 0.35f), fill, lerp(fill, edge, 0.35f)),
            startX = minX,
            endX = maxX.coerceAtLeast(minX + 1f),
        )
        drawPath(path, shade)
        // Контур — только боковые края: стык туловища и ног не должен читаться как линия-шов.
        val left = chain.map { (y, p) -> Offset(g.x(projX(p, yaw) - BodyShape.halfExtent(p, yaw)), g.y(y)) }
        val right = chain.map { (y, p) -> Offset(g.x(projX(p, yaw) + BodyShape.halfExtent(p, yaw)), g.y(y)) }
        val outline = Path().apply {
            moveTo(left.first().x, left.first().y)
            left.drop(1).forEach { lineTo(it.x, it.y) }
            if (index == chains.lastIndex || chains.size == 1 || chain.last().first >= chains.maxOf { it.last().first } - 0.01) {
                lineTo(right.last().x, right.last().y) // ступни
            } else {
                moveTo(right.last().x, right.last().y)
            }
            right.asReversed().drop(1).forEach { lineTo(it.x, it.y) }
            if (index == 0) lineTo(left.first().x, left.first().y) // макушка
        }
        drawPath(outline, edge, style = Stroke(width = strokeWidth, cap = StrokeCap.Round))
    }
    // Кольца срезов: передняя половина эллипса, зоны обхватов — акцентным цветом.
    val zoneT = BodyZone.entries.associateWith { z -> (z.from + z.to) / 2 }
    shape.rows.forEachIndexed { i, row ->
        val zone = zoneT.entries.firstOrNull { abs(it.value - row.t) < 0.007 }?.key
        if (zone == null && i % 4 != 0) return@forEachIndexed
        val y = row.t * shape.heightCm
        row.parts.forEach { p -> drawRing(g, p, y, yaw, if (zone != null) accent else ring, if (zone != null) 1.6f else 1f) }
    }
}

private fun DrawScope.drawRing(g: Geometry, p: ShapePart, y: Double, yaw: Double, color: Color, width: Float) {
    val a = p.width / 2
    val b = p.depth / 2
    val path = Path()
    var started = false
    val steps = 36
    for (k in 0..steps) {
        val tau = 2 * PI * k / steps
        val dx = a * cos(tau)
        val dz = b * sin(tau)
        val facing = -dx * sin(yaw) + dz * cos(yaw) // к камере — передняя половина
        if (facing < 0) {
            started = false
            continue
        }
        val px = (p.x + dx) * cos(yaw) + (p.z + dz) * sin(yaw)
        val sx = g.x(px)
        val sy = g.y(y, facing)
        if (!started) path.moveTo(sx, sy) else path.lineTo(sx, sy)
        started = true
    }
    drawPath(path, color, style = Stroke(width = width.dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.drawOutline(g: Geometry, shape: BodyShape, yaw: Double, color: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))
    chains(shape).forEach { chain ->
        drawPath(chainPath(g, chain, yaw), color, style = Stroke(width = 1.6.dp.toPx(), pathEffect = dash))
    }
}

private fun lerp(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)
