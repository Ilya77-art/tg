package app.porcia.ui.body

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.domain.body.BodyShape
import app.porcia.domain.body.BodyZone
import app.porcia.domain.body.ShapePart
import app.porcia.domain.body.ShapeRow
import app.porcia.ui.components.Disclosure
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Готовые ракурсы: для тех, кому неудобно крутить пальцем, и для TalkBack. */
private enum class ModelView(val title: String, val yaw: Float) {
    FRONT("Анфас", 0f),
    HALF("Наискось", (PI / 4).toFloat()),
    SIDE("Профиль", (PI / 2).toFloat()),
}

/**
 * Объёмная модель по силуэтам: гладкая поверхность со светом и тенью, поворачивается пальцем.
 * При появлении модель проявляется сверху вниз и делает оборот; «Было → стало» плавно перетекает
 * из прошлого замера в нынешний. Ниже — обхваты зон: нажатие подсвечивает зону на модели.
 * Это реконструкция по двум фото, а не скан глубины.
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

    // Появление: проявление сверху вниз и оборот с замедлением — один раз, не при каждом возврате к экрану.
    var played by rememberSaveable { mutableStateOf(reduced) }
    val reveal = remember { Animatable(if (played) 1f else 0f) }
    val morph = remember { Animatable(1f) }
    var zone by remember { mutableStateOf<BodyZone?>(null) }
    val mesh = remember(shape) { BodyMesh.of(shape) }
    val ghost = remember(previous) { previous?.let { BodyMesh.of(it) } }
    val buffers = remember { MeshBuffers() }
    LaunchedEffect(Unit) {
        if (played) return@LaunchedEffect
        played = true
        launch { reveal.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
        spinning = true
        spin[0] = launch {
            try {
                val end = yaw
                animate(end - 2 * PI.toFloat(), end, animationSpec = tween(2800, easing = SpinEase)) { v, _ -> yaw = v }
            } finally {
                spinning = false
            }
        }
    }

    SectionCard(modifier = modifier, title = title, icon = Icons.Outlined.ViewInAr, hue = LocalHues.current.sage) {
        val cs = MaterialTheme.colorScheme
        val hues = LocalHues.current
        val palette = ModelPalette.of(hues.clay, cs.surface, cs.outline)
        val accent = cs.primary
        val ghostColor = hues.berry.accent
        val scanColor = hues.sage.accent
        Box {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .semantics { contentDescription = description }
                    .onSizeChanged { width = it.width.coerceAtLeast(1).toFloat() }
                    .draggable(
                        drag,
                        Orientation.Horizontal,
                        // Сразу ловим касание, только пока модель крутится; в покое вертикальный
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
                // Состояния читаются здесь, при рисовании: поворот и анимации перерисовывают холст без перекомпоновки.
                val k = morph.value
                val shown = if (k < 1f && previous != null) BodyMesh.of(BodyMesh.lerp(previous, shape, k)) else mesh
                val geo = Geometry(this, shape, reach = maxOf(mesh.reach, shown.reach))
                val r = reveal.value
                val y = yaw.toDouble()
                drawFloorShadow(geo, shape, palette.shadow)
                val revealY = geo.top + (size.height - geo.top) * r * 1.02f
                clipRect(bottom = revealY) {
                    drawMesh(geo, shown, y, palette, buffers)
                    drawSilhouette(geo, shown, y, palette.edge)
                    drawZones(geo, shown, shape.heightCm, y, accent, zone)
                    if (ghost != null && previous != null && k >= 1f) drawGhost(Geometry(this, previous, geo.scale), ghost, y, ghostColor)
                }
                if (r < 1f) drawScanLine(revealY, scanColor, r)
            }
            if (morph.isRunning && previousLabel != null) {
                Text(
                    if (morph.value < 0.5f) previousLabel else "сейчас",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                )
            }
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
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LegendLine(cs.outline, dashed = false)
                Text(" сейчас", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(16.dp))
                LegendLine(ghostColor, dashed = true)
                Text(" $previousLabel", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        scope.launch {
                            if (reduced) return@launch
                            morph.snapTo(0f)
                            delay(350)
                            morph.animateTo(1f, tween(1900, easing = FastOutSlowInEasing))
                        }
                    },
                    enabled = !reduced,
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Было → стало")
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        zones.forEach { (z, v, before) ->
            val selected = zone == z
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(if (selected) accent.copy(alpha = 0.10f) else Color.Transparent)
                    .clickable(onClickLabel = "Показать на модели") { zone = if (selected) null else z }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
        NoteText("Нажмите на зону — она подсветится на модели.", Modifier.padding(top = 4.dp, start = 6.dp))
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

/** Оборот при появлении: быстро разгоняется и долго, мягко тормозит до нужного ракурса. */
private val SpinEase = CubicBezierEasing(0.2f, 0.55f, 0.1f, 1f)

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
private class Geometry(scope: DrawScope, shape: BodyShape, fixedScale: Float? = null, reach: Double = 0.0) {
    val pitch = 0.17 // смотрим чуть сверху — кольца срезов видны эллипсами
    val top: Float
    val cx: Float = scope.size.width / 2
    val scale: Float

