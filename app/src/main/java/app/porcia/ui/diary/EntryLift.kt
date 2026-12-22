package app.porcia.ui.diary

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.Meal
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


/**
 * Сколько держать палец, чтобы поднять запись. Дольше системных 400 мс: меню не открывается
 * случайно, когда палец просто задержался перед прокруткой, а «зарядка» строки успевает быть видна.
 */
internal const val LIFT_HOLD_MS = 520L

/** Настройки касаний для строки записи: всё как в системе, кроме длительности удержания. */
internal class HoldConfig(private val base: androidx.compose.ui.platform.ViewConfiguration) :
    androidx.compose.ui.platform.ViewConfiguration by base {
    override val longPressTimeoutMillis: Long get() = LIFT_HOLD_MS
}

/** Что можно сделать с поднятой записью. */
internal class LiftActions(
    val onEdit: () -> Unit,
    val onAgain: () -> Unit,
    val onDelete: () -> Unit,
    val onMove: (Meal) -> Unit,
)

/** Поднятая запись: она сама, где была (в координатах слоя) и что с ней можно сделать. */
internal class Lifted(val entry: FoodEntryEntity, val bounds: Rect, val actions: LiftActions)

/**
 * Запись «в руке». Долгое нажатие поднимает строку над размытым дневником, рядом раскрывается меню;
 * если не отпускать палец и повести — меню уходит, фон проясняется, сверху выезжает «док» приёмов,
 * а карточка приёма под пальцем обводится. На каждой новой цели — щелчок, на отпускании над ней —
 * подтверждение, и запись улетает в свой новый приём.
 */
@Stable
internal class LiftState(private val scope: CoroutineScope) {
    internal var haptics: HapticFeedback? = null
    internal var reduced = false
    internal var host: LayoutCoordinates? = null
    internal var slop = 24f

    var lifted by mutableStateOf<Lifted?>(null)
        private set
    var dragging by mutableStateOf(false)
        private set
    var drag by mutableStateOf(Offset.Zero)
        private set
    var hovered by mutableStateOf<Meal?>(null)
        private set
    /** Цель — значок дока (а не карточка в списке). */
    var overDock by mutableStateOf(false)
        private set
    var submenu by mutableStateOf(false)

    /** 0 — дневник как есть, 1 — размыт и притушен. */
    val backdrop = Animatable(0f)
    /** Насколько строка поднята: размер и тень. */
    val raise = Animatable(0f)
    val menu = Animatable(0f)
    /** Копия тает, когда улетает в другой приём или удалена. */
    val fade = Animatable(1f)

    private var start = Offset.Zero
    private var settling: Job? = null
    internal val cards = HashMap<Meal, LayoutCoordinates>()
    internal val docks = HashMap<Meal, Rect>()

    fun toHost(coords: LayoutCoordinates, local: Offset): Offset? {
        val h = host ?: return null
        if (!h.isAttached || !coords.isAttached) return null
        return h.localPositionOf(coords, local)
    }

