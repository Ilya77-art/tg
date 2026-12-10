package app.porcia.ui.diary

import app.porcia.ui.theme.PorciaMotion
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import app.porcia.R
import app.porcia.domain.NutritionPlan
import app.porcia.domain.food.Spread
import app.porcia.ui.fmtApprox
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.AnimatedNumber
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.LocalDataColors
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Одна дуга сводки: сколько съедено из нормы. */
internal class DayArc(
    val name: String,
    val eaten: Double,
    val target: Int,
    /** «ккал» или «г». */
    val unit: String,
    val color: Color,
    val stroke: Dp,
) {
    /** Доля нормы для заливки: перебор заливает дугу целиком, о нём говорит подпись. */
    val fraction: Float get() = if (target > 0) (eaten / target).toFloat().coerceIn(0f, 1f) else 0f
    val percent: Int get() = if (target > 0) (eaten / target * 100).roundToInt() else 0
    /**
     * Заметный перебор — больше нормы на 10% и хотя бы на 3 г (или 50 ккал). Грамм-другой сверху — это
     * не повод для тревоги: такие дни показываются спокойно, процентом, как обычный.
     */
    val overBy: Double? get() = overBy(eaten, target.toDouble(), if (unit == "г") 3.0 else 50.0)

    /** «+12 г сверх» — на конце дуги и в подписи под ней. Без восклицаний и без красного. */
    val overText: String? get() = overBy?.let { "+${fmtInt(it)}" + (if (unit == "г") " г" else "") + " сверх" }
}

/** Сколько сверх нормы, если перебор заметный: больше чем на 10% и не меньше [floor]. Иначе null. */
internal fun overBy(eaten: Double, target: Double, floor: Double): Double? =
    (eaten - target).takeIf { target > 0 && it > target * 0.1 && it >= floor }

internal fun dayArcs(ui: DiaryUi, plan: NutritionPlan, kcal: Color, protein: Color, fat: Color, carbs: Color) = listOf(
    DayArc("Калории", ui.kcal, plan.targetKcal, "ккал", kcal, KcalStroke),
    DayArc("Белки", ui.protein, plan.proteinG, "г", protein, MacroStroke),
    DayArc("Жиры", ui.fat, plan.fatG, "г", fat, MacroStroke),
    DayArc("Углеводы", ui.carbs, plan.carbsG, "г", carbs, MacroStroke),
)

private val KcalStroke = 22.dp
private val MacroStroke = 20.dp
private val ArcGap = 6.dp
private val SideRoom = 18.dp
private val TopRoom = 10.dp

/** Дуги открыты книзу: от «7 часов» через верх до «5 часов». Углы — по часовой от «3 часов». */
private const val START = 148f
private const val SWEEP = 244f

/** Крупные числа главного экрана — плотный гротеск, как в макете. */
internal val HeroNumber = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Bold, fontSize = 46.sp, lineHeight = 50.sp, letterSpacing = (-0.02).em, fontFeatureSettings = "tnum")
internal val HeroUnit = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 24.sp, fontFeatureSettings = "tnum")
internal val LegendNumber = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.01).em, fontFeatureSettings = "tnum")

/**
 * Сводка дня: четыре дуги, вложенные друг в друга, — калории снаружи, затем белки, жиры, углеводы.
 * Подпись идёт прямо по дуге («Белки • 78 / 107 г»), процент — на конце заливки, заметный перебор — «+12 г сверх».
 * В центре — полупрозрачная плашка «сколько осталось», под ней — цель и съеденное.
 */
