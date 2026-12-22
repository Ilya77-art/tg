package app.porcia.ui.diary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.domain.NutritionPlan
import app.porcia.domain.food.Spread
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.LocalDataColors
import kotlin.math.abs

private val BigNumber = TextStyle(
    fontFamily = Golos, fontSize = 62.sp, fontWeight = FontWeight.Medium,
    letterSpacing = (-2).sp, fontFeatureSettings = "tnum",
)

/** Шкала показывает съеденную долю. Превышение видно числом, длина шкалы ограничена 100%. */
@Composable
private fun EnergyScale(energy: DayArc, ring: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val accent = if (energy.eaten > energy.target) cs.secondary else cs.primary
    val empty = cs.outlineVariant
    val ticks = if (ring) 60 else 80
    val progress = energy.fraction * ticks
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            repeat(ticks) { i ->
                val ink = lerp(empty, accent, (progress - i).coerceIn(0f, 1f))
                val length = (if (i % 5 == 0) 14.dp else 9.dp).toPx()
                if (ring) {
                    rotate(360f * i / ticks) {
                        drawLine(ink, Offset(center.x, 1.dp.toPx()), Offset(center.x, length), 2.4.dp.toPx(), StrokeCap.Round)
                    }
                } else {
                    val x = (i + 0.5f) * size.width / ticks
                    drawLine(ink, Offset(x, size.height - length), Offset(x, size.height), 1.8.dp.toPx())
                }
            }
        }
        if (ring) {
            BasicText(
                "${energy.percent}%", Modifier.fillMaxWidth(0.61f), maxLines = 1,
                style = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 22.sp,
                    textAlign = TextAlign.Center, color = cs.primary, fontFeatureSettings = "tnum"),
                autoSize = TextAutoSize.StepBased(12.sp, 22.sp, 0.5.sp),
            )
        }
    }
}

/** Одни данные и одно переключение «съедено / осталось» в обоих видах. */
@Composable
internal fun DaySummary(ui: DiaryUi, plan: NutritionPlan, eaten: Boolean, ring: Boolean, onToggle: () -> Unit) {
    val data = LocalDataColors.current
    val values = dayArcs(ui, plan, data.kcal, data.protein, data.fat, data.carbs)
    val left = plan.targetKcal - ui.kcal
    val title = if (eaten) "Съедено" else if (left < 0) "Сверх цели" else "Осталось"
    val range = remember(ui.entries) { Spread.range(ui.entries.map { it.kcal to it.spread }) }
    val approx = if (range == null) "" else "≈"
    val main = approx + fmtInt(if (eaten) ui.kcal else abs(left))
    val target = fmtInt(plan.targetKcal)
    val subtitle = if (eaten) {
        (if (left < 0) "Сверх цели " else "Осталось ") + approx + fmtInt(abs(left)) + " ккал"
    } else "Съедено $approx${fmtInt(ui.kcal)} из $target"
    val spoken = buildString {
        append("$title $main ккал. $subtitle. Цель $target ккал.")
        range?.let { append(" По оценке съедено от ${fmtInt(it.first)} до ${fmtInt(it.last)} ккал.") }
        values.drop(1).forEach { append(" ${it.name} ${fmtInt(it.eaten)} из ${fmtInt(it.target)} г.") }
    }
    val cs = MaterialTheme.colorScheme
    val energy = values.first()
    val scale = LocalDensity.current.fontScale
    Column(
        Modifier.fillMaxWidth()
            .clickable(onClick = onToggle)
            .clearAndSetSemantics {
                contentDescription = spoken
                onClick(if (eaten) "Показать остаток" else "Показать съеденное") { onToggle(); true }
            }.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant)
                Row(verticalAlignment = Alignment.Bottom) {
                    BasicText(
                        main, Modifier.weight(1f, fill = false), style = BigNumber.copy(color = cs.onSurface),
                        autoSize = TextAutoSize.StepBased(22.sp, 62.sp, 1.sp), maxLines = 1,
                    )
                    Text("ккал", modifier = Modifier.padding(start = 8.dp, bottom = 9.dp),
                        fontFamily = Golos, fontWeight = FontWeight.Medium, fontSize = 20.sp,
                        color = cs.onSurfaceVariant)
                }
                Text(if (eaten) "$subtitle · Цель $target" else subtitle, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            if (ring) {
                Spacer(Modifier.width(10.dp))
                EnergyScale(energy, true, Modifier.size(if (scale > 1.2f) 84.dp else 105.dp))
            }
        }
        if (!ring) EnergyScale(energy, false, Modifier.padding(top = 12.dp).fillMaxWidth().height(15.dp))
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(17.dp)) {
            values.drop(1).forEach { item ->
                Column(Modifier.weight(1f)) {
                    Text(item.name, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.padding(top = 2.dp)) {
                        Text(fmtInt(item.eaten), color = cs.onSurface,
                            modifier = Modifier.alignByBaseline(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(" / ${fmtInt(item.target)} г", style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant, modifier = Modifier.alignByBaseline())
                    }
                    Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(cs.outlineVariant)) {
                        Box(Modifier.fillMaxWidth(item.fraction).fillMaxHeight().clip(CircleShape).background(item.color))
                    }
                }
            }
        }
    }
}
