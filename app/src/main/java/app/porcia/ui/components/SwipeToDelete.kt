package app.porcia.ui.components

import app.porcia.ui.theme.PorciaMotion
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.ui.theme.LocalReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Дальше этой доли ширины — отпускание удаляет строку. Половина: случайно так далеко не утащить. */
private const val DISMISS_FRACTION = 0.5f

/** Резкий бросок решает дело, только если строку уже заметно сдвинули — не от одного касания вскользь. */
private const val FLING_MIN_FRACTION = 0.22f

/** Вправо удалять нечего: строка идёт за пальцем с сопротивлением, как резина. */
private const val RUBBER = 0.2f

/**
 * Смахнуть влево, чтобы удалить. Жест в три фазы:
 *  - палец на экране — строка движется ровно за ним (без пружин и задержек), позиция пишется
 *    прямо в слой, без перерисовки экрана;
 *  - порог — на середине ширины: щелчок, подложка наливается красным, корзина вздрагивает.
 *    Вернули палец назад — защёлка отпускает, и удаления не будет;
 *  - палец отпущен — дальше физика: пружина стартует со скоростью пальца. Удаление — если
 *    протащили за порог или резко бросили уже сдвинутую строку; иначе она тяжело, с отдачей,
 *    возвращается на место.
 * Анимацию можно поймать пальцем на полпути. Красная подложка и корзина следуют за той же
 * величиной смещения, поэтому всегда соответствуют положению строки.
 * После ухода строки её высота плавно схлопывается, и только потом вызывается [onDelete].
 */
@Composable
fun SwipeToDelete(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String = "Удалить",
    background: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val fling = with(LocalDensity.current) { 1400.dp.toPx() }
    val cs = MaterialTheme.colorScheme

    var offset by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableFloatStateOf(1f) }
    var width by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(false) }
    val settle = remember { arrayOfNulls<Job>(1) }
    // Пока строка едет сама, касание сразу ловит её — без порога сдвига. Это состояние, а не
    // поле: когда движение закончилось, обычное нажатие снова должно открывать запись.
    var settling by remember { mutableStateOf(false) }
    fun launchSettle(block: suspend () -> Unit) {
        settle[0]?.cancel()
        settling = true
        val job = scope.launch {
            try {
                block()
            } finally {
                settling = false
            }
        }
        settle[0] = job
    }

    val bg by animateColorAsState(if (armed) cs.error else cs.errorContainer, tween(PorciaMotion.SHORT), label = "swipeBg")
    val fg by animateColorAsState(if (armed) cs.onError else cs.onErrorContainer, tween(PorciaMotion.SHORT), label = "swipeFg")
    // Защёлка: на пороге корзина вздрагивает и остаётся чуть крупнее, пока удаление «взведено».
    val pop by animateFloatAsState(if (armed) 1.22f else 1f, if (reduced) snap() else PorciaMotion.detent(), label = "swipePop")

    fun remove() {
        if (gone) return
        gone = true
        launchSettle {
            if (!reduced) {
                armed = true
                animate(offset, -width * 1.05f, animationSpec = tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized)) { v, _ -> offset = v }
                animate(1f, 0f, animationSpec = spring(dampingRatio = 1f, stiffness = 240f)) { v, _ -> height = v }
            }
            onDelete()
        }
    }

    val drag = rememberDraggableState { delta ->
        // Фаза ведения: 1:1 с пальцем. Вправо — с сопротивлением.
        val next = if (offset + delta > 0f) offset + delta * RUBBER else offset + delta
        offset = next.coerceIn(-width, width * RUBBER)
        val nowArmed = -offset > width * DISMISS_FRACTION
        if (nowArmed != armed) {
            armed = nowArmed
            if (nowArmed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width.toFloat() }
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val h = (p.height * height).roundToInt()
                layout(p.width, h) { p.place(0, 0) }
            }
            .semantics {
                customActions = listOf(CustomAccessibilityAction(actionLabel) { remove(); true })
            },
    ) {
        // Подложка: появляется по мере смахивания.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = if (width > 0f) (-offset / (width * 0.15f)).coerceIn(0f, 1f) else 0f }
                .background(bg),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(
                PlateIcons.Trash,
                contentDescription = null,
                tint = fg,
                modifier = Modifier
                    .padding(end = 24.dp)
                    .size(24.dp)
                    .graphicsLayer {
                        val p = if (width > 0f) (-offset / (width * DISMISS_FRACTION)).coerceIn(0f, 1f) else 0f
                        val s = (0.6f + 0.4f * p) * pop
                        scaleX = s
                        scaleY = s
                    },
            )
        }
        Box(
            Modifier
                .graphicsLayer { translationX = offset }
                .background(background)
                .draggable(
                    drag,
                    Orientation.Horizontal,
                    enabled = !gone,
                    startDragImmediately = settling,
                    onDragStarted = {
                        settle[0]?.cancel()
                        settling = false
                    },
                    onDragStopped = { velocity ->
                        val moved = -offset > width * FLING_MIN_FRACTION
                        val dismiss = when {
                            velocity < -fling && moved -> true
                            velocity > fling -> false
                            else -> -offset > width * DISMISS_FRACTION
                        }
                        if (dismiss) {
                            gone = true
                            launchSettle {
                                // Строка уходит с той скоростью, с которой её отпустили. Без отскока.
                                if (reduced) {
                                    offset = -width
                                } else {
                                    animate(
                                        offset, -width * 1.05f, initialVelocity = velocity,
                                        animationSpec = spring(dampingRatio = 1f, stiffness = 260f),
                                    ) { v, _ -> offset = v }
                                    // Пауза-вздох: строка ушла — и только потом соседи сдвигаются на её место.
                                    // Пауза отсчитывается кадрами, а не таймером: это часть анимации, а не простой.
                                    val from = withFrameMillis { it }
                                    while (withFrameMillis { it } - from < 60) Unit
                                    animate(1f, 0f, animationSpec = spring(dampingRatio = 1f, stiffness = 240f)) { v, _ -> height = v }
                                }
                                onDelete()
                            }
                        } else {
                            armed = false
                            launchSettle {
                                // Возврат тяжёлый, с одной отдачей: строку тянули — значит, была сила.
                                if (reduced || abs(offset) < 1f) {
                                    offset = 0f
                                } else {
                                    animate(
                                        offset, 0f, initialVelocity = velocity,
                                        animationSpec = spring(dampingRatio = 0.68f, stiffness = 280f),
                                    ) { v, _ -> offset = v }
                                }
                            }
                        }
                    },
                ),
        ) { content() }
    }
}