@Composable
internal fun DayArcs(ui: DiaryUi, plan: NutritionPlan, modifier: Modifier = Modifier) {
    val data = LocalDataColors.current
    val arcs = dayArcs(ui, plan, data.kcal, data.protein, data.fat, data.carbs)
    val remaining = plan.targetKcal - ui.kcal
    // Есть записи по фото или по среднему рецепту — съеденное показываем вилкой, а остаток — «≈».
    val range = remember(ui.entries) { Spread.range(ui.entries.map { it.kcal to it.spread }) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val g = ArcGeometry(maxWidth)
        Box(
            Modifier
                .fillMaxWidth()
                .height(g.height)
                .clearAndSetSemantics {
                    contentDescription = buildString {
                        append(if (remaining < 0) "Сверх цели ${fmtInt(-remaining)} ккал" else "Осталось ${fmtInt(remaining)} ккал")
                        append(". Цель ${fmtInt(plan.targetKcal)}, съедено ")
                        append(range?.let { "примерно от ${fmtInt(it.first)} до ${fmtInt(it.last)}" } ?: fmtInt(ui.kcal))
                        arcs.drop(1).forEach { a ->
                            append(". ${a.name}: ${fmtInt(a.eaten)} из ${fmtInt(a.target)} г")
                            a.overBy?.let { append(", на ${fmtInt(it)} больше") }
                        }
                    }
                },
        ) {
            ArcsCanvas(arcs, g, ui.day)
            RemainingCard(
                remaining,
                plan.targetKcal,
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = g.cardTop)
                    .width(g.cardWidth)
                    .height(CardHeight),
                approx = range != null,
            )
            Text(
                "цель ${fmtInt(plan.targetKcal)} · съедено " + (range?.let { "${fmtInt(it.first)}–${fmtInt(it.last)}" } ?: fmtInt(ui.kcal)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = g.cardTop + CardHeight + 8.dp),
            )
        }
    }
}

private val CardHeight = 82.dp

/** Размеры дуг под ширину экрана. */
private class ArcGeometry(width: Dp) {
    val outer: Dp = width / 2 - SideRoom - KcalStroke / 2
    val radii: List<Dp> = run {
        val r1 = outer - KcalStroke / 2 - ArcGap - MacroStroke / 2
        val r2 = r1 - MacroStroke - ArcGap
        val r3 = r2 - MacroStroke - ArcGap
        listOf(outer, r1, r2, r3)
    }
    val centerY: Dp = TopRoom + KcalStroke / 2 + outer
    val cardWidth: Dp = (radii[3] + 2.dp) * 2
    val cardTop: Dp = centerY - 10.dp
    private val arcsBottom: Dp = centerY + outer * sin(Math.toRadians(180.0 - START)).toFloat() + KcalStroke / 2 + 6.dp
    val height: Dp = maxOf(arcsBottom, cardTop + CardHeight + 8.dp + 22.dp)
}

