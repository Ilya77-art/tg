package app.porcia.ui.diary

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.porcia.R
import app.porcia.container
import app.porcia.data.db.*
import app.porcia.domain.food.monday
import app.porcia.domain.food.groceries
import app.porcia.domain.food.Grocery
import app.porcia.domain.food.Spread
import app.porcia.ui.*
import app.porcia.ui.components.GramField
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.MealChoice
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.food.*
import app.porcia.ui.theme.Golos
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

internal data class Week(
    val rows: List<PlannedFood>, val list: List<Grocery>, val notes: List<GroceryNote>,
) {
    val extras = notes.filter { it.label != null }
    val checked = notes.filter { it.done }.map { it.itemKey }.toSet()
    val size = list.size + extras.size
    val left = list.count { it.key !in checked } + extras.count { !it.done }

    fun copyText() = (list.filter { it.key !in checked }.map { "${it.name} — ${weight(it.grams)}" } +
        extras.filter { !it.done }.mapNotNull { it.label }).joinToString("\n")
}

private fun weight(g: Double) = if (g < .1) "< 0,1 г" else "${fmt1(g)} г"

@Composable
internal fun weekAt(start: Long): Week {
    val app = LocalContext.current.container
    return key(start) {
        val week by remember(start) {
            combine(app.planner.menu(start), app.planner.notes(start), app.pantry.items()) { rows, notes, pantry ->
                Week(rows, groceries(rows, pantry), notes)
            }.flowOn(Dispatchers.Default)
        }.collectAsStateWithLifecycle(initialValue = Week(emptyList(), emptyList(), emptyList()))
        week
    }
}

