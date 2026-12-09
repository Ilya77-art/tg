package app.porcia.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.sign

/** Высота строки шапки (без строки состояния). */
internal val TopBarHeight = 64.dp

/**
 * Намерение прокрутки: шапка не дёргается от каждого движения пальца. Спрятать — когда содержимое
 * уехало вниз на [hideAfter] подряд, показать — когда вверх на [showAfter] подряд; смена направления
 * начинает счёт заново.
 */
internal class ScrollIntent(private val hideAfter: Float, private val showAfter: Float) {
    private var run = 0f

    /** [dy] < 0 — листают вниз (содержимое едет вверх). true — спрятать, false — показать, null — пока ничего. */
    fun feed(dy: Float): Boolean? {
        if (dy == 0f) return null
        if (run != 0f && sign(dy) != sign(run)) run = 0f
        run += dy
        return when {
            run <= -hideAfter -> true
            run >= showAfter -> false
            else -> null
        }
    }

    fun reset() {
        run = 0f
    }
}

/**
 * Шапка главных разделов: прячется, когда листают вниз, и возвращается, когда листают вверх или
 * доходят до начала. Обе смены — с короткой задержкой: случайное движение пальца её не трогает.
 */
@Stable
internal class ChromeState(
    private val scope: CoroutineScope,
    hideAfterPx: Float,
    showAfterPx: Float,
    private val reduced: Boolean,
) {
    /** 0 — шапка на месте, 1 — спрятана. Читается при рисовании, без пересборки экрана. */
    val progress = Animatable(0f)

    var hidden by mutableStateOf(false)
        private set

    /** С TalkBack шапка не прячется: её кнопки должны оставаться там, где их нашли. */
    var pinned = false

    /** Повторное нажатие на открытый раздел: экран прокручивается к началу. */
    val reselect = MutableSharedFlow<String>(extraBufferCapacity = 1)

    private val intent = ScrollIntent(hideAfterPx, showAfterPx)
    private var nearTop = true
    private var heading: Boolean? = null
    private var job: Job? = null

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            intent.feed(consumed.y)?.let { request(it) }
            // Уже в самом начале, а тянут ещё вверх — шапка нужна сейчас.
            if (available.y > 0.5f) request(false, now = true)
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (available.y > 0f) request(false, now = true)
            return Velocity.Zero
        }
    }

    /** Экран сообщает, у начала ли он: там шапка видна всегда. */
    fun atTop(top: Boolean) {
        nearTop = top
        if (top) {
            intent.reset()
            request(false)
        }
    }

    fun show() {
        intent.reset()
        request(false, now = true)
    }

    private fun request(hide: Boolean, now: Boolean = false) {
        val want = hide && !pinned && !nearTop
        if (want == (heading ?: hidden)) return
        job?.cancel()
        heading = want
        job = scope.launch {
            try {
                // Задержка: спрятать — чуть дольше (вдруг палец просто дрогнул), показать — почти сразу.
                if (!now && !reduced) delay(if (want) HIDE_DELAY else SHOW_DELAY)
                hidden = want
                val to = if (want) 1f else 0f
                if (reduced) {
                    progress.snapTo(to)
                } else {
                    progress.animateTo(to, tween(if (want) 440 else 380, easing = PorciaMotion.Emphasized))
                }
            } finally {
                if (heading == want) heading = null
            }
        }
    }

    private companion object {
        const val HIDE_DELAY = 150L
        const val SHOW_DELAY = 80L
    }
}

internal val LocalChrome = staticCompositionLocalOf<ChromeState?> { null }

@Composable
internal fun rememberChromeState(): ChromeState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reduced = LocalReducedMotion.current
    val state = remember(density, reduced) {
        with(density) { ChromeState(scope, hideAfterPx = 56.dp.toPx(), showAfterPx = 28.dp.toPx(), reduced = reduced) }
    }
    state.pinned = rememberTouchExploration()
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