@Composable
private fun ArcsCanvas(arcs: List<DayArc>, g: ArcGeometry, day: java.time.LocalDate) {
    val cs = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val dark = cs.background.luminance() < 0.4f
    val reduced = LocalReducedMotion.current
    val context = LocalContext.current
    val strong = remember { ResourcesCompat.getFont(context, R.font.golos_semibold) ?: Typeface.DEFAULT_BOLD }
    val faint = remember { ResourcesCompat.getFont(context, R.font.golos_medium) ?: Typeface.DEFAULT }
    // Каждая дуга доезжает до значения своей пружиной; разная жёсткость — естественная лесенка.
    val shown = arcs.mapIndexed { i, a ->
        val anim = remember { Animatable(if (reduced) a.fraction else 0f) }
        LaunchedEffect(a.fraction, reduced) {
            if (reduced) anim.snapTo(a.fraction) else anim.animateTo(a.fraction, spring(dampingRatio = 0.9f, stiffness = 42f - i * 6f))
        }
        anim
    }
    // Норма набрана прямо сейчас (не при листании дней): по дуге пробегает блик и телефон отвечает
    // мягким «тук» — как замкнутое кольцо на часах.
    val glints = remember { List(arcs.size) { Animatable(0f) } }
    val closed = arcs.map { it.target > 0 && it.fraction >= 0.999f }
    val seen = remember { arrayOfNulls<Pair<java.time.LocalDate, List<Boolean>>>(1) }
    LaunchedEffect(day, closed) {
        val before = seen[0]
        seen[0] = day to closed
        if (reduced || before == null || before.first != day) return@LaunchedEffect
        val newly = closed.indices.filter { closed[it] && !before.second[it] }
        if (newly.isEmpty()) return@LaunchedEffect
        delay(700)
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        newly.forEachIndexed { k, i ->
            launch {
                delay(k * 180L)
                glints[i].snapTo(0f)
                glints[i].animateTo(1f, tween(PorciaMotion.XLONG + 250, easing = LinearOutSlowInEasing))
                glints[i].snapTo(0f)
            }
        }
    }
    // Добавили еду — дуга «наливается»: по её концу пробегает волна, как по жидкости в сосуде,
    // и конец на миг набухает каплей. Перебор калорий — один глухой удар вместо тревоги.
    val porcia = app.porcia.ui.theme.rememberPorciaHaptics()
    val waves = remember { List(arcs.size) { Animatable(0f) } }
    val eaten = arcs.map { it.eaten }
    val over = arcs.first().overBy != null
    val before = remember { arrayOfNulls<Triple<java.time.LocalDate, List<Double>, Boolean>>(1) }
    LaunchedEffect(day, eaten, over) {
        val prev = before[0]
        before[0] = Triple(day, eaten, over)
        if (prev == null || prev.first != day) return@LaunchedEffect
        if (over && !prev.third) {
            launch {
                delay(500)
                porcia.over()
            }
        }
        if (reduced) return@LaunchedEffect
        eaten.indices.filter { eaten[it] > prev.second.getOrElse(it) { 0.0 } + 0.5 && arcs[it].target > 0 }.forEachIndexed { k, i ->
            launch {
                // Волна догоняет заливку, когда та уже поехала.
                delay(160L + k * 110L)
                waves[i].snapTo(0.001f)
                waves[i].animateTo(1f, tween(1500, easing = androidx.compose.animation.core.LinearEasing))
                waves[i].snapTo(0f)
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val cx = size.width / 2
        val cy = g.centerY.toPx()
        val text = 13.sp.toPx()
        drawIntoCanvas { canvas ->
            val c = canvas.nativeCanvas
            arcs.forEachIndexed { i, a ->
                val r = g.radii[i].toPx()
                val sw = a.stroke.toPx()
                val f = shown[i].value
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                val deep = lerp(a.color, Color.Black, if (dark) 0.05f else 0.03f)
                val light = lerp(a.color, Color.White, if (dark) 0.25f else 0.36f)

                // Дорожка — тот же оттенок, едва заметный.
                c.drawArc(oval, START, SWEEP, false, strokePaint(sw).apply { color = a.color.copy(alpha = if (dark) 0.2f else 0.17f).toArgb() })

                val fill = SWEEP * f
                if (f > 0.004f) {
                    // Заливка: от насыщенного к светлому, с мягким свечением своего цвета.
                    val fs = fill / 360f
                    val gradient = SweepGradient(
                        cx, cy,
                        intArrayOf(deep.toArgb(), light.toArgb(), light.toArgb(), deep.toArgb()),
                        floatArrayOf(0f, fs, (fs + 0.98f) / 2f + 0.01f, 1f),
                    ).apply { setLocalMatrix(android.graphics.Matrix().apply { setRotate(START, cx, cy) }) }
                    val paint = strokePaint(sw).apply {
                        shader = gradient
                        setShadowLayer(9.dp.toPx(), 0f, 3.dp.toPx(), a.color.copy(alpha = if (dark) 0.55f else 0.42f).toArgb())
                    }
                    c.drawArc(oval, START, fill, false, paint)
                    // Блик по внешнему краю — дуга кажется объёмной, «стеклянной».
                    val inset = Math.toDegrees((sw * 0.45f / r).toDouble()).toFloat()
                    if (fill > inset * 2) {
                        val hr = r + sw * 0.24f
                        val gloss = strokePaint(sw * 0.2f).apply { color = Color.White.copy(alpha = if (dark) 0.12f else 0.24f).toArgb() }
                        c.drawArc(RectF(cx - hr, cy - hr, cx + hr, cy + hr), START + inset, fill - inset * 2, false, gloss)
                    }
                }
                val wv = waves[i].value
                if (wv > 0f && wv < 1f && fill > 4f) drawWave(c, oval, cx, cy, r, sw, fill, wv, light)
                drawLabels(c, a, cx, cy, r, sw, fill, text, strong, faint, dark)
                val gl = glints[i].value
                if (gl > 0f && gl < 1f) {
                    // Блик: светлая полоска бежит от начала дуги к концу, ярче всего на середине пути.
                    val at = START + SWEEP * gl
                    val band = 18f
                    val glow = strokePaint(sw * 0.62f).apply {
                        color = Color.White.copy(alpha = 0.75f * sin(PI * gl).toFloat()).toArgb()
                        setShadowLayer(sw * 0.6f, 0f, 0f, Color.White.copy(alpha = 0.6f * sin(PI * gl).toFloat()).toArgb())
                    }
                    val from = (at - band / 2).coerceAtLeast(START)
                    val to = (at + band / 2).coerceAtMost(START + SWEEP)
                    if (to > from) c.drawArc(oval, from, to - from, false, glow)
                }
            }
        }
    }
}

/**
 * Волна у конца заливки: поверхность «жидкости» вздымается гребнями, бегущими к концу дуги,
 * и затухает; сам конец набухает каплей и оседает. [wv] — ход волны от 0 до 1.
 */
private fun drawWave(c: android.graphics.Canvas, oval: RectF, cx: Float, cy: Float, r: Float, sw: Float, fill: Float, wv: Float, light: Color) {
    val fade = 1f - wv
    val amp = sw * 0.3f * fade * fade
    val span = minOf(42f, fill)
    val head = START + fill
    val steps = 18
    val seg = span / steps
    val paint = strokePaint(sw).apply { strokeCap = Paint.Cap.BUTT }
    for (k in 0 until steps) {
        val t = (k + 0.5f) / steps
        val phase = (t * 2.2f - wv * 4.2f) * 2f * PI.toFloat()
        // Гребни растут к концу дуги — там «жидкость» только что прибыла.
        val bump = sin(phase) * t
        if (bump <= 0f) continue
        paint.strokeWidth = sw + 2f * amp * bump
        paint.color = light.copy(alpha = 0.45f + 0.55f * t).toArgb()
        c.drawArc(oval, head - span + k * seg, seg + 0.4f, false, paint)
    }
    val rad = Math.toRadians(head.toDouble())
    val drop = sw / 2f * (1f + 0.32f * sin(wv * PI.toFloat() * 3f) * fade)
    c.drawCircle(cx + r * cos(rad).toFloat(), cy + r * kotlin.math.sin(rad).toFloat(), drop, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = light.toArgb() })
}

private fun strokePaint(width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeCap = Paint.Cap.ROUND
}

/**
 * Подписи по дуге: название и съеденное — по центру верха, норма — бледнее; процент или перебор —
 * на конце заливки. Где подпись выходит за заливку, текст темнеет — на бледной дорожке белый не читался бы.
 */
private fun drawLabels(
    c: android.graphics.Canvas,
    a: DayArc,
    cx: Float,
    cy: Float,
    r: Float,
    sw: Float,
    fill: Float,
    size: Float,
    strong: Typeface,
    faint: Typeface,
    dark: Boolean,
) {
    val path = android.graphics.Path().apply { addArc(RectF(cx - r, cy - r, cx + r, cy + r), START, SWEEP) }
    fun dist(deg: Float) = (r * deg * PI / 180).toFloat()
    val total = dist(SWEEP)
    val fillEnd = dist(fill)
    val onFill = Color.White
    val onTrack = lerp(a.color, Color.Black, if (dark) 0f else 0.45f).let { if (dark) lerp(a.color, Color.White, 0.35f) else it }
    val head = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = strong
        textSize = size
    }
    val tail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = faint
        textSize = size
    }
    val bounds = android.graphics.Rect()
    head.getTextBounds("Кк0", 0, 3, bounds)
    val v = bounds.height() / 2f

    val first = "${a.name} • ${fmtInt(a.eaten)}"
    val second = " / ${fmtInt(a.target)} ${a.unit}"
    val firstW = head.measureText(first)
    var secondW = tail.measureText(second)
    var withSecond = true

    // Процент — на конце заливки, у самого скругления; перебор — сразу за подписью, продолжением фразы.
    val end = if (a.overBy != null) a.overText!! else "${a.percent}%"
    val endW = head.measureText(end)
    val pad = sw * 0.45f
    val gap = sw * 0.6f
    var labelW = firstW + secondW
    var start = dist(270f - START) - labelW / 2
    var endStart: Float? = when {
        a.overBy != null -> null
        fill <= 0.5f -> null
        fillEnd - endW - pad * 0.3f >= pad -> fillEnd - endW + sw * 0.12f
        fillEnd + sw * 0.7f + endW <= total -> fillEnd + sw * 0.7f
        else -> null
    }
    if (a.overBy != null) {
        // Подпись и перебор вместе — по центру верха; не помещаются — сначала без нормы.
        fun place(): Boolean {
            val whole = labelW + gap + endW
            start = (dist(270f - START) - whole / 2).coerceIn(pad, maxOf(pad, total - pad - whole))
            return start + whole <= total - pad
        }
        if (!place()) {
            withSecond = false
            secondW = 0f
            labelW = firstW
        }
        endStart = if (place()) start + labelW + gap else null.also { start = dist(270f - START) - labelW / 2 }
    } else endStart?.let { es ->
        val ee = es + endW
        if (start < ee + gap && start + labelW + gap > es) {
            if (es > start + labelW / 2) {
                // Процент справа: подпись сдвигается левее; не помещается — без нормы; и так тесно — без процента.
                start = es - gap - labelW
                if (start < pad) {
                    withSecond = false
                    secondW = 0f
                    labelW = firstW
                    start = maxOf(pad, minOf(dist(270f - START) - labelW / 2, es - gap - labelW))
                    if (start + labelW + gap > es) endStart = null
                }
            } else {
                start = ee + gap
                if (start + labelW > total - pad) endStart = null.also { start = dist(270f - START) - labelW / 2 }
            }
        }
    }

    // Белый — на заливке, тёмный — на дорожке: делим холст клином по концу заливки.
    val wedge = android.graphics.Path().apply {
        moveTo(cx, cy)
        val big = r + sw * 2
        // Клин захватывает и скругление на конце заливки — оно тоже залито.
        val cap = Math.toDegrees((sw * 0.5 / r)).toFloat()
        arcTo(RectF(cx - big, cy - big, cx + big, cy + big), START - cap - 1f, fill + cap * 2 + 1f, false)
        close()
    }
    val shadow = Color.Black.copy(alpha = 0.18f).toArgb()
    for (onFillPass in listOf(true, false)) {
        c.save()
        if (onFillPass) c.clipPath(wedge) else c.clipOutPath(wedge)
        val color = (if (onFillPass) onFill else onTrack).toArgb()
        head.color = color
        tail.color = color
        tail.alpha = if (onFillPass) 205 else 190
        if (onFillPass) {
            head.setShadowLayer(1.5f * sw / 22f * 2f, 0f, sw * 0.03f, shadow)
            tail.setShadowLayer(1.5f * sw / 22f * 2f, 0f, sw * 0.03f, shadow)
        } else {
            head.clearShadowLayer()
            tail.clearShadowLayer()
        }
        c.drawTextOnPath(first, path, start, v, head)
        if (withSecond) c.drawTextOnPath(second, path, start + firstW, v, tail)
        endStart?.let { c.drawTextOnPath(end, path, it, v, head) }
        c.restore()
    }
}

