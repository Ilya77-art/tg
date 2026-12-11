package app.porcia.ui.food

import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.PorciaMotion
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.porcia.AppContainer
import app.porcia.data.db.ProductEntity
import app.porcia.data.remote.ProductSearch
import app.porcia.domain.food.CatalogFood
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.LocalHues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Продукт с КБЖУ, похожий на тот, чьего кода нет в базах. Значения на 100 г. */
data class SimilarFood(
    val name: String,
    val brand: String?,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    /** Нутриенты в формате [app.porcia.domain.food.Nutrients.encode]. */
    val micros: String?,
    val origin: Origin,
) {
    enum class Origin(val label: String) {
        ONLINE("Open Food Facts"),
        MINE("ваш продукт"),
        CATALOG("справочник"),
    }
}

sealed interface SimilarState {
    data object Idle : SimilarState

    /** Справочник и свои продукты уже найдены, ждём интернет. */
    data class Searching(val local: List<SimilarFood>) : SimilarState
    data class Done(val items: List<SimilarFood>, val note: String?) : SimilarState
}

/**
 * Поиск похожего продукта по названию: свои продукты и справочник — сразу, Open Food Facts — следом.
 * Первыми идут карточки Open Food Facts: это упакованные продукты, как тот, что в руках.
 */
internal suspend fun searchSimilar(container: AppContainer, query: String, exclude: String?, emit: (SimilarState) -> Unit) {
    val local = withContext(Dispatchers.Default) {
        val mine = container.diary.searchProducts(query).first()
            .filter { it.id != exclude && it.kcal100 > 0 }
            .take(4)
            .map { it.similar(SimilarFood.Origin.MINE) }
        mine + container.fullCatalog().search(query, limit = 6).map { it.similar() }
    }
    emit(SimilarState.Searching(local))
    emit(
        when (val r = container.diary.searchOnline(query)) {
            is ProductSearch.Found -> {
                val online = r.products.filter { it.id != exclude }.take(8).map { it.similar(SimilarFood.Origin.ONLINE) }
                val seen = online.map { it.name.lowercase() }.toSet()
                SimilarState.Done(
                    online + local.filterNot { it.name.lowercase() in seen },
                    if (online.isEmpty()) "В Open Food Facts с таким названием ничего нет — ниже справочник." else null,
                )
            }
            is ProductSearch.Failed -> SimilarState.Done(local, "${r.message} Ниже — справочник приложения.")
        },
    )
}

private fun ProductEntity.similar(origin: SimilarFood.Origin) =
    SimilarFood(name, brand, kcal100, protein100, fat100, carbs100, micros, origin)

private fun CatalogFood.similar() =
    SimilarFood(name, null, kcal100, protein100, fat100, carbs100, micros.ifEmpty { null }, SimilarFood.Origin.CATALOG)

/** Запрос для поиска по названию из карточки: первые слова без кавычек, граммов и процентов. */
internal object NameQuery {
    fun of(name: String): String =
        name.replace(Regex("[\"«»()]"), " ")
            .split(Regex("\\s+"))
            .filter { w -> w.count(Char::isLetter) >= 2 }
            .take(3)
            .joinToString(" ")
}

/** Найти код в интернете: магазины и производители часто пишут штрихкод на странице товара. */
internal fun webSearchUri(barcode: String): Uri =
    Uri.parse("https://yandex.ru/search/").buildUpon().appendQueryParameter("text", "штрихкод $barcode").build()

/**
 * Добавить продукт в Open Food Facts: страница добавления с этим кодом. Отсюда собирается офлайн-база
 * приложения, так что добавленный продукт найдётся у всех — онлайн сразу, офлайн — со следующей версией.
 */
internal fun offAddUri(barcode: String): Uri =
    Uri.parse("https://ru.openfoodfacts.org/cgi/product.pl").buildUpon()
        .appendQueryParameter("type", "search_or_add")
        .appendQueryParameter("action", "process")
        .appendQueryParameter("code", barcode)
        .build()

/**
 * Карточка «Найти по названию» для кода, которого нет в базах: человек пишет, что это за продукт,
 * выбирает похожий — КБЖУ подставляются в форму, а продукт сохраняется под этим штрихкодом.
 */
@Composable
internal fun FinderCard(
    query: String,
    onQuery: (String) -> Unit,
    state: SimilarState,
    picked: SimilarFood?,
    onSearch: () -> Unit,
    onPick: (SimilarFood) -> Unit,
    barcode: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    SectionCard(modifier.animateContentSize(PorciaMotion.settle()), title = "Найти по названию", icon = PlateIcons.Search, hue = LocalHues.current.mint) {
        NoteText("Напишите, что за продукт, — найдём его или похожий и подставим КБЖУ. Останется сверить с упаковкой.")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { onQuery(it.take(80)) },
            label = { Text("Например: сырок глазированный ванильный") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            trailingIcon = {
                IconButton(onClick = onSearch, enabled = query.trim().length >= 2) {
                    Icon(PlateIcons.Search, contentDescription = "Найти")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        val items = when (state) {
            SimilarState.Idle -> emptyList()
            is SimilarState.Searching -> state.local
            is SimilarState.Done -> state.items
        }
        if (state is SimilarState.Searching) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Ищем в Open Food Facts…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        (state as? SimilarState.Done)?.note?.let { NoteText(it, Modifier.padding(top = 8.dp)) }
        if (state is SimilarState.Done && items.isEmpty()) {
            NoteText("Ничего похожего. Попробуйте короче: «сырок», «кефир 2,5».", Modifier.padding(top = 8.dp))
        }
        AnimatedVisibility(items.isNotEmpty(), enter = fadeIn() + expandVertically()) {
            Column(Modifier.padding(top = 6.dp)) {
                items.forEachIndexed { i, item ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SimilarRow(item, selected = item == picked, onClick = { onPick(item) })
                }
            }
        }
        if (picked != null) {
            NoteText("КБЖУ «${picked.name}» подставлены в форму ниже — сверьте с упаковкой и сохраните.", Modifier.padding(top = 4.dp))
        }
        if (barcode != null) {
            TextButton(
                onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, webSearchUri(barcode)))
                    } catch (_: ActivityNotFoundException) {
                    }
                },
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Найти код $barcode в интернете")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            NoteText(
                "Этого продукта нет в открытой базе. Добавьте его в Open Food Facts (фото упаковки и состава, " +
                    "пара минут) — тогда он найдётся у всех, а со следующей версией и в офлайн-базе приложения.",
            )
            TextButton(
                onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, offAddUri(barcode)))
                    } catch (_: ActivityNotFoundException) {
                    }
                },
            ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Добавить в Open Food Facts")
            }
        }
    }
}

@Composable
private fun SimilarRow(item: SimilarFood, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClickLabel = "Подставить КБЖУ", onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    item.brand,
                    "${fmtInt(item.kcal)} ккал · Б ${fmtInt(item.protein)} · Ж ${fmtInt(item.fat)} · У ${fmtInt(item.carbs)}",
                    item.origin.label,
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = "Подставлено", tint = cs.primary)
        } else {
            Text("Подставить", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        }
    }
}
