package app.porcia.ui.food

import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.heavyFling
import app.porcia.ui.sheet.SheetNavIcon
import app.porcia.ui.sheet.sheetBarColors
import app.porcia.ui.sheet.sheetBarInsets
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.Additive
import app.porcia.domain.food.AdditiveBook
import app.porcia.domain.food.AdditiveRisk
import app.porcia.ui.components.NoteText
import app.porcia.ui.plural
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.ScreenTitle

/**
 * Справочник пищевых добавок: поиск по коду, названию и назначению, фильтр по риску.
 * Отдельный режим разбора текста упаковки, включая подвиды.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdditivesScreen(book: AdditiveBook, onBack: () -> Unit, initial: String? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    var risk by rememberSaveable { mutableStateOf<AdditiveRisk?>(null) }
    var open by rememberSaveable { mutableStateOf(initial) }
    var analyze by rememberSaveable { mutableStateOf(false) }
    var paste by rememberSaveable { mutableStateOf("") }
    val shown = remember(book, query, risk, paste, analyze) {
        if (analyze) book.findInText(paste) else filter(book.all, book, query, risk)
    }
    val unknown = remember(paste, book) { book.unrecognized(paste) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Справочник добавок", style = ScreenTitle) },
                navigationIcon = { SheetNavIcon(onBack) },
                windowInsets = sheetBarInsets(),
                colors = sheetBarColors(),
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), flingBehavior = heavyFling()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !analyze, onClick = { analyze = false }, label = { Text("Справочник") })
                        FilterChip(selected = analyze, onClick = { analyze = true }, label = { Text("Разобрать состав") })
                    }
                    if (analyze) {
                        OutlinedTextField(
                            value = paste, onValueChange = { paste = it.take(5000) },
                            label = { Text("Состав с упаковки") },
                            placeholder = { Text("Например, вода, Е330, сорбат калия") },
                            minLines = 3, maxLines = 5, modifier = Modifier.fillMaxWidth(),
                            trailingIcon = if (paste.isBlank()) null else {
                                { IconButton(onClick = { paste = "" }) { Icon(PlateIcons.Close, "Очистить состав") } }
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                        if (unknown.isNotEmpty()) NoteText("Проверьте обозначения на упаковке. Нет в справочнике — " + unknown.joinToString())
                        NoteText(when {
                            paste.isBlank() -> "Вставьте список ингредиентов. Проверка работает на устройстве."
                            shown.isEmpty() -> "Совпадений нет. Часть добавок может быть указана другим названием."
                            else -> "Найдено совпадений — ${shown.size}. Нажмите на добавку, чтобы узнать её назначение."
                        })
                        if (paste.isNotBlank()) NoteText("По названию возможны совпадения с обычными ингредиентами. Количество вещества по коду определить нельзя.")
                    } else {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it.take(40) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            leadingIcon = { Icon(PlateIcons.Search, contentDescription = null) },
                            trailingIcon = if (query.isNotEmpty()) {
                                { IconButton(onClick = { query = "" }) { Icon(PlateIcons.Close, contentDescription = "Очистить") } }
                            } else {
                                null
                            },
                            label = { Text("Код, название или назначение") },
                            placeholder = { Text("E250, глутамат, краситель") },
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = risk == null, onClick = { risk = null }, label = { Text("Все") })
                            AdditiveRisk.entries.reversed().forEach { r ->
                                FilterChip(selected = risk == r, onClick = { risk = if (risk == r) null else r }, label = { Text(r.title) })
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        NoteText(
                            when {
                                shown.isEmpty() -> "Ничего не нашлось. Проверьте код: у добавок он из трёх-четырёх цифр, например E330."
                                risk != null -> "${risk!!.explanation} Найдено — ${shown.size}."
                                else -> "В справочнике ${book.all.size} записей с подвидами. Найдено — ${shown.size}. Цвет отражает оценку приложения."
                            },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
            items(shown, key = { it.key }) { a ->
                Column(Modifier.padding(horizontal = 16.dp)) {
                    AdditiveRow(a) { open = a.key }
                    HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    open?.let { key -> book.find(key)?.let { a -> AdditiveSheet(a, onDismiss = { open = null }) } }
}

/** Поиск: код («250», «е250»), слово из названия, синонима или назначения. Сначала точный результат, затем подвиды. */
internal fun filter(all: List<Additive>, book: AdditiveBook, query: String, risk: AdditiveRisk?): List<Additive> {
    val q = query.trim().lowercase().replace('ё', 'е')
    val code = AdditiveBook.key(if (q.firstOrNull()?.isDigit() == true) "e$q" else q)
    val base = all.filter { risk == null || it.risk == risk }
    val found = when {
        q.isEmpty() -> base
        code.isNotEmpty() -> base.filter { it.key == code || it.key.startsWith(code) && it.key.getOrNull(code.length)?.isLetter() == true }
        q.all { it.isDigit() } -> base.filter { it.key.removePrefix("e").startsWith(q) }
        else -> base.filter { a ->
            a.name.lowercase().replace('ё', 'е').contains(q) ||
                a.names.any { it.contains(q) } ||
                a.functions.any { it.lowercase().contains(q) }
        }
    }
    return if (q.isEmpty()) {
        found.sortedWith(compareBy<Additive> { number(it) }.thenBy { it.key })
    } else {
        found.sortedWith(compareBy<Additive> { it.key != code }.thenBy { number(it) }.thenBy { it.key })
    }
}

private fun number(a: Additive): Int = Regex("\\d+").find(a.code)?.value?.toInt() ?: 0