@Composable
internal fun WeekShortcuts(week: Week, open: (Boolean) -> Unit) {
    val count = week.rows.size
    WeekLinks(
        if (count == 0) "На неделю" else "$count ${dishWord(count)}",
        when {
            week.size == 0 -> "Список"
            week.left == 0 -> "Всё куплено"
            else -> "Осталось ${week.left}"
        }, open,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekSheet(initialDay: LocalDate, groceriesFirst: Boolean, target: Int?, close: () -> Unit) {
    var selected by rememberSaveable { mutableLongStateOf(initialDay.toEpochDay()) }
    var basket by rememberSaveable { mutableStateOf(groceriesFirst) }
    val start = monday(selected)
    val context = LocalContext.current
    val app = context.container
    val week = weekAt(start)
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf<Meal?>(null) }
    var editor by remember { mutableStateOf<PlannedFood?>(null) }
    val saved by remember { app.planner.recipes() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val pantry by remember { app.pantry.items() }.collectAsStateWithLifecycle(initialValue = emptyList())
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background, dragHandle = null) {
        key(start) {
            val day = LocalDate.ofEpochDay(start)
            val actual by remember(start) { app.diary.entriesBetween(day, day.plusDays(6)) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            WeekPage(
                selected, basket, week, target, actual, saved, pantry, close,
                onDay = { selected = it }, onPage = { basket = it },
                add = { picking = it }, edit = { editor = it },
                confirm = { row ->
                    scope.launch {
                        if (app.logPortion(row, diaryToday().toEpochDay()) != null) {
                            Toast.makeText(context, "В дневнике · ${row.name}, ${weight(row.grams)}", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                note = { n -> scope.launch { app.planner.put(n) } },
                forget = { n -> scope.launch { app.planner.forget(n) } },
            )
        }
    }
    picking?.let { meal ->
        FoodPickerSheet("${meal.title} · ${fmtShortDate(LocalDate.ofEpochDay(selected))}", { app.findFoods(it) },
            isAdded = { false },
            onPick = { hit ->
                picking = null
                val date = selected
                scope.launch {
                    val product = app.productOf(hit)
                    if (product != null) editor = PlannedFood.from(product, date, meal)
                    else Toast.makeText(context, "Продукт недоступен. Выберите другой", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { picking = null },
        )
    }
    editor?.let { row -> PortionSheet(row, { editor = null }) { editor = null; selected = it } }
}

@Composable
internal fun WeekPage(
    selected: Long, basket: Boolean, week: Week, target: Int?, actual: List<FoodEntryEntity>,
    saved: List<ProductEntity>, pantry: List<PantryItem>, close: () -> Unit, onDay: (Long) -> Unit,
    onPage: (Boolean) -> Unit, add: (Meal) -> Unit, edit: (PlannedFood) -> Unit, confirm: (PlannedFood) -> Unit,
    note: (GroceryNote) -> Unit, forget: (GroceryNote) -> Unit,
    today: LocalDate = diaryToday(),
) {
    val start = monday(selected)
    val cs = MaterialTheme.colorScheme
    val day = LocalDate.ofEpochDay(selected)
    val date = LocalDate.ofEpochDay(start)
    val rows = week.rows.filter { it.epochDay == selected }
    val eaten = actual.filter { it.epochDay == selected }
    Column(Modifier.fillMaxWidth().fillMaxHeight(.95f).background(cs.background).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 5.dp, top = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(false, true).forEach { shopping ->
                val active = shopping == basket
                Column(Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Tab) { onPage(shopping) }.semantics { this.selected = active }
                    .heightIn(min = 48.dp).padding(end = 15.dp, top = 10.dp)) {
                    Text(if (shopping) "Покупки" else "Меню недели", fontFamily = Golos, fontSize = 19.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) cs.onSurface else cs.onSurfaceVariant)
                    if (active) Box(Modifier.padding(top = 5.dp).size(28.dp, 3.dp).background(Color(0xFFE5572A), CircleShape))
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = close) { Icon(PlateIcons.Close, "Закрыть") }
        }
        key(basket, start) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 36.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        IconButton({ onDay(selected - 7) }) { Icon(PlateIcons.ChevronLeft, "Предыдущая неделя") }
                        Text("${fmtShortDate(date)} — ${fmtShortDate(date.plusDays(6))} ${date.plusDays(6).year}",
                            style = MaterialTheme.typography.titleMedium)
                        IconButton({ onDay(selected + 7) }) { Icon(PlateIcons.ChevronRight, "Следующая неделя") }
                    }
                }
                if (basket) {
                    item { ShoppingHeader(week, start, note) }
                    items(week.list, key = { it.key }) { g ->
                        val entry = GroceryNote(start, g.key, null, g.key in week.checked)
                        ShoppingLine(entry, g, note, forget)
                    }
                    items(week.extras, key = { it.itemKey }) { ShoppingLine(it, null, note, forget) }
                    if (week.list.any { it.packages > 0 }) item {
                        Text("В кладовой указано число упаковок. Проверьте вес и отметьте то, чего хватает.",
                            Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                } else {
                    item {
                        DayStrip(start, listOf(selected), week.rows.map { it.epochDay }.toSet(), onDay)
                        Forecast(rows, eaten, target)
                    }
                    Meal.entries.forEach { meal ->
                        val foods = rows.filter { it.meal == meal }
                        val logged = eaten.filter { it.meal == meal }
                        item(key = meal.name) {
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Добавить блюдо") { add(meal) }
                                .heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(meal.title, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                                if (foods.isNotEmpty()) Text(
                                    plannedCalories(foods) + " ккал", style = MaterialTheme.typography.titleSmall)
                                Icon(PlateIcons.Plus, null, Modifier.padding(start = 14.dp).size(32.dp)
                                    .background(cs.primaryContainer, CircleShape).padding(5.dp), tint = cs.primary)
                            }
                            if (logged.isNotEmpty()) Text(
                                "В дневнике · " + logged.joinToString(", ") { it.name },
                                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 8.dp))
                        }
                        items(foods, key = { it.id }) { row ->
                            Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).clickable(onClickLabel = "Изменить порцию") { edit(row) }
                                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(row.name, style = MaterialTheme.typography.bodyLarge)
                                        Text("${weight(row.grams)} · ${fmtApprox(row.energy(), row.spread)} ккал",
                                            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                                    }
                                    Icon(PlateIcons.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                                if (!day.isAfter(today)) {
                                    TextButton({ confirm(row) }, Modifier.semantics { contentDescription = "В дневник · ${row.name}" }) {
                                        Text("В дневник")
                                    }
                                }
                            }
                        }
                        item { HorizontalDivider(color = cs.outlineVariant) }
                    }
                    listOf("Свои рецепты" to saved, "Из кладовой" to pantry.map { it.product }).forEach { (title, products) ->
                        if (products.isNotEmpty()) item {
                            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 10.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(products, key = { it.id }) { p ->
                                    Row(Modifier.widthIn(max = 206.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainer)
                                        .clickable { edit(PlannedFood.from(p, selected, defaultMeal())) }.padding(9.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        DishThumb(p.name, catalogId = catalogIdOf(p.id), barcode = p.barcode)
                                        Text(p.name, Modifier.padding(start = 9.dp), maxLines = 2,
                                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val weekday = listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс")

@Composable
private fun DayStrip(start: Long, chosen: List<Long>, marked: Set<Long>, select: (Long) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        weekday.forEachIndexed { index, text ->
            val day = start + index
            val date = LocalDate.ofEpochDay(day)
            val active = day in chosen
            val ink = if (active) cs.onPrimary else cs.onSurface
            Column(Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                .background(if (active) cs.primary else cs.surfaceContainer)
                .clickable { select(day) }.semantics {
                    selected = active
                    contentDescription = fmtDate(date) + if (day in marked) ", есть план" else ""
                }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = ink)
                Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, color = ink)
                Box(Modifier.size(4.dp).background(if (day in marked) ink else Color.Transparent, CircleShape))
            }
        }
    }
}

private fun plannedCalories(foods: List<PlannedFood>): String {
    val estimate = if (foods.size == 1) foods.first().spread
        else Spread.ofSum(foods.map { it.energy() to it.spread })
    return fmtApprox(foods.sumOf { it.energy() }, estimate)
}

@Composable
private fun Forecast(rows: List<PlannedFood>, eaten: List<FoodEntryEntity>, target: Int?) {
    val cs = MaterialTheme.colorScheme
    val planned = rows.sumOf { it.energy() }
    val logged = eaten.sumOf { it.kcal }
    val total = logged + planned
    val estimate = Spread.ofSum(rows.map { it.energy() to it.spread } + eaten.map { it.kcal to it.spread })
    val loggedText = fmtApprox(logged, Spread.ofSum(eaten.map { it.kcal to it.spread }))
    val empty = rows.isEmpty() && eaten.isEmpty()
    val fill = if (cs.background.luminance() < .4f) Color(0xFF283952) else Color(0xFFDCE7FC)
    Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(fill)) {
        Image(painterResource(R.drawable.print_plate), null, Modifier.align(Alignment.CenterEnd).offset(x = 22.dp).size(118.dp))
        Column(Modifier.padding(start = 14.dp, end = 96.dp, top = 13.dp, bottom = 14.dp)) {
            if (empty) {
                Text("Что приготовим?", style = MaterialTheme.typography.titleLarge)
                Text("Добавьте блюдо к приёму пищи. Ингредиенты появятся в покупках.", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("Съедено $loggedText · План ${plannedCalories(rows)}", style = MaterialTheme.typography.bodyMedium)
                Text(fmtApprox(total, estimate) + (target?.let { " из ${fmtInt(it)}" } ?: "") + " ккал",
                    fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
                val p = eaten.sumOf { it.protein } + rows.sumOf { it.protein100 * it.grams / 100 }
                val f = eaten.sumOf { it.fat } + rows.sumOf { it.fat100 * it.grams / 100 }
                val c = eaten.sumOf { it.carbs } + rows.sumOf { it.carbs100 * it.grams / 100 }
                Text("Б ${fmtInt(p)} г    Ж ${fmtInt(f)} г    У ${fmtInt(c)} г", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ShoppingHeader(week: Week, start: Long, note: (GroceryNote) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val fill = if (cs.background.luminance() < .4f) Color(0xFF48332D) else Color(0xFFFFD8BF)
    var text by rememberSaveable(start) { mutableStateOf("") }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(fill)) {
        Image(painterResource(R.drawable.print_basket), null,
            Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 10.dp).size(109.dp))
        Column(Modifier.padding(start = 16.dp, end = 101.dp, top = 14.dp, bottom = 14.dp)) {
            Text(when {
                week.size == 0 -> "Список на неделю"
                week.left == 0 -> "Всё куплено"
                else -> "Осталось ${week.left} из ${week.size}"
            }, fontFamily = Golos, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            if (week.left > 0) {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Покупки", week.copyText()))
                    Toast.makeText(context, "Список скопирован", Toast.LENGTH_SHORT).show()
                }, contentPadding = PaddingValues(0.dp)) { Text("Скопировать оставшееся") }
            } else {
                Text(if (week.size == 0) "Сюда попадут продукты из меню. Можно вписать и свои покупки."
                    else "Все позиции отмечены", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it.take(100) }, Modifier.weight(1f), singleLine = true,
            label = { Text("Ещё одна покупка") }, placeholder = { Text("Например, молоко 1 л") },
            shape = RoundedCornerShape(13.dp))
        IconButton(onClick = {
            val label = text.trim()
            if (label.isNotEmpty()) {
                note(GroceryNote(start, "extra:${UUID.randomUUID()}", label, false))
                text = ""
            }
        }, enabled = text.isNotBlank()) { Icon(PlateIcons.Plus, "Добавить покупку") }
    }
}

@Composable
private fun ShoppingLine(item: GroceryNote, food: Grocery?, save: (GroceryNote) -> Unit, remove: (GroceryNote) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val name = item.label ?: food?.name.orEmpty()
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).toggleable(item.done, role = Role.Checkbox) { save(item.copy(done = it)) }
            .heightIn(min = 54.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(item.done, null)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(name, fontWeight = FontWeight.Medium, color = if (item.done) cs.onSurfaceVariant else cs.onSurface,
                    textDecoration = if (item.done) TextDecoration.LineThrough else null)
                if (food != null && food.packages > 0) Text("Дома · ${food.packages} шт.",
                    style = MaterialTheme.typography.labelLarge, color = cs.primary)
                if (food != null && food.dishes.isNotEmpty()) Text(food.dishes.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            if (food != null) Text(weight(food.grams), style = MaterialTheme.typography.titleSmall)
        }
        if (item.label != null) IconButton(onClick = { remove(item) }) {
            Icon(PlateIcons.Trash, "Удалить $name", tint = cs.onSurfaceVariant, modifier = Modifier.size(19.dp))
        }
    }
    HorizontalDivider(color = cs.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PortionSheet(row: PlannedFood, dismiss: () -> Unit, saved: (Long) -> Unit) {
    val dao = LocalContext.current.container.planner
    val scope = rememberCoroutineScope()
    val adding = row.id == 0L
    var meal by rememberSaveable { mutableStateOf(row.meal) }
    var value by rememberSaveable { mutableStateOf(fieldText(row.grams)) }
    var busy by remember { mutableStateOf(false) }
    var start by rememberSaveable { mutableLongStateOf(monday(row.epochDay)) }
    var days by rememberSaveable { mutableStateOf(listOf(row.epochDay)) }
    val g = parseNumber(value)?.takeIf { it in .1..10000.0 }
    val ratio = (g ?: 0.0) / 100
    val date = LocalDate.ofEpochDay(start)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
            .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleLarge)
            if (adding) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = { days = days.map { it - 7 }; start -= 7 }) {
                        Icon(PlateIcons.ChevronLeft, "На неделю назад")
                    }
                    Text("${fmtShortDate(date)} — ${fmtShortDate(date.plusDays(6))}", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { days = days.map { it + 7 }; start += 7 }) {
                        Icon(PlateIcons.ChevronRight, "На неделю вперёд")
                    }
                }
                DayStrip(start, days, emptySet()) { d ->
                    days = if (d in days) days - d else (days + d).sorted()
                }
                Text("Выберите один или несколько дней. Вес указан на один приём пищи.", style = MaterialTheme.typography.bodyMedium)
            } else Text(fmtDate(LocalDate.ofEpochDay(row.epochDay)))
            MealChoice(meal, { meal = it })
            GramField(value, { value = it }, Modifier.fillMaxWidth(), start = row.grams, foodName = row.name,
                error = if (g == null) "Укажите от 0,1 до 10 000 г" else null)
            if (g != null) {
                Text("${fmtApprox(row.kcal100 * ratio, row.spread)} ккал", style = MaterialTheme.typography.headlineSmall)
                MacroLegendInline(row.protein100 * ratio, row.fat100 * ratio, row.carbs100 * ratio)
                if (row.recipe != null) {
                    val ing = remember(row, g, days.size) {
                        groceries(listOf(row.copy(grams = g * days.size)))
                            .joinToString(" · ") { "${it.name} ${weight(it.grams)}" }
                    }
                    if (days.isNotEmpty()) Text("На все порции — $ing", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Button(onClick = {
                if (g != null && days.isNotEmpty() && !busy) {
                    busy = true
                    val choice = days
                    val day = choice.first()
                    val portion = row.copy(grams = g, meal = meal, epochDay = day)
                    scope.launch {
                        dao.save(portion, choice)
                        saved(day)
                    }
                }
            }, enabled = g != null && days.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(if (adding) "В меню · ${days.size} ${plural(days.size, "день", "дня", "дней")}" else "Сохранить порцию")
            }
            if (!adding) TextButton(onClick = {
                busy = true
                scope.launch { dao.discard(row.id); dismiss() }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Убрать из меню", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Порция видна возле приёма до подтверждения. Итог дня по-прежнему считает только записи. */
@Composable
internal fun PlannedLine(row: PlannedFood, edit: () -> Unit, log: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
        .clip(RoundedCornerShape(12.dp)).background(cs.tertiaryContainer),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClickLabel = "Изменить порцию", onClick = edit)
            .padding(start = 13.dp, top = 9.dp, bottom = 9.dp)) {
            Text("В меню · ${row.name}", color = cs.onTertiaryContainer, style = MaterialTheme.typography.titleSmall)
            Text("${weight(row.grams)} · ${fmtApprox(row.energy(), row.spread)} ккал", color = cs.onTertiaryContainer,
                style = MaterialTheme.typography.bodyMedium)
        }
        if (row.epochDay <= diaryToday().toEpochDay()) {
            TextButton(onClick = log, modifier = Modifier.semantics { contentDescription = "В дневник · ${row.name}" }) {
                Text("В дневник", color = cs.onTertiaryContainer)
            }
        }
    }
}
