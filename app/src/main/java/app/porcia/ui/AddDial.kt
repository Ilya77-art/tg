package app.porcia.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.diary.AddMethod
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.springClickable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Способ добавить еду в веере над кнопкой «+». */
data class AddOption(val method: AddMethod, val label: String, val icon: ImageVector, val hue: Hue?)

/** Углы веера (от горизонтали, против часовой): слева, сверху, справа — в зоне большого пальца. */
private val ANGLES = listOf(145.0, 90.0, 35.0)
private val RADIUS = 120.dp
private val BUBBLE = 60.dp

/** Веер приподнят над «+», чтобы подписи вариантов не ложились на значки панели. */
private val LIFT = 20.dp

/**
 * Веер «+»: открыт ли, где кнопка, на каком варианте сейчас палец. [progress] — одна величина, от
 * которой считаются затемнение, положение и размер вариантов: всё всегда согласовано, в том числе
 * если веер закрыть на полпути.
 */
@Stable
class AddDialState internal constructor(private val scope: CoroutineScope, private val reduced: Boolean) {
    val progress = Animatable(0f)
    var isOpen by mutableStateOf(false)
        private set

    /** Центр кнопки «+» в координатах слоя веера. */
    var anchor by mutableStateOf(Offset.Unspecified)
        internal set

    /** Вариант под пальцем, пока кнопку держат и ведут. */
    var hovered by mutableStateOf<Int?>(null)
        internal set

    fun open() {
        if (isOpen) return
        isOpen = true
        // Открытие по нажатию — без отскока: силы, как при броске, здесь не было.
        scope.launch { if (reduced) progress.snapTo(1f) else progress.animateTo(1f, spring(dampingRatio = 1f, stiffness = 520f)) }
    }

    fun close() {
        if (!isOpen && progress.value == 0f) return
        isOpen = false
        hovered = null
        scope.launch { if (reduced) progress.snapTo(0f) else progress.animateTo(0f, spring(dampingRatio = 1f, stiffness = 900f)) }
    }

    fun toggle() = if (isOpen) close() else open()
}

@Composable
fun rememberAddDialState(): AddDialState {
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    return remember(reduced) { AddDialState(scope, reduced) }
}

/** Место под «+» на панели: сама кнопка рисуется слоем выше, чтобы оставаться яркой над затемнением. */
@Composable
fun AddSlot(state: AddDialState, layerOrigin: () -> Offset, modifier: Modifier = Modifier) {
    Box(
        modifier.onGloballyPositioned { c ->
            val p = c.positionInRoot()
            state.anchor = Offset(p.x + c.size.width / 2f, p.y + c.size.height / 2f) - layerOrigin()
        },
    )
}

/**
 * Слой веера поверх всего экрана: затемнение, три варианта и сама кнопка «+».
 *  - Нажать «+» — веер раскрывается и остаётся открытым; нажать ещё раз, на затемнение или «Назад» — закрыть.
 *  - Нажать «+» и, не отпуская, провести к варианту — отпустить на нём: выбор одним движением.
 *    Под пальцем вариант увеличивается, телефон отвечает лёгким щелчком.
 */