    init {
        val pad = 12f
        val body = shape.rows.flatMap { it.parts }.maxOfOrNull { abs(it.x) + maxOf(it.width, it.depth) / 2 } ?: 30.0
        // Руки шире туловища: модель при повороте не должна вылезать за края.
        val maxHalf = maxOf(body, reach)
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

/** Срез сетки: высота y и центр (cx, cz), полуоси a, b (см) и их изменение по высоте — для нормалей. */
private class Ring(val y: Double, val cx: Double, val cz: Double, val a: Double, val b: Double) {
    var da = 0.0
    var db = 0.0
}

private enum class MeshPart { TORSO, LEG, ARM }

/**
 * Поверхность для рисования: цепочки срезов (туловище с головой, ноги, руки), сглаженные по высоте,
 * чтобы ступеньки между срезами фото не читались как «стопка блинов»; макушка закрыта куполом.
 * Замеры считаются по исходной форме, сглаживание — только для глаз.
 *
 * Рук на снимках замера нет (их отводят от туловища, и в силуэт они не входят), поэтому руки строятся
 * по пропорциям: длина от плеча до кончиков пальцев ≈ 0,44 роста, локоть на 0,19, запястье на 0,33;
 * толщина — от ширины плеч на снимке. Руки опущены и отведены ровно настолько, чтобы не касаться
 * бёдер этой фигуры.
 */
private class BodyMesh(
    val chains: List<List<Ring>>,
    val parts: List<MeshPart>,
    private val roots: List<Int>,
    /** Сторона руки: −1 — левая на экране анфас, +1 — правая; у остальных 0. */
    val sides: List<Int>,
) {
    val seatBottom = chains.firstOrNull()?.lastOrNull()?.y ?: Double.NEGATIVE_INFINITY

    /** Как далеко от оси вращения заходит поверхность, см. */
    val reach: Double = chains.flatten().maxOfOrNull { hypot(it.cx, it.cz) + maxOf(it.a, it.b) } ?: 0.0

    /** Сколько первых срезов цепочки спрятано внутри тела (верх ног в тазу, плечо руки) — их не обводим. */
    fun hidden(chain: Int): Int = when (parts[chain]) {
        MeshPart.TORSO -> 0
        MeshPart.ARM -> roots[chain]
        MeshPart.LEG -> chains[chain].indexOfFirst { it.y >= seatBottom }.let { if (it < 0) chains[chain].size else it }
    }

    companion object {
        fun of(shape: BodyShape): BodyMesh {
            val body = chains(shape).mapIndexed { index, chain ->
                var rings = smooth(chain.map { (y, p) -> Ring(y, p.x, p.z, p.width / 2, p.depth / 2) })
                rings = if (index == 0) seat(dome(rings)) else rooted(rings)
                rings
            }
            val arms = body.firstOrNull()?.let { torso -> listOf(-1, 1).mapNotNull { arm(torso, body.drop(1), shape.heightCm, it) } }.orEmpty()
            val chains = body + arms.map { it.first }
            chains.forEach(::slopes)
            val parts = body.indices.map { if (it == 0) MeshPart.TORSO else MeshPart.LEG } + arms.map { MeshPart.ARM }
            val roots = body.map { 0 } + arms.map { it.second }
            val sides = body.map { 0 } + listOf(-1, 1).take(arms.size)
            return BodyMesh(chains, parts, roots, sides)
        }

        /** Срез цепочки на высоте [y] (линейно между соседними), null — цепочка эту высоту не проходит. */
        private fun at(chain: List<Ring>, y: Double): Ring? {
            val i = chain.indexOfFirst { it.y >= y }
            if (i < 0) return null
            if (i == 0) return if (chain[0].y - y < 1e-6) chain[0] else null
            val p = chain[i - 1]
            val n = chain[i]
            val t = ((y - p.y) / (n.y - p.y).coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
            return Ring(y, p.cx + (n.cx - p.cx) * t, p.cz + (n.cz - p.cz) * t, p.a + (n.a - p.a) * t, p.b + (n.b - p.b) * t)
        }

        // Толщина руки по длине (доля толщины плеча): плечо, локоть, предплечье, запястье.
        private val ARM_T = doubleArrayOf(0.0, 0.1, 0.25, 0.42, 0.5, 0.64, 0.755)
        private val ARM_A = doubleArrayOf(1.0, 0.97, 0.86, 0.72, 0.76, 0.6, 0.42)
        private val ARM_B = doubleArrayOf(1.05, 1.0, 0.9, 0.76, 0.8, 0.66, 0.56)

        /**
         * Рука со стороны [side] (−1 — левая на экране, +1 — правая): срезы от плеча до кончиков пальцев
         * и сколько первых срезов спрятано в плече.
         */
        private fun arm(torso: List<Ring>, legs: List<List<Ring>>, heightCm: Double, side: Int): Pair<List<Ring>, Int>? {
            val k = heightCm / 175.0
            // Угол плеча — где туловище под шеей почти достигло своей ширины плеч.
            val band = torso.filter { it.y in 0.12 * heightCm..0.3 * heightCm }
            val widest = band.maxOfOrNull { it.a } ?: return null
            val corner = band.first { it.a >= 0.92 * widest }.y
            val r0 = (widest * 0.3).coerceIn(3.6 * k, 7.5 * k)
            val shoulderY = corner + 0.6 * r0
            val s = at(torso, shoulderY) ?: return null
            val r = r0
            val len = 0.44 * heightCm - 0.6 * r0
            // Внешний край руки — по краю плеча на снимке, сама рука чуть внутри туловища.
            val sx = side * (s.a - r).coerceAtLeast(r)
            // Насколько широко тело на высоте y с этой стороны (туловище и нога).
            fun body(y: Double): Double = (listOf(torso) + legs).mapNotNull { at(it, y) }.maxOfOrNull { side * it.cx + it.a } ?: 0.0
            val handHalf = 4.2 * k
            val handThick = 1.6 * k
            fun halfWidth(t: Double): Double = when {
                t <= ARM_T.last() -> r * interp(ARM_T, ARM_A, t)
                else -> handThick
            }
            // Кисть и предплечье не должны входить в бедро: отводим руку ровно настолько, насколько нужно.
            var reachX = 0.03 * len
            // Выше локтя рука прилегает к груди — проверяем от локтя вниз.
            var t = 0.4
            while (t <= 1.0001) {
                val need = body(shoulderY + t * len) + 0.6 * k + halfWidth(t) - side * sx
                reachX = maxOf(reachX, need / t)
                t += 0.05
            }
            reachX = reachX.coerceAtMost(0.5 * len)
            val tilt = cos(atan2(reachX, len))
            val cz0 = s.cz - 0.05 * s.b
            fun center(t: Double) = sx + side * reachX * t
            fun depth(t: Double) = cz0 + 0.03 * len * t
            val rings = ArrayList<Ring>()
            // Скруглённый верх плеча — внутри туловища, виден только при повороте.
            for (u in listOf(0.995, 0.96, 0.86, 0.68, 0.4)) {
                val q = sqrt(1 - u * u)
                rings += Ring(shoulderY - r * u, sx, cz0, r * q / tilt, r * 1.05 * q)
            }
            val roots = rings.size
            for (i in ARM_T.indices) {
                val tt = ARM_T[i]
                rings += Ring(shoulderY + tt * len, center(tt), depth(tt), r * ARM_A[i] / tilt, r * ARM_B[i])
            }
            // Кисть ладонью к бедру: узкая по ширине, широкая спереди назад; пальцы сходятся к кончикам.
            val wristB = r * ARM_B.last()
            val hand = listOf(
                Triple(0.8, handThick * 1.05, maxOf(wristB, handHalf * 0.9)),
                Triple(0.87, handThick, handHalf),
                Triple(0.93, handThick * 0.85, handHalf * 0.85),
                Triple(0.975, handThick * 0.65, handHalf * 0.62),
                Triple(1.0, handThick * 0.25, handHalf * 0.25),
            )
            for ((tt, a, b) in hand) rings += Ring(shoulderY + tt * len, center(tt), depth(tt) + 0.6 * k, a / tilt, b)
            return rings to roots
        }

        private fun interp(xs: DoubleArray, ys: DoubleArray, x: Double): Double {
            if (x <= xs.first()) return ys.first()
            for (i in 1 until xs.size) {
                if (x <= xs[i]) {
                    val t = (x - xs[i - 1]) / (xs[i] - xs[i - 1])
                    return ys[i - 1] + (ys[i] - ys[i - 1]) * t
                }
            }
            return ys.last()
        }

        /** Промежуточная форма между замерами: срезы с одинаковой высотой смешиваются, остальные берутся из [b]. */
        fun lerp(a: BodyShape, b: BodyShape, t: Float): BodyShape {
            if (a.rows.size != b.rows.size) return b
            val k = t.toDouble()
            fun mix(x: Double, y: Double) = x + (y - x) * k
            val rows = a.rows.zip(b.rows).map { (ra, rb) ->
                if (ra.parts.size != rb.parts.size || abs(ra.t - rb.t) > 1e-6) {
                    rb
                } else {
                    ShapeRow(rb.t, ra.parts.zip(rb.parts).map { (pa, pb) -> ShapePart(mix(pa.x, pb.x), mix(pa.z, pb.z), mix(pa.width, pb.width), mix(pa.depth, pb.depth)) })
                }
            }
            return BodyShape(mix(a.heightCm, b.heightCm), b.hasSide, rows)
        }

        private val KERNEL = doubleArrayOf(1.0, 2.0, 3.0, 2.0, 1.0)

        private fun smooth(rings: List<Ring>): List<Ring> {
            if (rings.size < 5) return rings
            return rings.mapIndexed { i, r ->
                if (i == 0 || i == rings.lastIndex) return@mapIndexed r
                var w = 0.0
                var cx = 0.0
                var cz = 0.0
                var a = 0.0
                var b = 0.0
                for (j in -2..2) {
                    val q = rings.getOrNull(i + j) ?: continue
                    val k = KERNEL[j + 2]
                    w += k
                    cx += q.cx * k
                    cz += q.cz * k
                    a += q.a * k
                    b += q.b * k
                }
                Ring(r.y, cx / w, cz / w, a / w, b / w)
            }
        }

        /** Купол над верхним срезом головы — иначе макушка срезана плоско. */
        private fun dome(rings: List<Ring>): List<Ring> {
            val top = rings.firstOrNull() ?: return rings
            val h = minOf(minOf(top.a, top.b) * 0.9, top.y + 0.5)
            if (h <= 0.1) return rings
            val cap = listOf(1.0, 0.92, 0.75, 0.5).map { s ->
                val k = sqrt(1 - s * s)
                Ring(top.y - h * s, top.cx, top.cz, top.a * k, top.b * k)
            }
            return cap + rings
        }

        /**
         * Низ таза — скруглённый, а не срезанный плоско: туловище мягко сходится к ногам,
         * а верх ног (они рисуются раньше) прячется под ним.
         */
        private fun seat(rings: List<Ring>): List<Ring> {
            val last = rings.lastOrNull() ?: return rings
            val h = minOf(last.a, last.b) * 0.5
            if (h <= 0.1) return rings
            return rings + listOf(0.35, 0.62, 0.82).map { s ->
                val k = sqrt(1 - s * s)
                Ring(last.y + h * s, last.cx, last.cz, last.a * k, last.b * (0.35 + 0.65 * k))
            }
        }

        /** Ноги уходят на несколько сантиметров внутрь таза — иначе на стыке с туловищем просвечивает фон. */
        private fun rooted(rings: List<Ring>): List<Ring> {
            val top = rings.firstOrNull() ?: return rings
            return ROOT.map { up -> Ring(top.y - up, top.cx, top.cz, top.a * 0.96, top.b * 0.96) } + rings
        }

        private val ROOT = listOf(7.0, 3.5)

        private fun slopes(rings: List<Ring>) {
            for (i in rings.indices) {
                val p = rings[maxOf(0, i - 1)]
                val n = rings[minOf(rings.lastIndex, i + 1)]
                val dy = n.y - p.y
                if (dy > 1e-6) {
                    rings[i].da = (n.a - p.a) / dy
                    rings[i].db = (n.b - p.b) / dy
                }
            }
        }
    }
}

/** Цвета модели: свет и тень одного тона, блик, отсвет по краю, контур и тень на полу. */
private class ModelPalette(
    val deep: Int,
    val base: Int,
    val light: Int,
    val rim: Int,
    val edge: Color,
    val shadow: Color,
) {
    companion object {
        fun of(hue: Hue, surface: Color, outline: Color): ModelPalette {
            val dark = surface.luminance() < 0.4f
            val base = if (dark) lerp(hue.container, hue.accent, 0.55f) else lerp(hue.container, hue.accent, 0.18f)
            return ModelPalette(
                deep = lerp(base, if (dark) surface else hue.content, if (dark) 0.6f else 0.5f).toArgb(),
                base = base.toArgb(),
                light = lerp(base, Color.White, if (dark) 0.3f else 0.45f).toArgb(),
                rim = lerp(base, hue.accent, 0.6f).toArgb(),
                edge = lerp(hue.accent, outline, 0.4f).copy(alpha = 0.55f),
                shadow = Color.Black.copy(alpha = if (dark) 0.35f else 0.14f),
            )
        }
    }
}

/** Массивы для рисования сетки: переиспользуются между кадрами, чтобы поворот не нагружал сборщик мусора. */
private class MeshBuffers {
    var pos = FloatArray(0)
    var depth = FloatArray(0)
    var facing = FloatArray(0)
    var colors = IntArray(0)
    var keys = LongArray(0)
    var indices = ShortArray(0)
    val paint = android.graphics.Paint()

    fun ensure(vertices: Int, quads: Int) {
        if (pos.size < vertices * 2) {
            pos = FloatArray(vertices * 2)
            depth = FloatArray(vertices)
            facing = FloatArray(vertices)
            colors = IntArray(vertices)
        }
        if (keys.size < quads) {
            keys = LongArray(quads)
            indices = ShortArray(quads * 6)
        }
    }
}

private const val SEGMENTS = 40
private val COS = DoubleArray(SEGMENTS) { cos(2 * PI * it / SEGMENTS) }
private val SIN = DoubleArray(SEGMENTS) { sin(2 * PI * it / SEGMENTS) }

/**
 * Поверхность тела треугольниками с цветом в каждой вершине: свет падает сверху слева спереди и не
 * поворачивается вместе с моделью, поэтому при вращении тени ползут по телу, как у настоящего предмета.
 * Невидимые грани отброшены, остальные нарисованы от дальних к ближним — ноги правильно заслоняют друг друга.
 */
private fun DrawScope.drawMesh(g: Geometry, mesh: BodyMesh, yaw: Double, pal: ModelPalette, buf: MeshBuffers) {
    val vertices = mesh.chains.sumOf { it.size } * SEGMENTS
    val quads = mesh.chains.sumOf { maxOf(0, it.size - 1) } * SEGMENTS
    if (vertices == 0 || vertices > Short.MAX_VALUE) return
    buf.ensure(vertices, quads)
    val cy = cos(yaw)
    val sy = sin(yaw)
    val sp = sin(g.pitch)
    val cp = cos(g.pitch)
    // Свет и направление на зрителя — в координатах экрана (x вправо, y вниз, z к зрителю).
    val lx = -0.62
    val ly = -0.55
    val lz = 0.56
    val ll = sqrt(lx * lx + ly * ly + lz * lz)
    val (Lx, Ly, Lz) = Triple(lx / ll, ly / ll, lz / ll)
    var hx = Lx
    var hy = Ly - sp
    var hz = Lz + cp
    val hl = sqrt(hx * hx + hy * hy + hz * hz)
    hx /= hl
    hy /= hl
    hz /= hl

    var v = 0
    for (chain in mesh.chains) {
        for (r in chain) {
            for (k in 0 until SEGMENTS) {
                val c = COS[k]
                val s = SIN[k]
                val x = r.cx + r.a * c
                val z = r.cz + r.b * s
                val xr = x * cy + z * sy
                val zr = -x * sy + z * cy
                buf.pos[v * 2] = g.x(xr)
                buf.pos[v * 2 + 1] = g.y(r.y, zr)
                buf.depth[v] = zr.toFloat()
                // Нормаль к поверхности эллипса, наклонённая по тому, как срез меняется с высотой.
                var nx = r.b * c
                var ny = -(r.da * r.b * c * c + r.a * r.db * s * s)
                var nz = r.a * s
                val nl = sqrt(nx * nx + ny * ny + nz * nz)
                if (nl < 1e-9) {
                    nx = 0.0; ny = -1.0; nz = 0.0
                } else {
                    nx /= nl; ny /= nl; nz /= nl
                }
                val rx = nx * cy + nz * sy
                val rz = -nx * sy + nz * cy
                val face = -ny * sp + rz * cp
                buf.facing[v] = face.toFloat()
                val d = rx * Lx + ny * Ly + rz * Lz
                val half = d * 0.5 + 0.5
                val light = (half * half).toFloat()
                val spec = Math.pow(maxOf(0.0, rx * hx + ny * hy + rz * hz), 28.0).toFloat() * 0.22f
                val rim = Math.pow(1 - maxOf(0.0, face).coerceAtMost(1.0), 3.0).toFloat() * 0.38f
                buf.colors[v] = shade(pal, light, spec, rim)
                v++
            }
        }
    }

    var q = 0
    var base = 0
    for ((index, chain) in mesh.chains.withIndex()) {
        // Ноги рисуем раньше туловища: туловище выше и закрывает их верх, а между собой ноги сортируются по глубине.
        // Руки выше таза сортируются вместе с туловищем, кисти ниже — вместе с ногами.
        val part = mesh.parts[index]
        for (i in 0 until chain.size - 1) {
            val group = when (part) {
                MeshPart.TORSO -> 1L shl 34
                MeshPart.LEG -> 0L
                MeshPart.ARM -> if ((chain[i].y + chain[i + 1].y) / 2 < mesh.seatBottom) 1L shl 34 else 0L
            }
            for (k in 0 until SEGMENTS) {
                val a = base + i * SEGMENTS + k
                val b = base + i * SEGMENTS + (k + 1) % SEGMENTS
                val c = a + SEGMENTS
                val d = b + SEGMENTS
                val face = buf.facing[a] + buf.facing[b] + buf.facing[c] + buf.facing[d]
                if (face < -0.08f) continue
                val depth = (buf.depth[a] + buf.depth[b] + buf.depth[c] + buf.depth[d]) / 4
                // Ключ сортировки: глубина в старших битах, номер четырёхугольника — в младших.
                val key = ((depth * 256).toLong() + (1L shl 30) + group) shl 24
                buf.keys[q++] = key or (a.toLong() and 0xFFFFFF)
            }
        }
        base += chain.size * SEGMENTS
    }
    java.util.Arrays.sort(buf.keys, 0, q)
    var n = 0
    for (j in 0 until q) {
        val a = (buf.keys[j] and 0xFFFFFF).toInt()
        val k = a % SEGMENTS
        val b = a - k + (k + 1) % SEGMENTS
        val c = a + SEGMENTS
        val d = b + SEGMENTS
        buf.indices[n++] = a.toShort()
        buf.indices[n++] = c.toShort()
        buf.indices[n++] = d.toShort()
        buf.indices[n++] = a.toShort()
        buf.indices[n++] = d.toShort()
        buf.indices[n++] = b.toShort()
    }
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLES,
            vertices * 2, buf.pos, 0,
            null, 0,
            buf.colors, 0,
            buf.indices, 0, n,
            buf.paint,
        )
    }
}

/** Цвет вершины: от тени через основной тон к свету, плюс блик и отсвет по краю. */
private fun shade(p: ModelPalette, light: Float, spec: Float, rim: Float): Int {
    val t = light.coerceIn(0f, 1f)
    var c = if (t < 0.5f) mixArgb(p.deep, p.base, t / 0.5f) else mixArgb(p.base, p.light, (t - 0.5f) / 0.5f)
    if (rim > 0f) c = mixArgb(c, p.rim, rim)
    if (spec > 0f) c = mixArgb(c, 0xFFFFFFFF.toInt(), spec)
    return c
}

private fun mixArgb(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int): Int {
        val x = (a ushr shift) and 0xFF
        val y = (b ushr shift) and 0xFF
        return (x + ((y - x) * t).toInt()).coerceIn(0, 255)
    }
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** Левый и правый край каждой цепочки в проекции — контур поверх сетки сглаживает её ступенчатый край. */
private fun silhouette(g: Geometry, chain: List<Ring>, yaw: Double): Pair<List<Offset>, List<Offset>> {
    val cy = cos(yaw)
    val sy = sin(yaw)
    val left = ArrayList<Offset>(chain.size)
    val right = ArrayList<Offset>(chain.size)
    for (r in chain) {
        val px = r.cx * cy + r.cz * sy
        val pz = -r.cx * sy + r.cz * cy
        val ha = r.a * cy
        val hb = r.b * sy
        val half = sqrt(ha * ha + hb * hb)
        val yy = g.y(r.y, pz)
        left += Offset(g.x(px - half), yy)
        right += Offset(g.x(px + half), yy)
    }
    return left to right
}

/**
 * Края цепочки, которые видны: у рук — только внешний (внутренний уходит за туловище), и только пока
 * модель повёрнута к нам скорее лицом или спиной, чем боком.
 */
private fun visibleEdges(g: Geometry, mesh: BodyMesh, i: Int, yaw: Double): List<List<Offset>> {
    val chain = mesh.chains[i].drop(mesh.hidden(i))
    if (chain.size < 2) return emptyList()
    val (left, right) = silhouette(g, chain, yaw)
    if (mesh.parts[i] != MeshPart.ARM) return listOf(left, right)
    val c = cos(yaw)
    if (abs(c) < 0.5) return emptyList()
    return listOf(if (mesh.sides[i] * c > 0) right else left)
}

private fun DrawScope.drawSilhouette(g: Geometry, mesh: BodyMesh, yaw: Double, color: Color) {
    val stroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    mesh.chains.indices.forEach { i ->
        visibleEdges(g, mesh, i, yaw).forEach { side ->
            val path = Path().apply {
                moveTo(side.first().x, side.first().y)
                side.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, color, style = stroke)
        }
    }
}

/** Прошлый замер — пунктирный контур поверх. */
private fun DrawScope.drawGhost(g: Geometry, mesh: BodyMesh, yaw: Double, color: Color) {
    val stroke = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    // Руки не измеряются — их прошлого контура не рисуем.
    mesh.chains.indices.filter { mesh.parts[it] != MeshPart.ARM }.forEach { i ->
        visibleEdges(g, mesh, i, yaw).forEach { side ->
            val path = Path().apply {
                moveTo(side.first().x, side.first().y)
                side.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, color.copy(alpha = 0.8f), style = stroke)
        }
    }
}

/**
 * Кольца зон обхватов — передняя половина эллипса чуть снаружи поверхности. Выбранная зона толще и ярче,
 * остальные приглушены.
 */
private fun DrawScope.drawZones(g: Geometry, mesh: BodyMesh, heightCm: Double, yaw: Double, accent: Color, selected: BodyZone?) {
    val cy = cos(yaw)
    val sy = sin(yaw)
    BodyZone.entries.forEach { zone ->
        val y = (zone.from + zone.to) / 2 * heightCm
        val want = if (zone == BodyZone.THIGH) MeshPart.LEG else MeshPart.TORSO
        val chains = mesh.chains.filterIndexed { i, _ -> mesh.parts[i] == want }
        val on = selected == zone
        val color = when {
            selected == null -> accent.copy(alpha = 0.85f)
            on -> accent
            else -> accent.copy(alpha = 0.25f)
        }
        val width = (if (on) 3f else 1.6f).dp.toPx()
        chains.forEach { chain ->
            val r = chain.minByOrNull { abs(it.y - y) }?.takeIf { abs(it.y - y) < 4 } ?: return@forEach
            val pz = -r.cx * sy + r.cz * cy
            val path = Path()
            var started = false
            for (k in 0..72) {
                val tau = 2 * PI * k / 72
                val x = r.cx + r.a * 1.02 * cos(tau)
                val z = r.cz + r.b * 1.02 * sin(tau)
                val xr = x * cy + z * sy
                val zr = -x * sy + z * cy
                if (zr < pz) {
                    started = false
                    continue
                }
                val sx = g.x(xr)
                val syy = g.y(r.y, zr)
                if (!started) path.moveTo(sx, syy) else path.lineTo(sx, syy)
                started = true
            }
            drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round))
        }
    }
}

