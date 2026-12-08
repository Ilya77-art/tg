package app.porcia.ui.photo

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.data.vision.FoodModelStore
import app.porcia.data.vision.ModelState
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.TabularNumbers

private fun mb(bytes: Long) = (bytes / FoodModelStore.MB).toString()

/**
 * Модель распознавания еды: скачать, ход загрузки, ожидание Wi-Fi. Когда модель готова — ничего
 * не показывает ([compactReady] = false) или одну строку для настроек.
 */
@Composable
fun FoodModelCard(
    state: ModelState,
    onDownload: (wifiOnly: Boolean) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Распознавание по фото",
) {
    if (state is ModelState.Ready) return
    SectionCard(
        modifier.animateContentSize(PorciaMotion.spatial()),
        title = title,
        icon = Icons.Outlined.CloudDownload,
        hue = LocalHues.current.berry,
    ) {
        when (state) {
            is ModelState.Missing -> {
                val total = mb(state.total)
                NoteText(
                    if (state.bytes > 0) {
                        "Модель скачана на ${mb(state.bytes)} из $total МБ — продолжим с того же места."
                    } else {
                        "Нужна модель распознавания: $total МБ, скачивается один раз и остаётся после обновлений. " +
                            "Сами фото в интернет не уходят — их разбирает телефон."
                    },
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = { onDownload(true) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("Скачать по Wi-Fi")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onDownload(false) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("Скачать сейчас, по любой сети")
                }
            }

            is ModelState.Waiting -> {
                Progress(state.bytes, state.total, waiting = true)
                NoteText(
                    if (state.wifiOnly) "Ждём Wi-Fi: загрузка начнётся сама." else "Ждём связь: загрузка продолжится сама.",
                    Modifier.padding(top = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state.wifiOnly) TextButton(onClick = { onDownload(false) }) { Text("Качать по мобильной сети") }
                    TextButton(onClick = onCancel) { Text("Отменить") }
                }
            }

            is ModelState.Downloading -> {
                Progress(state.bytes, state.total, waiting = false)
                NoteText("Можно закрыть приложение — загрузка продолжится в фоне.", Modifier.padding(top = 6.dp))
                TextButton(onClick = onCancel) { Text("Отменить") }
            }

            ModelState.Ready -> Unit
        }
    }
}

@Composable
private fun Progress(bytes: Long, total: Long, waiting: Boolean) {
    val fraction = (bytes.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Text(
        "${mb(bytes)} из ${mb(total)} МБ",
        style = MaterialTheme.typography.titleMedium.merge(TabularNumbers),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Spacer(Modifier.height(8.dp))
    if (waiting && bytes == 0L) {
        LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
    } else {
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
    }
}