    fun open(entry: FoodEntryEntity, coords: LayoutCoordinates, finger: Offset, actions: LiftActions) {
        val h = host ?: return
        if (!h.isAttached || !coords.isAttached) return
        settling?.cancel()
        start = h.localPositionOf(coords, finger)
        lifted = Lifted(entry, h.localBoundingBoxOf(coords, clipBounds = false), actions)
        dragging = false
        drag = Offset.Zero
        hovered = null
        submenu = false
        settling = scope.launch {
            fade.snapTo(1f)
            if (reduced) {
                backdrop.snapTo(1f)
                raise.snapTo(1f)
                menu.snapTo(1f)
                return@launch
            }
            // Три фазы. Дневник уходит в глубину; строка «отрывается» тяжело, с одним перелётом —
            // как вещь, которую взяли со стола; меню раскрывается следом, когда строка уже в руке.
            launch { backdrop.animateTo(1f, tween(PorciaMotion.LONG, easing = PorciaMotion.EmphasizedDecelerate)) }
            launch { raise.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 230f)) }
            delay(140)
            menu.animateTo(1f, spring(dampingRatio = 0.76f, stiffness = 250f))
        }
    }

    /** Палец сдвинулся (координаты слоя). Дальше порога — начинается перенос. */
    fun move(p: Offset) {
        val l = lifted ?: return
        if (!dragging) {
            if ((p - start).getDistance() < slop) return
            dragging = true
            submenu = false
            haptics?.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            settling?.cancel()
            settling = scope.launch {
                launch { menu.animateTo(0f, tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate)) }
                launch { raise.animateTo(1f, PorciaMotion.settle()) }
                backdrop.animateTo(0f, tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized))
            }
        }
        drag = p - start
        overDock = docks.values.any { it.inflate(slop / 2).contains(p) }
        val target = targetAt(p)?.takeIf { it != l.entry.meal }
        if (target != hovered) {
            hovered = target
            if (target != null) haptics?.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }

    /** Палец отпущен. На месте — меню остаётся; в переносе — в новый приём или обратно на место. */
    fun release() {
        lifted ?: return
        if (!dragging) return
        dragging = false
        val to = hovered
        if (to != null) land(to) else settleBack()
    }

    /** Перенос оборвался (строка ушла из дневника) — запись просто возвращается. */
    fun cancel() {
        if (lifted == null) return
        if (dragging) {
            dragging = false
            settleBack()
        } else {
            close()
        }
    }

    /** Записать в приём [to]: копия летит к его карточке и тает, а сама запись появляется там. */
    fun land(to: Meal) {
        val l = lifted ?: return
        haptics?.performHapticFeedback(HapticFeedbackType.Confirm)
        l.actions.onMove(to)
        settling?.cancel()
        settling = scope.launch {
            val goal = landingPoint(to)
            if (reduced || goal == null) {
                fade.animateTo(0f, tween(PorciaMotion.SHORT))
            } else {
                launch { menu.animateTo(0f, tween(PorciaMotion.QUICK)) }
                launch { backdrop.animateTo(0f, tween(PorciaMotion.MEDIUM)) }
                // Долетает, и только у цели растворяется — видно, куда легла запись.
                launch { fade.animateTo(0f, tween(PorciaMotion.SHORT + 60, delayMillis = 300)) }
                val fly = Animatable(drag, Offset.VectorConverter)
                fly.animateTo(goal - l.bounds.center, tween(PorciaMotion.MEDIUM + 140, easing = PorciaMotion.Heavy)) { drag = value }
            }
            finish()
        }
    }

    private fun settleBack() {
        settling?.cancel()
        settling = scope.launch {
            launch { backdrop.animateTo(0f, tween(PorciaMotion.MEDIUM)) }
            launch { raise.animateTo(0f, PorciaMotion.settle()) }
            if (!reduced) {
                // Возвращается на своё место тяжело, с одним перелётом — как отпущенная резинка.
                val back = Animatable(drag, Offset.VectorConverter)
                back.animateTo(Offset.Zero, spring(dampingRatio = 0.74f, stiffness = 190f)) { drag = value }
            }
            finish()
        }
    }

    /** Закрыть меню: строка опускается на место, дневник проясняется. [vanish] — запись удалена, копия тает. */
    fun close(vanish: Boolean = false) {
        if (lifted == null) return
        settling?.cancel()
        settling = scope.launch {
            if (reduced) {
                finish()
                return@launch
            }
            // Сначала складывается меню, потом строка опускается на стол и дневник проясняется.
            launch { menu.animateTo(0f, tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedAccelerate)) }
            launch { backdrop.animateTo(0f, tween(PorciaMotion.MEDIUM, delayMillis = 60, easing = PorciaMotion.Emphasized)) }
            if (vanish) launch { fade.animateTo(0f, tween(PorciaMotion.MEDIUM)) }
            delay(80)
            raise.animateTo(0f, PorciaMotion.settle())
            finish()
        }
    }

    private suspend fun finish() {
        lifted = null
        dragging = false
        hovered = null
        overDock = false
        submenu = false
        drag = Offset.Zero
        backdrop.snapTo(0f)
        raise.snapTo(0f)
        menu.snapTo(0f)
        fade.snapTo(1f)
    }

    private fun targetAt(p: Offset): Meal? {
        docks.entries.firstOrNull { it.value.inflate(slop / 2).contains(p) }?.let { return it.key }
        return cards.entries.firstOrNull { (_, c) -> cardBounds(c)?.contains(p) == true }?.key
    }

    internal fun cardBounds(c: LayoutCoordinates): Rect? {
        val h = host ?: return null
        if (!h.isAttached || !c.isAttached) return null
        val r = h.localBoundingBoxOf(c)
        return r.takeIf { it.width > 0f && it.height > 0f }
    }

    /** Куда долететь: низ карточки приёма, если она на экране, иначе — в его значок дока. */
    private fun landingPoint(to: Meal): Offset? {
        val screen = host?.size ?: return null
        val card = cards[to]?.let(::cardBounds)?.takeIf { it.bottom > 0f && it.top < screen.height }
        if (card != null) return Offset(card.center.x, (card.bottom - slop * 2).coerceAtLeast(card.top))
        return docks[to]?.center
    }
}