/** Мягкая тень на полу под ступнями. */
private fun DrawScope.drawFloorShadow(g: Geometry, shape: BodyShape, color: Color) {
    val cx = g.cx
    val cy = g.y(shape.heightCm)
    val rx = 26f * g.scale
    val ry = rx * 0.22f
    drawOval(
        Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = Offset(cx, cy), radius = rx),
        topLeft = Offset(cx - rx, cy - ry),
        size = androidx.compose.ui.geometry.Size(rx * 2, ry * 2),
    )
}

/** Линия сканера на границе проявления: светлая полоса и мягкое свечение над ней. */
private fun DrawScope.drawScanLine(y: Float, color: Color, progress: Float) {
    val fade = (1f - progress).coerceIn(0f, 1f).let { if (progress < 0.08f) progress / 0.08f else it.coerceAtMost(1f) }
    val glow = 28.dp.toPx()
    drawRect(
        Brush.verticalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = 0.16f * fade)), startY = y - glow, endY = y),
        topLeft = Offset(0f, y - glow),
        size = androidx.compose.ui.geometry.Size(size.width, glow),
    )
    drawLine(
        Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = 0.9f * fade), color.copy(alpha = 0f))),
        Offset(size.width * 0.08f, y),
        Offset(size.width * 0.92f, y),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

private fun lerp(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)