/**
 * Смахнуть в сторону, чтобы скрыть (подсказку, уведомление). Те же правила, что у [SwipeToDelete]:
 * ведение 1:1, решение по расстоянию или скорости, пружина со скоростью пальца, перехват на полпути.
 * Работает в обе стороны и без подложки — карточка просто уходит и тает.
 */
@Composable
fun SwipeToDismiss(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String = "Скрыть",
    content: @Composable () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val fling = with(LocalDensity.current) { 1400.dp.toPx() }
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    var gone by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    val settle = remember { arrayOfNulls<Job>(1) }
    var settling by remember { mutableStateOf(false) }
    fun launchSettle(block: suspend () -> Unit) {
        settle[0]?.cancel()
        settling = true
        settle[0] = scope.launch {
            try {
                block()
            } finally {
                settling = false
            }
        }
    }
    fun dismiss(velocity: Float) {
        if (gone) return
        gone = true
        val dir = when {
            velocity != 0f -> kotlin.math.sign(velocity)
            offset != 0f -> kotlin.math.sign(offset)
            else -> 1f
        }
        launchSettle {
            if (!reduced) {
                animate(
                    offset, dir * width * 1.05f, initialVelocity = velocity,
                    animationSpec = spring(dampingRatio = 1f, stiffness = 240f),
                ) { v, _ -> offset = v }
            }
            onDismiss()
        }
    }
    val drag = rememberDraggableState { delta ->
        offset = (offset + delta).coerceIn(-width, width)
        val nowArmed = abs(offset) > width * DISMISS_FRACTION
        if (nowArmed != armed) {
            armed = nowArmed
            if (nowArmed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width.toFloat() }
            .semantics { customActions = listOf(CustomAccessibilityAction(actionLabel) { dismiss(0f); true }) }
            .graphicsLayer {
                translationX = offset
                alpha = if (width > 0f) 1f - (abs(offset) / width).coerceIn(0f, 1f) * 0.8f else 1f
            }
            .draggable(
                drag,
                Orientation.Horizontal,
                enabled = !gone,
                startDragImmediately = settling,
                onDragStarted = {
                    settle[0]?.cancel()
                    settling = false
                },
                onDragStopped = { velocity ->
                    val out = abs(velocity) > fling && kotlin.math.sign(velocity) == kotlin.math.sign(offset) &&
                        abs(offset) > width * FLING_MIN_FRACTION || abs(offset) > width * DISMISS_FRACTION
                    if (out) {
                        dismiss(velocity)
                    } else {
                        armed = false
                        launchSettle {
                            if (reduced || abs(offset) < 1f) {
                                offset = 0f
                            } else {
                                animate(
                                    offset, 0f, initialVelocity = velocity,
                                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 280f),
                                ) { v, _ -> offset = v }
                            }
                        }
                    }
                },
            ),
    ) { content() }
}
