package app.porcia.ui.components

import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.stateDescription

import androidx.compose.ui.semantics.Role

import androidx.compose.runtime.setValue

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.runtime.mutableStateOf

import androidx.compose.runtime.getValue

import androidx.compose.material.icons.outlined.ExpandMore


import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.clickable

import androidx.compose.animation.AnimatedVisibility

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.springClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.porcia.data.db.Meal
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.LocalDataColors
import app.porcia.ui.theme.LocalPlateColors

/**
 * Карточка-раздел «Тарелки»: светлая поверхность, тонкая тёплая рамка, радиус 24, без теней.
 * С [icon] у заголовка появляется круглый значок в оттенке [hue] — по нему разделы узнаются
 * раньше, чем прочитан заголовок.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    icon: ImageVector? = null,
    hue: Hue? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            if (title != null || trailing != null) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        HueBadge(icon, hue ?: LocalHues.current.clay, size = 36.dp)
                        Spacer(Modifier.width(12.dp))
                    }
                    if (title != null) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                    }
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

/** Круглый значок: светлая плашка оттенка и линейная иконка его цветом. */
@Composable
fun HueBadge(icon: ImageVector, hue: Hue, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(
        modifier.size(size).clip(CircleShape).background(hue.container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = hue.content, modifier = Modifier.size(size * 0.55f))
    }
}

/** Плитка с цветной подложкой оттенка — для коротких показателей. */
@Composable
fun HueTile(hue: Hue, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = modifier, shape = MaterialTheme.shapes.large, color = hue.container, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/** Строка меню настроек: значок, название, пояснение и стрелка. Вся строка — одна кнопка. */
@Composable
fun SettingsRow(icon: ImageVector, hue: Hue, title: String, subtitle: String?, badge: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.medium)
            .springClickable(pressed = 0.98f, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HueBadge(icon, hue)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (badge != null) {
            // Метка «есть новое» — плашка цветом строки, перед стрелкой.
            Text(
                badge,
                style = MaterialTheme.typography.labelMedium,
                color = hue.content,
                maxLines = 1,
                modifier = Modifier
                    .padding(start = 8.dp, end = 4.dp)
                    .clip(CircleShape)
                    .background(hue.container)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Icon(PlateIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Строка настроек с переключателем: нажатие по всей строке переключает. */
@Composable
fun SettingsSwitch(icon: ImageVector, hue: Hue, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HueBadge(icon, hue)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = hue.accent, checkedThumbColor = MaterialTheme.colorScheme.surface),
        )
    }
}

/** Числовое поле с видимой подписью, единицей и ошибкой под полем. */
@Composable
fun NumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    suffix: String? = null,
    error: String? = null,
    helper: String? = null,
    decimal: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
    /** Значение подставлено автоматически и вызывает сомнение: рамка акцентного цвета и причина под полем. */
    warning: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val warn = warning != null && error == null
    OutlinedTextField(
        value = value,
        onValueChange = { new -> onValueChange(new.filter { it.isDigit() || it == ',' || it == '.' }.take(7)) },
        label = { Text(label) },
        suffix = suffix?.let { { Text(it) } },
        isError = error != null,
        supportingText = when {
            error != null -> { { Text(error) } }
            warn -> { { Text(warning.orEmpty(), color = cs.primary) } }
            helper != null -> { { Text(helper) } }
            else -> null
        },
        colors = if (warn) {
            OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = cs.primary,
                focusedBorderColor = cs.primary,
                unfocusedLabelColor = cs.primary,
                focusedLabelColor = cs.primary,
            )
        } else {
            OutlinedTextFieldDefaults.colors()
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
            imeAction = imeAction,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Выбор одного варианта. Галочку Material не показываем: на четырёх сегментах она съедает
 * место под подпись («Завтрак», «Порция»). Выбранный сегмент отличается заливкой и более
 * плотным начертанием, а для TalkBack — состоянием «выбрано».
 */
@Composable
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** Оттенок выбранного сегмента — например, цвет приёма пищи. */
    hueOf: (@Composable (T) -> Hue)? = null,
) {
    // Смена сегмента — лёгкий тик, как у вкладок шапки: выбор чувствуется пальцем.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            val hue = hueOf?.invoke(option)
            SegmentedButton(
                selected = option == selected,
                onClick = {
                    if (option != selected) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                    onSelect(option)
                },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                colors = if (hue != null) {
                    SegmentedButtonDefaults.colors(activeContainerColor = hue.container, activeContentColor = hue.content)
                } else {
                    SegmentedButtonDefaults.colors()
                },
                icon = {},
                label = {
                    Text(
                        label(option),
                        fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
fun MealChoice(selected: Meal, onSelect: (Meal) -> Unit, modifier: Modifier = Modifier) {
    SegmentedChoice(Meal.entries, selected, { it.title }, onSelect, modifier, hueOf = { it.hue })
}

/**
 * Полоса прогресса: тёплая дорожка «Тарелки» и заливка цветом данных. Заливка доезжает до
 * значения пружиной — при первом показе от нуля, дальше от прежнего значения.
 */
@Composable
fun Meter(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
) {
    val target = fraction.coerceIn(0f, 1f)
    val reduced = LocalReducedMotion.current
    val anim = remember { Animatable(if (reduced) target else 0f) }
    LaunchedEffect(target) {
        if (reduced) anim.snapTo(target) else anim.animateTo(target, tween(PorciaMotion.LONG + 140, easing = PorciaMotion.Heavy))
    }
    val track = LocalPlateColors.current.meterTrack
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val w = size.width * anim.value
        if (w > 0f) drawRoundRect(color, size = Size(maxOf(w, size.height), size.height), cornerRadius = r)
    }
}

/** Строка макронутриента: «Белки   64 / 146 г» и тонкая полоса цвета макро. */
@Composable
fun MacroRow(name: String, eaten: Double, target: Int, color: Color) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                "${fmtInt(eaten)} / $target г",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        Meter(if (target > 0) (eaten / target).toFloat() else 0f, color, height = 6.dp)
    }
}

/** Цель по макронутриенту: точка цвета макро, название, граммы. */
@Composable
fun MacroTarget(name: String, grams: Int, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("$grams г", style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun MacroLegendInline(protein: Double, fat: Double, carbs: Double) {
    val c = LocalDataColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        MacroChip("Б", protein, c.protein)
        MacroChip("Ж", fat, c.fat)
        MacroChip("У", carbs, c.carbs)
    }
}

@Composable
private fun MacroChip(letter: String, grams: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(
            "$letter ${fmtInt(grams)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun ErrorMessage(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(10.dp))
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun NoteText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Подпись + значение в одной строке, значение — сильнее. */
@Composable
fun KeyValueRow(key: String, value: String, modifier: Modifier = Modifier, hint: String? = null) {
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(key, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.titleSmall)
        }
        if (hint != null) NoteText(hint, Modifier.padding(top = 2.dp))
    }
}

/** Раскрывающийся блок: заголовок-кнопка во всю ширину (48 dp) и содержимое под ним. */
@Composable
fun Disclosure(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "раскрыто" else "свёрнуто" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            val turn by animateFloatAsState(if (open) 180f else 0f, PorciaMotion.spatial(), label = "chevron")
            Icon(PlateIcons.ChevronDown, contentDescription = null, modifier = Modifier.graphicsLayer { rotationZ = turn })
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(PorciaMotion.settle<IntSize>()) + fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 120, easing = PorciaMotion.EmphasizedDecelerate)),
            exit = shrinkVertically(PorciaMotion.settle<IntSize>()) + fadeOut(tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate)),
        ) { Column(content = content) }
    }
}
