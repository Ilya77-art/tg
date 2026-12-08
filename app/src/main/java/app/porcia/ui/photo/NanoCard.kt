package app.porcia.ui.photo

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.NanoPick
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.PorciaMotion

/**
 * Второе мнение: та же фотография глазами Gemini Nano. Предлагается после ответа основной модели —
 * человек либо выбирает найденное блюдо, либо спрашивает Nano. Её ответ — блюда справочника с массой
 * на глаз; не нашедшееся в справочнике можно найти поиском.
 */
@Composable
internal fun NanoCard(
    ui: NanoUi,
    isOnPlate: (NanoPick) -> Boolean,
    onAsk: () -> Unit,
    onToggle: (NanoPick) -> Unit,
    onTakeAll: (List<NanoPick>) -> Unit,
    onSearch: (String) -> Unit,
    plateEmpty: Boolean = true,
    onRecheck: () -> Unit = {},
) {
    when (ui) {
        NanoUi.Hidden, NanoUi.Checking -> return
        is NanoUi.Unavailable -> {
            Unavailable(ui.reason, onRecheck)
            return
        }
        else -> Unit
    }
    SectionCard(title = "Второе мнение", icon = PlateIcons.Spark, hue = LocalHues.current.saffron) {
        AnimatedContent(
            targetState = ui,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60)) togetherWith fadeOut(tween(PorciaMotion.SHORT)))
                    .using(SizeTransform(clip = false))
            },
            label = "nano",
        ) { s ->
            Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                when (s) {
                    is NanoUi.Offer -> Offer(s.needsDownload, onAsk)
                    is NanoUi.Downloading -> Downloading(s)
                    NanoUi.Thinking -> Thinking()
                    is NanoUi.Answer -> Answer(s, isOnPlate, onAsk, onToggle, onTakeAll, onSearch, plateEmpty)
                    is NanoUi.Failed -> {
                        Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onAsk, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Попробовать ещё раз") }
                    }
                    else -> Unit
                }
            }
        }
    }
}

/**
 * Gemini Nano не нашлась. Чаще всего дело в устаревшем AICore или выключенной настройке, а не в телефоне:
 * даём обновить AICore и проверить снова, не перезапуская приложение.
 */