internal val LocalLift = staticCompositionLocalOf<LiftState?> { null }

/**
 * Слой, над которым поднимаются записи: всё [content] под ним размывается (Android 12+) и
 * притушивается, сверху — поднятая строка, меню и док приёмов.
 */
@Composable
internal fun LiftHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val lift = remember { LiftState(scope) }
    lift.haptics = LocalHapticFeedback.current
    lift.reduced = LocalReducedMotion.current
    lift.slop = with(LocalDensity.current) { 12.dp.toPx() }
    Box(modifier.fillMaxSize().onGloballyPositioned { lift.host = it }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val b = lift.backdrop.value
                    renderEffect = if (b > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val r = 18.dp.toPx() * b
                        BlurEffect(r, r, TileMode.Clamp)
                    } else {
                        null
                    }
                },
        ) {
            CompositionLocalProvider(LocalLift provides lift) { content() }
        }
        LiftOverlay(lift)
    }
}

/** Карточка приёма — цель переноса: под пальцем она обводится. */
internal fun Modifier.liftTarget(lift: LiftState?, meal: Meal): Modifier =
    if (lift == null) this else onGloballyPositioned { lift.cards[meal] = it }

/**
 * Палец на строке после долгого нажатия: каждое движение — переносу, и строка его себе забирает,
 * чтобы ни список, ни смахивание не перехватили. [onDown] — где коснулись (для «хвата»).
 */
internal fun Modifier.liftDrag(
    lift: LiftState?,
    id: Long,
    coords: () -> LayoutCoordinates?,
    onDown: (Offset) -> Unit,
): Modifier = pointerInput(lift, id) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onDown(down.position)
        if (lift == null) return@awaitEachGesture
        var mine = false
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                mine = lift.lifted?.entry?.id == id
                if (mine) {
                    coords()?.let { c -> lift.toHost(c, change.position) }?.let(lift::move)
                    change.consume()
                }
                if (!change.pressed) {
                    if (mine) lift.release()
                    mine = false
                    break
                }
            }
        } finally {
            if (mine && lift.dragging) lift.cancel()
        }
    }
}

@Composable
private fun LiftOverlay(lift: LiftState) {
    val l = lift.lifted ?: return
    BackHandler { lift.close() }
    val dark = isSystemInDarkTheme()
    val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    // Без размытия (до Android 12) притушить сильнее, чтобы строка и меню всё равно «отделились».
    val dim = (if (dark) 0.42f else 0.2f) + if (blurs) 0f else 0.12f
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = lift.backdrop.value }
                .background(Color.Black.copy(alpha = dim))
                .pointerInput(Unit) { detectTapGestures { lift.close() } },
        )
        HoverRing(lift)
        LiftedCopy(lift, l)
        // Док — над записью: подпись цели под пальцем должна читаться, а запись проходит под ним.
        MealDock(lift, l, Modifier.align(Alignment.TopCenter))
        LiftMenu(lift, l)
    }
}

