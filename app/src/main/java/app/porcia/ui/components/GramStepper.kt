package app.porcia.ui.components

import app.porcia.ui.theme.PorciaMotion
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import app.porcia.domain.food.PortionMath
import app.porcia.domain.food.PortionUnit
import app.porcia.ui.food.fieldText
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

/** Родитель получает только граммы. Пустая строка блокирует запись незавершённого выражения. */
@Composable
fun GramField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Масса",
    start: Double = 100.0,
    error: String? = null,
    foodName: String = "",
    serving: Double? = null,
) {
    val haptics = LocalHapticFeedback.current
    fun editor(s: String) = TextFieldValue(s, TextRange(s.length))
    fun clean(s: String) = s.replace("\u00a0","").replace("\u202f","").trim()
    var unit by rememberSaveable(foodName) { mutableStateOf(PortionUnit.GRAM) }
    var mass by rememberSaveable(foodName) { mutableStateOf("1") }
    var input by rememberSaveable(foodName, stateSaver = TextFieldValue.Saver) { mutableStateOf(editor(clean(value))) }
    var sent by rememberSaveable(foodName) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(value,foodName) {
        if (value != sent) {
            input = editor(clean(value))
            unit = PortionUnit.GRAM
            mass = "1"
            sent = value
        }
    }
    fun publish(next: TextFieldValue, factor: String = mass) {
        if (next.text.length > PortionMath.LIMIT) return
        input = next
        mass = factor
        val g = PortionMath.grams(next.text, factor)
        val out = g?.let(::fieldText).orEmpty()
        if (out != sent) {
            sent = out
            onValueChange(out)
        }
    }
    fun changeUnit(next: PortionUnit) {
        menu = false
        if (unit == next) return
        val g = PortionMath.grams(input.text,mass)
        val factor = next.defaultMass(foodName, serving)
        val amount = when (next) {
            PortionUnit.GRAM -> g?.let(::fieldText).orEmpty()
            PortionUnit.ML -> if (factor != null && g != null) fieldText(g / factor) else ""
            else -> "1"
        }
        unit = next
        publish(editor(amount), factor?.let(::fieldText).orEmpty())
    }
    fun step(up: Boolean, phase: Int) {
        val n = PortionMath.value(input.text) ?: 0.0
        val next = when {
            unit == PortionUnit.PIECE || unit.volume > 1 -> n + if (up) 1 else -1
            n == 0.0 && up -> start
            else -> stepGrams(n,up,phase)
        }
        if (next !in .01..10000.0 || (PortionMath.value(mass) ?: 0.0) * next > 10000.0) return
        publish(editor(fieldText(next)))
        haptics.gramTick(next)
    }
    val g = PortionMath.grams(input.text, mass)
    val hasOperator = input.text.any { it in "+-*/×÷−" }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RepeatStepButton(PlateIcons.Minus, "Меньше", (PortionMath.value(input.text) ?: 0.0) > 0,
                { step(false,it) }, filled = true)
            Spacer(Modifier.width(6.dp))
            OutlinedTextField(
                value = input, onValueChange = { publish(it) },
                modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                label = { Text(if (unit == PortionUnit.GRAM) label else "Количество") },
                singleLine = true, isError = g == null && input.text.isNotBlank() && mass.isNotBlank(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                trailingIcon = {
                    Box {
                        TextButton({ menu = true }, contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.semantics { contentDescription = "Единица измерения" }) {
                            Text(unit.short)
                            Icon(PlateIcons.ChevronDown, null, Modifier.size(16.dp))
                        }
                        DropdownMenu(menu, { menu = false }) {
                            PortionUnit.entries.forEach { u ->
                                DropdownMenuItem(text = { Text(u.title) }, onClick = { changeUnit(u) })
                            }
                        }
                    }
                },
            )
            Spacer(Modifier.width(6.dp))
            RepeatStepButton(PlateIcons.Plus, "Больше", true, { step(true,it) }, filled = true)
        }
        if (focused) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf("+","−","×","÷").forEach { op ->
                    TextButton({
                        val text = input.text
                        val a = input.selection.min
                        val b = input.selection.max
                        if (a > 0 && text[a - 1] !in "+-*/×÷−") {
                            publish(TextFieldValue(text.replaceRange(a,b,op), TextRange(a + 1)))
                        }
                    }, modifier = Modifier.weight(1f)) { Text(op, style = MaterialTheme.typography.titleLarge) }
                }
                TextButton({ publish(editor("")) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp)) {
                    Text("Сброс")
                }
            }
        }
        if (unit != PortionUnit.GRAM) {
            Row(Modifier.fillMaxWidth().padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(mass, { publish(input,it) }, Modifier.weight(1f),
                    label = { Text("Вес 1 ${unit.short}, г") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text(if (mass.isBlank()) "Укажите вес" else if (g == null) "Проверьте меру" else "≈ ${fieldText(g)} г",
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp).widthIn(max = 125.dp))
            }
            Text("Проверьте вес одной меры по упаковке или весам.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (hasOperator && g != null) {
            Text("= ${fieldText(g)} г", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 52.dp, top = 4.dp))
        }
        if (g == null && mass.isNotBlank() && (input.text.isNotEmpty() || error != null)) {
            Text(if (hasOperator) "Проверьте выражение" else error ?: "Укажите от 0,1 до 10 000 г",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}