/** Плашка в центре: сколько ккал осталось (или сколько сверх) — крупно, как в макете. */
@Composable
private fun RemainingCard(remaining: Double, target: Int, modifier: Modifier = Modifier, approx: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val data = LocalDataColors.current
    val dark = cs.background.luminance() < 0.4f
    // Чуть больше цели (до 10%) — обычный день: число спокойным цветом и мягкая подпись.
    val over = remaining < 0
    val clearlyOver = over && -remaining > 50 && -remaining > target * 0.1
    val shape = RoundedCornerShape(24.dp)
    val glass = if (dark) cs.surfaceContainerHigh else Color.White
    Column(
        modifier
            .shadow(14.dp, shape, ambientColor = Color(0x22000000), spotColor = Color(0x33B0703A))
            .clip(shape)
            .background(Brush.verticalGradient(listOf(glass.copy(alpha = 0.9f), glass.copy(alpha = 0.8f))))
            .background(
                Brush.horizontalGradient(
                    listOf(data.protein.copy(alpha = 0.10f), Color.Transparent, data.fat.copy(alpha = 0.08f)),
                ),
            )
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.25f else 1f), Color.White.copy(alpha = if (dark) 0.06f else 0.5f))), shape),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            // Четыре цифры не помещаются крупно — число чуть мельче, чтобы «ккал» осталось рядом.
            val long = abs(remaining) >= 999.5
            // Примерный день — без ложной точности: «≈ 300», а не «304»; знак — размером с «ккал».
            if (approx) {
                Text("≈", style = HeroUnit, color = cs.onSurfaceVariant, modifier = Modifier.alignByBaseline().padding(end = 4.dp))
            }
            AnimatedNumber(
                abs(remaining),
                { (if (over) "+" else "") + fmtInt(if (approx) Spread.round(it) else it) },
                style = if (long) HeroNumber.copy(fontSize = 38.sp, lineHeight = 44.sp) else HeroNumber,
                color = if (clearlyOver) LocalHues.current.plum.content else cs.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
            Text("ккал", style = HeroUnit, color = cs.onSurface, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline().padding(start = 6.dp))
        }
        Text(
            when {
                clearlyOver -> "сверх цели"
                over -> "чуть больше цели"
                else -> "осталось до цели"
            },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = cs.onSurface,
            modifier = Modifier.offset(y = (-2).dp),
        )
    }
}

/** Под дугами — четыре столбца: точка цвета дуги, название, съеденное и процент (или перебор). */
@Composable
internal fun ArcLegend(ui: DiaryUi, plan: NutritionPlan, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val data = LocalDataColors.current
    val arcs = dayArcs(ui, plan, data.kcal, data.protein, data.fat, data.carbs)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        arcs.forEachIndexed { i, a ->
            Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Brush.linearGradient(listOf(a.color, lerp(a.color, Color.White, 0.3f)))))
                    Spacer(Modifier.width(5.dp))
                    Text(a.name, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
                AnimatedNumber(
                    a.eaten,
                    { if (a.unit == "г") "${fmtInt(it)} г" else fmtInt(it) },
                    style = LegendNumber,
                    color = cs.onSurface,
                    modifier = Modifier.padding(top = 2.dp),
                )
                val over = a.overBy
                Text(
                    when {
                        over != null -> "+${fmtInt(over)} сверх"
                        i == 0 -> fmtInt(a.target)
                        else -> "${a.percent}%"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (over != null) FontWeight.Medium else null,
                    color = if (over != null) LocalHues.current.plum.content else cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