/** Обводка карточки приёма, над которой сейчас запись. */
@Composable
private fun HoverRing(lift: LiftState) {
    val meal = lift.hovered ?: return
    val r = lift.cards[meal]?.let(lift::cardBounds) ?: return
    val density = LocalDensity.current
    key(meal) {
        val shown = remember { Animatable(if (lift.reduced) 1f else 0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 320f)) }
        val pad = with(density) { 5.dp.toPx() }
        val box = r.inflate(pad)
        Box(
            Modifier
                .offset { box.topLeft.round() }
                .requiredSize(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
                .graphicsLayer {
                    alpha = shown.value.coerceIn(0f, 1f)
                    val s = 1.02f - 0.02f * shown.value
                    scaleX = s
                    scaleY = s
                }
                .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(29.dp)),
        )
    }
}

/** Копия строки над дневником: на подложке своего приёма, а над целью перекрашивается в её цвета. */
@Composable
private fun LiftedCopy(lift: LiftState, l: Lifted) {
    val density = LocalDensity.current
    // В руке запись чуть меньше, а над доком — ещё меньше, чтобы не заслонять приёмы.
    val overDock = lift.dragging && lift.hovered != null && lift.overDock
    val held by animateFloatAsState(
        when {
            overDock -> 0.82f
            lift.dragging -> 0.95f
            else -> 1f
        },
        spring(dampingRatio = 0.7f, stiffness = 260f),
        label = "held",
    )
    val target = lift.hovered
    val tint by animateFloatAsState(if (target != null) 1f else 0f, tween(PorciaMotion.SHORT), label = "tint")
    var shownTarget by remember { mutableStateOf(target) }
    if (target != null) shownTarget = target
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .offset { (l.bounds.topLeft + lift.drag).round() }
            .requiredSize(with(density) { l.bounds.width.toDp() }, with(density) { l.bounds.height.toDp() })
            .graphicsLayer {
                val r = lift.raise.value
                val f = lift.fade.value
                val s = (1f + 0.04f * r) * held * (0.7f + 0.3f * f)
                scaleX = s
                scaleY = s
                alpha = f.coerceIn(0f, 1f)
                shadowElevation = 20.dp.toPx() * r.coerceIn(0f, 1f)
                this.shape = shape
                clip = true
            }
            .background(Brush.linearGradient(l.entry.meal.backdrop)),
    ) {
        shownTarget?.let { m ->
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = tint }.background(Brush.linearGradient(m.backdrop)))
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.12f)))
        EntryRowContent(l.entry, Modifier.fillMaxSize(), lifted = true)
    }
}

/**
 * Меню у поднятой строки — под ней, а если снизу тесно, то над ней; раскрывается из угла у строки.
 * «Перенести в…» листает меню на список приёмов, как вложенное меню.
 */
