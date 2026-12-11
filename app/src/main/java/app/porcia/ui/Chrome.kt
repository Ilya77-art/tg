package app.porcia.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.porcia.ui.theme.LocalReducedMotion
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlin.math.abs
import kotlin.math.sign

/** Высота строки шапки (без строки состояния). */
internal val TopBarHeight = 64.dp

/**
 * Как прокрутка двигает шапку. Не от каждого движения пальца: сначала люфт — вниз [hideSlack], вверх
 * [showSlack] (чуть пролистнули вверх — шапка не появляется). Дальше шапка идёт за прокруткой: на
 * [travel] пикселей — от видимой до спрятанной. Палец остановился на полпути — и шапка на полпути.
 * Смена направления начинает люфт заново.
 */
internal class ScrollFollow(private val hideSlack: Float, private val showSlack: Float, private val travel: Float) {
    /** 0 — шапка на месте, 1 — спрятана. */
    var target = 0f
        private set
    private var run = 0f

    /** [dy] < 0 — листают вниз (содержимое едет вверх). Возвращает новую цель. */
    fun feed(dy: Float): Float {
        if (dy == 0f) return target
        if (run != 0f && sign(dy) != sign(run)) run = 0f
        val slack = if (dy < 0f) hideSlack else showSlack
        val before = (abs(run) - slack).coerceAtLeast(0f)
        run += dy
        val after = (abs(run) - slack).coerceAtLeast(0f)
        val step = (after - before) / travel
        target = (target + if (dy < 0f) step else -step).coerceIn(0f, 1f)
        return target
    }

    fun reset(to: Float = 0f) {
        target = to
        run = 0f
    }
}

/**
 * Шапка главных разделов следует за прокруткой: листают вниз — постепенно уходит, вверх — постепенно
 * возвращается; у начала списка видна всегда. Сама шапка догоняет цель мягкой пружиной, поэтому рывки
 * пальца сглажены, а остановка на полпути — честная, без доводки.
 */
@Stable
internal class ChromeState(hideSlackPx: Float, showSlackPx: Float, travelPx: Float) {
    /** Куда шапка стремится: 0 — на месте, 1 — спрятана. Меняется прокруткой. */
    var target by mutableFloatStateOf(0f)
        private set

    /** Где шапка сейчас: догоняет [target]. Читается при рисовании, без пересборки экрана. */
    val progress = Animatable(0f)

    /** С TalkBack шапка не прячется: её кнопки должны оставаться там, где их нашли. */
    var pinned = false

    /** Повторное нажатие на открытый раздел: экран прокручивается к началу. */
    val reselect = MutableSharedFlow<String>(extraBufferCapacity = 1)

    private val follow = ScrollFollow(hideSlackPx, showSlackPx, travelPx)
    private var nearTop = true

    /** Содержимое уехало под шапку — под ней проступает тонкая линия-граница. */
    var scrolled by mutableStateOf(false)
        private set

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            when {
                // Уже в самом начале, а тянут ещё вверх — шапка нужна сейчас.
                available.y > 0.5f -> show()
                pinned || nearTop -> show()
                consumed.y != 0f -> target = follow.feed(consumed.y)
            }
            return Offset.Zero
        }
    }

    /** Экран сообщает, у начала ли он: там шапка видна всегда. */
    fun atTop(top: Boolean) {
        nearTop = top
        scrolled = !top
        if (top) show()
    }

    fun show() {
        follow.reset()
        target = 0f
    }
}

internal val LocalChrome = staticCompositionLocalOf<ChromeState?> { null }

@Composable
internal fun rememberChromeState(): ChromeState {
    val density = LocalDensity.current
    val reduced = LocalReducedMotion.current
    val state = remember(density) {
        with(density) { ChromeState(hideSlackPx = 14.dp.toPx(), showSlackPx = 56.dp.toPx(), travelPx = 112.dp.toPx()) }
    }
    state.pinned = rememberTouchExploration()
    LaunchedEffect(state, reduced) {
        // Пружина без отскока и тяжёлая: шапка заметно отстаёт от пальца, не дёргается от его дрожи
        // и выплывает/уходит одним длинным движением.
        snapshotFlow { state.target }.collectLatest { to ->
            if (reduced) state.progress.snapTo(to) else state.progress.animateTo(to, spring(dampingRatio = 1f, stiffness = 150f))
        }
    }
    return state
}

/** Включён ли TalkBack (исследование касанием); следит за переключением на ходу. */
@Composable
private fun rememberTouchExploration(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var on by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}

/** Сколько места сверху занимает шапка: строка состояния и сама строка. Вне главных разделов — 0. */
@Composable
internal fun chromeTopSpace(): Dp =
    if (LocalChrome.current == null) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight

/**
 * Связь экрана раздела с шапкой: сообщает, у начала ли список, и по повторному нажатию на раздел
 * выполняет [onReselect] (обычно — плавно вверх).
 */
@Composable
internal fun ChromeScroll(route: String, atTop: () -> Boolean, onReselect: suspend () -> Unit) {
    val chrome = LocalChrome.current ?: return
    val reselect by rememberUpdatedState(onReselect)
    val top by rememberUpdatedState(atTop)
    LaunchedEffect(chrome) {
        snapshotFlow { top() }.distinctUntilChanged().collect { chrome.atTop(it) }
    }
    LaunchedEffect(chrome) {
        chrome.reselect.filter { it == route }.collect {
            chrome.show()
            reselect()
        }
    }
}