@Composable
fun AddDialLayer(
    state: AddDialState,
    options: List<AddOption>,
    showButton: Boolean,
    onPick: (AddMethod) -> Unit,
    onOrigin: (Offset) -> Unit,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val p = state.progress.value
    val pick by rememberUpdatedState { i: Int ->
        state.close()
        onPick(options[i].method)
    }
    val radiusPx = with(density) { RADIUS.toPx() }
    val hitPx = with(density) { 52.dp.toPx() }
    val liftPx = with(density) { LIFT.toPx() }
    fun target(i: Int): Offset {
        val a = Math.toRadians(ANGLES[i])
        return state.anchor + Offset((radiusPx * cos(a)).toFloat(), (-radiusPx * sin(a)).toFloat() - liftPx)
    }

    BackHandler(enabled = state.isOpen) { state.close() }

    Box(Modifier.fillMaxSize().onGloballyPositioned { onOrigin(it.positionInRoot()) }) {
        if (p > 0.001f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = p.coerceIn(0f, 1f) }
                    .background(if (dark) Color.Black.copy(alpha = 0.62f) else Color(0xFF2B1B12).copy(alpha = 0.45f))
                    .pointerInput(Unit) { detectTapGestures { state.close() } }
                    .semantics {
                        contentDescription = "Закрыть меню добавления"
                        onClick { state.close(); true }
                    },
            )
        }
        if (state.anchor.isSpecified() && (showButton || p > 0.001f)) {
            options.forEachIndexed { i, o -> key(o.method) {
                // Веер раскрывается слева направо, с небольшим сдвигом во времени.
                val f = ((p - i * 0.08f) / 0.84f).coerceIn(0f, 1f)
                val hovered = state.hovered == i
                val grow by animateFloatAsState(if (hovered) 1.14f else 1f, spring(dampingRatio = 0.6f, stiffness = 700f), label = "dialHover")
                val pos = lerp(state.anchor, target(i), f)
                // Без раннего return: выход из лямбды key() ломает байткод (компилятор).
                if (f > 0.001f) OptionBubble(
                    o,
                    hovered = hovered,
                    modifier = Modifier
                        .centerAt(pos, BUBBLE)
                        .graphicsLayer {
                            val s = (0.4f + 0.6f * f) * grow
                            scaleX = s
                            scaleY = s
                            alpha = f
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, BUBBLE.toPx() / 2 / size.height)
                        }
                        .semantics { traversalIndex = i.toFloat() },
                    onClick = { pick(i) },
                )
            } }
            if (showButton) {
                AddButton(
                    open = state.isOpen,
                    progress = p,
                    modifier = Modifier
                        .centerAt(state.anchor, 56.dp)
                        .semantics { traversalIndex = -1f }
                        .pointerInput(options.size) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val wasOpen = state.isOpen
                                state.open()
                                var dragged = false
                                var moved = Offset.Zero
                                val origin = state.anchor - Offset(size.width / 2f, size.height / 2f)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        change.consume()
                                        break
                                    }
                                    moved += change.positionChange()
                                    if (!dragged && moved.getDistance() > viewConfiguration.touchSlop) dragged = true
                                    if (dragged) {
                                        change.consume()
                                        // Ведение: палец — это выбор. Ближайший вариант в пределах досягаемости подсвечивается.
                                        val at = origin + change.position
                                        val near = options.indices.minByOrNull { (target(it) - at).getDistance() }
                                            ?.takeIf { (target(it) - at).getDistance() < hitPx }
                                        if (near != state.hovered) {
                                            state.hovered = near
                                            if (near != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        }
                                    }
                                }
                                val chosen = state.hovered
                                when {
                                    dragged && chosen != null -> {
                                        haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                        pick(chosen)
                                    }
                                    dragged -> state.close()
                                    wasOpen -> state.close()
                                    else -> Unit // короткое нажатие: веер остаётся открытым
                                }
                            }
                        }
                        .semantics {
                            role = Role.Button
                            contentDescription = if (state.isOpen) "Закрыть" else "Добавить еду"
                            stateDescription = if (state.isOpen) "меню открыто" else "меню закрыто"
                            onClick { state.toggle(); true }
                        },
                )
            }
        }
    }
}

@Composable
private fun AddButton(open: Boolean, progress: Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .size(56.dp)
            .shadow(if (open) 0.dp else 6.dp, CircleShape, ambientColor = cs.primary, spotColor = cs.primary)
            .clip(CircleShape)
            .background(cs.primary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            PlateIcons.Plus,
            contentDescription = null,
            tint = cs.onPrimary,
            modifier = Modifier.size(28.dp).graphicsLayer { rotationZ = 45f * progress },
        )
    }
}

@Composable
private fun OptionBubble(option: AddOption, hovered: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg = option.hue?.container ?: cs.primary
    val fg = option.hue?.content ?: cs.onPrimary
    Column(
        modifier.springClickable(role = Role.Button, pressed = 0.92f, onClick = onClick).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(BUBBLE)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(bg)
                .then(if (hovered) Modifier.border(3.dp, cs.surface, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(option.icon, contentDescription = null, tint = fg, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            option.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (hovered) FontWeight.Bold else FontWeight.SemiBold,
            color = cs.onSurface,
            maxLines = 1,
            modifier = Modifier
                .clip(CircleShape)
                .background(cs.surface)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** Ставит центр круга размера [circle] (верхней части элемента) в точку [center] слоя. */
private fun Modifier.centerAt(center: Offset, circle: Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    val half = circle.toPx() / 2
    layout(constraints.maxWidth, constraints.maxHeight) {
        p.place(IntOffset((center.x - p.width / 2f).roundToInt(), (center.y - half).roundToInt()))
    }
}

private fun lerp(a: Offset, b: Offset, t: Float) = Offset(lerp(a.x, b.x, t), lerp(a.y, b.y, t))

private fun Offset.isSpecified() = this != Offset.Unspecified