@Composable
private fun LiftMenu(lift: LiftState, l: Lifted) {
    val density = LocalDensity.current
    val bottomSafe = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topSafe = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val interactive = !lift.dragging
    Column(
        Modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
                val gap = 10.dp.roundToPx()
                val margin = 12.dp.roundToPx()
                val below = l.bounds.bottom.toInt() + gap
                val fitsBelow = below + p.height <= constraints.maxHeight - bottomSafe.roundToPx() - margin
                val y = if (fitsBelow) below else (l.bounds.top.toInt() - gap - p.height).coerceAtLeast(topSafe.roundToPx() + margin)
                val x = (l.bounds.left.toInt() + 6.dp.roundToPx()).coerceAtMost(constraints.maxWidth - margin - p.width).coerceAtLeast(margin)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    p.placeWithLayer(x, y) {
                        val m = lift.menu.value
                        alpha = m.coerceIn(0f, 1f)
                        val s = 0.55f + 0.45f * m
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0.12f, if (fitsBelow) 0f else 1f)
                    }
                }
            }
            .width(260.dp)
            .shadow(18.dp, shape)
            .clip(shape)
            .background(scheme.surfaceContainerHigh),
    ) {
        AnimatedContent(
            targetState = lift.submenu,
            transitionSpec = {
                val dir = if (targetState) 1 else -1
                (fadeIn(tween(PorciaMotion.SHORT, delayMillis = 50)) + androidx.compose.animation.slideInHorizontally(PorciaMotion.spatial()) { dir * it / 5 })
                    .togetherWith(fadeOut(tween(PorciaMotion.QUICK)))
                    .using(SizeTransform(clip = true) { _, _ -> PorciaMotion.settle() })
            },
            label = "submenu",
        ) { sub ->
            if (!sub) {
                Column {
                    MenuRow("Изменить порцию", PlateIcons.Pencil, enabled = interactive) {
                        lift.close()
                        l.actions.onEdit()
                    }
                    MenuDivider()
                    MenuRow("Ещё порция · ${fmtInt(l.entry.kcal)} ккал", PlateIcons.Repeat, enabled = interactive) {
                        lift.haptics?.performHapticFeedback(HapticFeedbackType.Confirm)
                        lift.close()
                        l.actions.onAgain()
                    }
                    MenuDivider()
                    MenuRow("Перенести в…", PlateIcons.ChevronRight, enabled = interactive) {
                        lift.haptics?.performHapticFeedback(HapticFeedbackType.ContextClick)
                        lift.submenu = true
                    }
                    // Широкий зазор отделяет необратимое, как в системных меню.
                    Box(Modifier.fillMaxWidth().height(7.dp).background(scheme.onSurface.copy(alpha = 0.07f)))
                    MenuRow("Удалить", PlateIcons.Trash, color = scheme.error, enabled = interactive) {
                        lift.close(vanish = true)
                        l.actions.onDelete()
                    }
                    Text(
                        "Или потяните в другой приём",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(scheme.onSurface.copy(alpha = 0.07f))
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            } else {
                Column {
                    MenuRow("Перенести в", PlateIcons.ChevronLeft, leading = true, header = true, enabled = interactive) {
                        lift.submenu = false
                    }
                    Meal.entries.filter { it != l.entry.meal }.forEach { m ->
                        MenuDivider()
                        MenuRow(m.title, m.icon, enabled = interactive) { lift.land(m) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(
    text: String,
    icon: ImageVector,
    color: Color = MaterialTheme.colorScheme.onSurface,
    leading: Boolean = false,
    header: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (header) Modifier.semantics { heading() } else Modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (header) FontWeight.SemiBold else null,
            color = color,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (!leading) {
            Spacer(Modifier.width(12.dp))
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun MenuDivider() = HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

/**
 * Док приёмов сверху на время переноса: все четыре приёма, даже те, которых сегодня ещё нет, —
 * отпустите над нужным. Текущий приём притушен, цель под пальцем подсвечена цветом своей «кухни».
 */
@Composable
private fun MealDock(lift: LiftState, l: Lifted, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible = lift.dragging,
        enter = fadeIn(tween(PorciaMotion.SHORT)) + slideInVertically(PorciaMotion.spatial()) { -it },
        exit = fadeOut(tween(PorciaMotion.SHORT)) + slideOutVertically(tween(PorciaMotion.SHORT)) { -it / 2 },
        modifier = modifier.statusBarsPadding().padding(top = 10.dp),
    ) {
        DisposableEffect(Unit) { onDispose { lift.docks.clear() } }
        Row(
            Modifier
                .shadow(14.dp, RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp))
                .background(scheme.surfaceContainerHigh)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Meal.entries.forEach { m ->
                val here = m == l.entry.meal
                val over = lift.hovered == m
                val grow by animateFloatAsState(if (over) 1.1f else 1f, PorciaMotion.detent(), label = "grow")
                Column(
                    Modifier
                        .onGloballyPositioned { c -> lift.host?.takeIf { it.isAttached }?.let { lift.docks[m] = it.localBoundingBoxOf(c) } }
                        .graphicsLayer {
                            scaleX = grow
                            scaleY = grow
                            alpha = if (here) 0.4f else 1f
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (over) Brush.linearGradient(m.backdrop) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                        .width(76.dp)
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val ink = if (over) Color.White else scheme.onSurface
                    Icon(m.icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(m.title, style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1)
                }
            }
        }
    }
}
