package app.porcia.ui.components

import app.porcia.ui.theme.PorciaMotion
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor

/** Шаг граммов: мелкие порции — по 5 г, обычные — по 10, большие — по 25. */
fun gramStep(g: Double): Double = when {
    g < 50 -> 5.0
    g < 200 -> 10.0
    else -> 25.0
}

/**
 * Следующее значение степпера. [phase] — как долго держат кнопку: 0 — нажатие, 1 — первые повторы
 * (тот же шаг), 2 — держат около секунды (шаг не меньше 10 г), 3 — дольше двух секунд (по 50 г).
 * Значение встаёт на кратное шагу: 37 → 40, а не 47.
 */
fun stepGrams(g: Double, up: Boolean, phase: Int = 0): Double {
    val base = gramStep(if (up) g else g - 0.1)
    val step = when (phase) {
        0, 1 -> base
        2 -> maxOf(base, 10.0)
        else -> 50.0
    }
    val next = if (up) (floor(g / step + 1e-9) + 1) * step else (ceil(g / step - 1e-9) - 1) * step
    return next.coerceAtLeast(0.0)
}

/** Щелчок шага: лёгкий на каждом, заметнее — на круглых 100, 200, 300 г: их чувствуешь пальцем. */
fun HapticFeedback.gramTick(g: Double) {
    performHapticFeedback(if (g > 0 && g % 100.0 == 0.0) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentFrequentTick)
}

/** Сколько держать «−»/«+», прежде чем шаги пойдут сами. */
private const val HOLD_REPEAT_MS = 480L

/**
 * Кнопка «−» или «+», которую можно держать. Короткое нажатие — один шаг (phase 0) в момент
 * отпускания: палец, скользнувший по кнопке при прокрутке, ничего не меняет. Удержание дольше
 * [HOLD_REPEAT_MS] — щелчок, шаг и повтор (phase 1–3), всё чаще и всё крупнее ([stepGrams]).
 * Кнопка тяжело утапливается под пальцем и с отдачей возвращается.
 */
@Composable
fun RepeatStepButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onStep: (phase: Int) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    filled: Boolean = false,
) {
    val step by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        if (pressed) 0.86f else 1f,
        if (pressed) PorciaMotion.press() else PorciaMotion.release(),
        label = "stepScale",
    )
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .then(if (filled) Modifier.background(if (pressed) cs.surfaceContainerHighest else cs.surfaceContainerHigh) else Modifier)
            .semantics {
                role = Role.Button
                contentDescription = label
                if (enabled) {
                    onClick {
                        step(0)
                        true
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    var holding = false
                    val repeat = scope.launch {
                        delay(HOLD_REPEAT_MS)
                        holding = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        step(0)
                        // Пауза после первого шага: видно, что «поехало», прежде чем побежит счёт.
                        delay(320)
                        var n = 0
                        while (true) {
                            val phase = when {
                                n < 8 -> 1
                                n < 20 -> 2
                                else -> 3
                            }
                            step(phase)
                            n++
                            delay(if (phase == 3) 100 else 140)
                        }
                    }
                    // Отпустили, увели палец или кнопка стала недоступной — повтор останавливается.
                    try {
                        val up = waitForUpOrCancellation()
                        if (up != null && !holding) step(0)
                    } finally {
                        repeat.cancel()
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = if (enabled) cs.onSurface else cs.outline)
    }
}

/**
 * Поле массы с «−» и «+» по бокам: можно напечатать число, а можно держать кнопку — граммы побегут,
 * всё быстрее. Пустое поле «+» начинает с [start].
 */
@Composable
fun GramField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Масса",
    start: Double = 100.0,
    error: String? = null,
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val current by rememberUpdatedState(value)
    fun step(up: Boolean, phase: Int) {
        val g = app.porcia.ui.parseNumber(current)
        val next = when {
            g == null || g <= 0 -> if (up) start else return
            else -> stepGrams(g, up, phase)
        }
        // Удержанием до нуля не уводим: ноль граммов — это уже не порция.
        if (next <= 0 || next == g || next > 5000) return
        onValueChange(app.porcia.ui.fmtInt(next).replace(" ", ""))
        haptics.gramTick(next)
    }
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        RepeatStepButton(PlateIcons.Minus, "Меньше", enabled = (app.porcia.ui.parseNumber(value) ?: 0.0) > 5, onStep = { step(false, it) }, filled = true)
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        NumberField(label, value, onValueChange, Modifier.weight(1f), suffix = "г", decimal = false, error = error)
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        RepeatStepButton(PlateIcons.Plus, "Больше", enabled = true, onStep = { step(true, it) }, filled = true)
    }
}
