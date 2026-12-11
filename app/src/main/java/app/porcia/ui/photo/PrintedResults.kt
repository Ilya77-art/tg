package app.porcia.ui.photo

import app.porcia.ui.components.PlateIcons
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.MenuText
import app.porcia.domain.food.ReceiptText
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.RepeatStepButton
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.plural
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.TabularNumbers
import app.porcia.ui.theme.appear
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Меню кафе: блюда с оценкой на порцию, лёгкие отмечены. Нажатие кладёт блюдо на тарелку
 * с выходом из меню; дальше — как с фото еды.
 */
@Composable
internal fun MenuResult(
    vm: PhotoViewModel,
    s: PhotoState.Menu,
    onSearch: (String) -> Unit,
    onRetake: () -> Unit,
    onSave: () -> Unit,
) {
    var lightFirst by remember { mutableStateOf(false) }
    val found = s.dishes.count { it.food != null }
    val light = s.dishes.count { it.light }
    SectionCard(Modifier.appear(0)) {
        Text(
            "${s.dishes.size} ${plural(s.dishes.size, "блюдо", "блюда", "блюд")} в меню",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            buildString {
                append("Оценили $found")
                if (light > 0) append(" · лёгких $light")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (light > 0) {
            Spacer(Modifier.height(8.dp))
            FilterChip(
                selected = lightFirst,
                onClick = { lightFirst = !lightFirst },
                label = { Text("Сначала лёгкие") },
                leadingIcon = if (lightFirst) {
                    { Icon(PlateIcons.Check, contentDescription = null, Modifier.size(18.dp)) }
                } else {
                    null
                },
            )
        }
    }
    val shown = if (lightFirst) s.dishes.sortedWith(compareByDescending<MenuText.Estimate> { it.light }.thenBy { if (it.food == null) Double.MAX_VALUE else it.kcal }) else s.dishes
    SectionCard(Modifier.appear(1)) {
        shown.forEachIndexed { i, e ->
            if (i > 0) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            MenuRow(
                e,
                onPlate = e.food != null && vm.isOnPlate(e.food),
                onClick = { if (e.food != null) vm.toggleDish(e) else onSearch(e.dish.name) },
            )
        }
    }
    NoteText(
        "Оценка по типичному рецепту из справочника. В кафе порции и масло бывают другими — считайте это ориентиром. " +
            "Меню прочитано на телефоне, без интернета.",
        Modifier.padding(horizontal = 4.dp),
    )
    OutlinedButton(onClick = onRetake, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Другая страница") }
    if (vm.items.isNotEmpty()) PlateTotal(vm, onSave = onSave)
}

@Composable
private fun MenuRow(e: MenuText.Estimate, onPlate: Boolean, onClick: () -> Unit) {
    val hues = LocalHues.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    e.dish.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (e.light) {
                    Spacer(Modifier.width(8.dp))
                    Surface(shape = CircleShape, color = hues.sage.container) {
                        Text(
                            "лёгкое",
                            style = MaterialTheme.typography.labelMedium,
                            color = hues.sage.content,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            val food = e.food
            if (food == null) {
                Text(
                    "Не нашли в справочнике — нажмите, чтобы выбрать",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    buildString {
                        append("≈ ${fmtInt(e.kcal)} ккал · ${fmtInt(e.grams)} г")
                        e.dish.price?.let { append(" · ${fmtInt(it)} ₽") }
                    },
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
                )
                Text(
                    "как «${food.name}» · Б ${fmtInt(e.protein)} · Ж ${fmtInt(e.fat)} · У ${fmtInt(e.carbs)}",
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumbers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        val label = when {
            e.food == null -> "Найти"
            onPlate -> "Убрать с тарелки"
            else -> "На тарелку"
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (onPlate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                when {
                    e.food == null -> PlateIcons.Search
                    onPlate -> PlateIcons.Check
                    else -> PlateIcons.Plus
                },
                contentDescription = null,
                tint = if (onPlate) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private val receiptTime = DateTimeFormatter.ofPattern("d MMMM, HH:mm", Locale.forLanguageTag("ru"))

/**
 * Чек → кладовая: покупки списком с галочками. Найденное в справочнике отмечено сразу, ненайденное
 * можно выбрать поиском; штуки — кнопками.
 */
@Composable
internal fun ReceiptResult(
    s: PhotoState.Receipt,
    onPick: (ReceiptRow) -> Unit,
    onRetake: () -> Unit,
    onStore: () -> Unit,
) {
    SectionCard(Modifier.appear(0)) {
        val qr = s.qr
        Text(
            if (qr?.time != null) "Чек от ${qr.time.format(receiptTime)}" else "Чек",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            buildString {
                append("${s.rows.size} ${plural(s.rows.size, "покупка", "покупки", "покупок")}")
                qr?.sum?.let { append(" · ${String.format(Locale.forLanguageTag("ru"), "%,.2f", it).replace(' ', ' ')} ₽") }
            },
            style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        NoteText(
            if (qr != null) {
                "Дату и сумму взяли из QR-кода. Сам список покупок налоговая отдаёт только через личный кабинет, " +
                    "поэтому строки прочитаны со снимка — проверьте галочки."
            } else {
                "QR-код в кадр не попал — не страшно: строки прочитаны со снимка. Проверьте галочки."
            },
        )
    }
    SectionCard(Modifier.appear(1)) {
        s.rows.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            ReceiptRowView(r, onPick = { onPick(r) })
        }
    }
    val count = s.rows.count { it.picked && it.food != null }
    Button(onClick = onStore, enabled = count > 0, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Text(if (count > 0) "Положить в кладовую · $count" else "Отметьте покупки")
    }
    OutlinedButton(onClick = onRetake, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Снять ещё раз") }
}

@Composable
private fun ReceiptRowView(r: ReceiptRow, onPick: () -> Unit) {
    val food = r.food
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = r.picked && food != null,
            onCheckedChange = { if (food == null) onPick() else r.picked = it },
        )
        Column(
            Modifier
                .weight(1f)
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = onPick)
                .padding(vertical = 4.dp),
        ) {
            Text(r.item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (food != null) "→ ${food.name}" else "Не нашли — нажмите, чтобы выбрать",
                style = MaterialTheme.typography.bodySmall,
                color = if (food != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (food != null && r.picked) {
            RepeatStepButton(PlateIcons.Minus, "Меньше", enabled = r.count > 1, onStep = { r.count = (r.count - 1).coerceAtLeast(1) }, size = 36.dp)
            Text(
                "${r.count}",
                style = MaterialTheme.typography.titleMedium.merge(TabularNumbers),
                modifier = Modifier.width(28.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            RepeatStepButton(PlateIcons.Plus, "Больше", enabled = r.count < 99, onStep = { r.count = (r.count + 1).coerceAtMost(99) }, size = 36.dp)
        }
    }
}

/** Покупки в кладовой: сколько легло и что дальше. */
@Composable
internal fun StoredResult(s: PhotoState.Stored, onAnother: () -> Unit, onDone: () -> Unit) {
    val hues = LocalHues.current
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = CircleShape, color = hues.sage.container, border = BorderStroke(1.dp, hues.sage.accent.copy(alpha = 0.3f))) {
            Icon(PlateIcons.Check, contentDescription = null, tint = hues.sage.content, modifier = Modifier.padding(20.dp).size(36.dp))
        }
        Text(
            if (s.count > 0) "${s.count} ${plural(s.count, "покупка", "покупки", "покупок")} в кладовой" else "Ничего не положили",
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            "Из них кладовая подскажет, что приготовить.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Button(onClick = onDone, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Готово") }
    TextButton(onClick = onAnother, modifier = Modifier.fillMaxWidth()) { Text("Ещё один чек") }
}
