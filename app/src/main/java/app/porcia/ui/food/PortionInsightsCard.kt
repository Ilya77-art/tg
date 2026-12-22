package app.porcia.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.*
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.theme.LocalHues
import java.util.Locale
import kotlin.math.roundToInt

private fun amount(v: Double) = when {
    v == 0.0 -> "0"
    v < .01 -> "<0,01"
    else -> String.format(Locale.ROOT, "%.2f", v).trimEnd('0').trimEnd('.').replace('.', ',')
}
private fun percent(v: Double) = if (v > 0 && v < .01) "<1%" else "${(v * 100).roundToInt()}%"

// NHS, Vitamins and minerals / Good foods to help your digestion.
// WHO, Healthy diet. NIH ODS, Vitamin C — Health Professional Fact Sheet.
private fun insight(n: Nutrient) = when (n) {
    Nutrient.CALCIUM -> "Кальций нужен для костей и сокращения мышц · NHS"
    Nutrient.IRON -> "Витамин C помогает усваивать железо из растений. К чечевице можно добавить сладкий перец · NIH"
    Nutrient.VIT_C -> "Витамин C участвует в образовании коллагена и помогает усваивать железо из растений · NIH"
    Nutrient.FIBER -> "Клетчатка помогает работе кишечника. Её можно получать из разных продуктов в течение дня · NHS"
    Nutrient.SODIUM -> "Избыток натрия связан с повышенным давлением. Сравните соль в одинаковых порциях · ВОЗ"
    Nutrient.SUGARS -> "Сахара из молока и цельных фруктов тоже попадают в эту строку. По ней нельзя вычислить свободные сахара · ВОЗ"
    Nutrient.SAT_FAT -> "Для сравнения продуктов посмотрите, сколько насыщенных жиров приходится на привычную порцию · ВОЗ"
    else -> null
}

@Composable
internal fun PortionInsightsCard(productId: String, grams: Double?, micros: Nutrients,
    day: NutrientReport?, focus: Nutrient?, onFocus: (Nutrient?) -> Unit) {
    if (grams == null || grams !in 0.1..10000.0 || (micros.isEmpty && focus == null)) return
    var more by rememberSaveable(productId) { mutableStateOf(false) }
    var selected by rememberSaveable(productId) { mutableStateOf<String?>(null) }
    val lines = remember(micros, grams, day, focus) { portionLines(micros, grams, day, focus) }
    val cs = MaterialTheme.colorScheme
    val hues = LocalHues.current
    SectionCard(title = "Что даст порция", icon = PlateIcons.Advice, hue = hues.sage) {
        NoteText("${amount(grams)} г · нажмите на показатель, чтобы узнать подробности")
        if (focus != null && micros[focus] == null) {
            TextButton(onClick = { onFocus(null) }) { Text("${focus.title} · нет данных · открепить") }
        }
        (if (more) lines else lines.take(3)).forEach { line ->
            val n = line.nutrient
            val color = if (line.limiting) hues.clay.content else cs.primary
            val norm = line.day?.norm
            val suffix = if (line.limiting) "от предела" else "от ориентира"
            val opened = selected == n.key
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Подробнее о показателе") {
                selected = if (opened) null else n.key
            }.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text((if (n == focus) "★  " else "") + (if (n == Nutrient.SAT_FAT) "Насыщенные жиры" else n.title),
                        Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text("${amount(line.portion)} ${n.unit}", style = MaterialTheme.typography.titleMedium, color = color)
                }
                line.share?.let { share ->
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)).background(cs.surfaceVariant)) {
                        if (share > 0) Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f,1f)).fillMaxHeight().background(color))
                    }
                    val result = line.projected
                    val measure = when {
                        !line.hasEntries -> ""
                        result != null -> " · за день ${amount(line.day!!.value)} → ${amount(result)} ${n.unit}"
                        else -> " · данные в ${line.day!!.knownEntries} из ${line.day.totalEntries} записей"
                    }
                    NoteText("${percent(share)} $suffix$measure")
                }
                if (n == Nutrient.SODIUM) NoteText("Эквивалент соли ≈ ${amount(line.portion * .0025)} г")
                if (n == Nutrient.SUGARS) NoteText("Все сахара вместе. Доля добавленного сахара неизвестна.")
                if (opened) {
                    insight(n)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    line.reference?.let { target ->
                        NoteText((if (line.limiting) "Дневной предел" else "Ориентир на день") +
                            " · ${amount(target)} ${n.unit} · ${norm?.sources.orEmpty()}")
                    }
                    if (line.hasEntries && !line.fullDay) NoteText("Показатель есть не у всех блюд. Итог дня пока неизвестен.")
                    NutrientNorms.sourcesOf[n]?.substringBefore(';')?.let { NoteText("Другие источники — $it") }
                    TextButton(onClick = { onFocus(if (focus == n) null else n); selected = null }) {
                        Text(if (focus == n) "Открепить" else "Показывать первым в продуктах")
                    }
                }
            }
        }
        if (lines.size > 3) TextButton(onClick = { more = !more }, modifier = Modifier.fillMaxWidth()) {
            Text(if (more) "Свернуть" else "Все показатели · ${lines.size}")
        }
        if (day != null && lines.any { it.share != null }) {
            NoteText("Ориентиры для взрослых по профилю. Беременность и кормление не учтены.")
        }
    }
}
