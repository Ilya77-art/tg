package app.porcia.ui.photo

import app.porcia.ui.components.PlateIcons
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.CatalogFood
import app.porcia.ui.components.NoteText
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import kotlinx.coroutines.delay

/** Поиск по справочнику блюд (тот же, что использует распознавание), снизу экрана. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogSearchSheet(
    search: suspend (String) -> List<CatalogFood>,
    isAdded: (CatalogFood) -> Boolean,
    onPick: (CatalogFood) -> Unit,
    onDismiss: () -> Unit,
    initial: String = "",
) {
    var query by rememberSaveable { mutableStateOf(initial) }
    var results by remember { mutableStateOf(emptyList<CatalogFood>()) }
    // Поиск по 15 тысячам записей — в фоне и после короткой паузы ввода.
    LaunchedEffect(query) {
        if (query.isBlank()) {
            results = emptyList()
        } else {
            delay(120)
            results = search(query)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.9f).imePadding()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                label = { Text("Блюдо или продукт") },
                leadingIcon = { Icon(PlateIcons.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                if (results.isEmpty()) {
                    item {
                        NoteText(
                            if (query.isBlank()) {
                                "Начните вводить название: супы, вторые блюда, гарниры, выпечка, фрукты, напитки."
                            } else {
                                "Не нашлось. Попробуйте другое слово или добавьте продукт вручную в дневнике."
                            },
                            Modifier.padding(16.dp),
                        )
                    }
                }
                items(results, key = { it.id }) { food ->
                    ListItem(
                        onClick = { onPick(food) },
                        supportingContent = {
                            Text(
                                listOfNotNull(
                                    "${fmtKcal(food.kcal100)} на 100 г",
                                    "порция ${fmtInt(food.portionGrams)} г",
                                ).joinToString(" · "),
                            )
                        },
                        trailingContent = if (isAdded(food)) {
                            { Icon(PlateIcons.Check, contentDescription = "Уже на тарелке", tint = MaterialTheme.colorScheme.primary) }
                        } else {
                            null
                        },
                    ) { Text(food.name) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}