@Composable
private fun Unavailable(reason: String, onRecheck: () -> Unit) {
    val context = LocalContext.current
    var help by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).animateContentSize(tween(PorciaMotion.MEDIUM))) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                PlateIcons.Spark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp).padding(top = 2.dp),
            )
            Spacer(Modifier.width(6.dp))
            NoteText(reason)
        }
        // Кнопки — под текстом, вровень с ним (у TextButton свой отступ 12 dp).
        Row(Modifier.padding(start = 10.dp)) {
            TextButton(onClick = onRecheck) { Text("Проверить снова") }
            TextButton(onClick = { help = !help }) {
                Text("Как включить")
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (help) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (help) {
            Column(Modifier.padding(start = 22.dp, end = 4.dp)) {
                NoteText(
                    "1. Обновите в Google Play «AICore» и «Private Compute Services», затем систему телефона.\n" +
                        "2. На Pixel 8 и 8a Gemini Nano для приложений бывает выключена. Включите режим разработчика " +
                        "(Настройки → О телефоне → 7 раз нажать «Номер сборки»), откройте Настройки → Система → " +
                        "Для разработчиков → AICore Settings и включите on-device GenAI.\n" +
                        "3. Модель скачивается в фоне при Wi-Fi и зарядке — это может занять до суток. Потом нажмите " +
                        "«Проверить снова».",
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { openAiCore(context) }, modifier = Modifier.height(44.dp)) { Text("AICore в Google Play") }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

private fun openAiCore(context: Context) {
    val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$AICORE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(store)
    } catch (e: ActivityNotFoundException) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$AICORE"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

private const val AICORE = "com.google.android.aicore"

@Composable
private fun Offer(needsDownload: Boolean, onAsk: () -> Unit) {
    Text(
        "Не то блюдо? Gemini Nano — встроенная в Android модель Google — посмотрит на фото заново и оценит вес порции.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(4.dp))
    NoteText(
        if (needsDownload) {
            "Работает на телефоне. Один раз система скачает модель — нужен интернет и несколько гигабайт места."
        } else {
            "Работает на телефоне, без интернета: фото никуда не отправляется."
        },
    )
    Spacer(Modifier.height(12.dp))
    FilledTonalButton(onClick = onAsk, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Icon(PlateIcons.Spark, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (needsDownload) "Скачать и спросить Gemini Nano" else "Попробовать с Gemini Nano")
    }
}

@Composable
private fun Downloading(s: NanoUi.Downloading) {
    Text("Скачиваем Gemini Nano", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    val total = s.total
    if (total != null && total > 0) {
        LinearProgressIndicator(progress = { (s.bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        NoteText("${megabytes(s.bytes)} из ${megabytes(total)}. Можно не ждать: скачивание продолжится, а блюдо пока выберите выше.")
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        NoteText(
            (if (s.bytes > 0) "Скачано ${megabytes(s.bytes)}. " else "") +
                "Модель скачивается один раз; блюдо пока можно выбрать выше.",
        )
    }
}

@Composable
private fun Thinking() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Gemini Nano смотрит на фото…", style = MaterialTheme.typography.bodyLarge)
            NoteText("Обычно это несколько секунд.")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answer(
    s: NanoUi.Answer,
    isOnPlate: (NanoPick) -> Boolean,
    onAsk: () -> Unit,
    onToggle: (NanoPick) -> Unit,
    onTakeAll: (List<NanoPick>) -> Unit,
    onSearch: (String) -> Unit,
    plateEmpty: Boolean,
) {
    if (s.notFood || s.picks.isEmpty()) {
        if (s.caption != null) {
            Text("Блюд из справочника в описании Gemini Nano не нашлось.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Caption(s.caption)
            Spacer(Modifier.height(4.dp))
            NoteText("Найдите блюдо поиском или снимите его крупнее.")
        } else {
            Text("Gemini Nano не нашла еды на этом фото.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            NoteText("Снимите блюдо крупнее при дневном свете или найдите его поиском.")
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onAsk, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Спросить ещё раз") }
        return
    }
    val found = s.picks.filter { it.food != null }
    val missing = s.picks.filter { it.food == null }
    Text("Gemini Nano видит", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        found.forEach { pick ->
            val selected = isOnPlate(pick)
            FilterChip(
                selected = selected,
                onClick = { onToggle(pick) },
                modifier = Modifier.height(40.dp),
                leadingIcon = {
                    Icon(if (selected) Icons.Outlined.Check else Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                label = {
                    Text(pick.food!!.name)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${fmtInt(pick.grams)} г",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        }
        missing.forEach { pick ->
            AssistChip(
                onClick = { onSearch(pick.query) },
                modifier = Modifier.height(40.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text("Найти «${pick.query.lowercase()}»") },
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    if (s.caption != null) {
        Caption(s.caption)
        Spacer(Modifier.height(4.dp))
    }
    NoteText(
        (if (s.caption != null) "Блюда найдены по описанию, граммы — обычная порция" else "Граммы — оценка Gemini Nano на глаз") +
            ", проверьте их ниже. Ответ за ${fmt1(s.millis / 1000.0)} с." +
            if (missing.isNotEmpty()) " Чего нет в справочнике — найдите поиском." else "",
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (found.isNotEmpty() && !found.all(isOnPlate)) {
            FilledTonalButton(onClick = { onTakeAll(found) }, modifier = Modifier.weight(1f).height(48.dp)) {
                Text(
                    when {
                        !plateEmpty -> "Заменить тарелку"
                        found.size == 1 -> "Взять это"
                        else -> "Взять всё"
                    },
                )
            }
        }
        OutlinedButton(onClick = onAsk, modifier = Modifier.weight(1f).height(48.dp)) { Text("Ещё раз") }
    }
}

/** Описание фото от Gemini Nano (по-английски — так модель отвечает). */
@Composable
private fun Caption(text: String) {
    Text(
        "«$text»",
        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun megabytes(bytes: Long): String = if (bytes >= 1_000_000_000) {
    "${fmt1(bytes / 1_000_000_000.0)} ГБ"
} else {
    "${fmtInt(bytes / 1_000_000.0)} МБ"
}
