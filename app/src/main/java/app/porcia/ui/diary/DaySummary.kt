package app.porcia.ui.diary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import app.porcia.R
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
    fontFamily = Golos, fontSize = 56.sp, fontWeight = FontWeight.Bold,
    letterSpacing = (-2).sp, fontFeatureSettings = "tnum",
)

/** Шкала показывает съеденную долю. Превышение видно числом, длина шкалы ограничена 100%. */
@Composable
private fun EnergyScale(energy: DayArc, ring: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val accent = if (energy.eaten > energy.target) cs.secondary else cs.primary
    val empty = cs.outlineVariant
    val ticks = if (ring) 40 else 72
    val progress = energy.fraction * ticks
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            repeat(ticks) { i ->
                val ink = lerp(empty, accent, (progress - i).coerceIn(0f, 1f))
                val length = (if (i % 5 == 0) 10.dp else 7.dp).toPx()
                if (ring) {
                    rotate(360f * i / ticks) {
                        drawLine(ink, Offset(center.x, 1.dp.toPx()), Offset(center.x, length), 2.dp.toPx(), StrokeCap.Round)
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
                style = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
                    textAlign = TextAlign.Center, color = cs.primary, fontFeatureSettings = "tnum"),
                autoSize = TextAutoSize.StepBased(12.sp, 18.sp, 0.5.sp),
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
    val dark = cs.background.luminance() < 0.4f
    val paper = if (dark) Color(0xFF293C27) else Color(0xFFE0ECB5)
    val quiet = cs.onSurface.copy(alpha = .8f)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(22.dp)).background(paper)
            .clickable(onClick = onToggle)
            .clearAndSetSemantics {
                contentDescription = spoken
                onClick(if (eaten) "Показать остаток" else "Показать съеденное") { onToggle(); true }
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val art = (maxWidth * .42f).coerceAtMost(154.dp)
            Image(painterResource(R.drawable.print_citrus), null,
                Modifier.align(Alignment.TopEnd).size(art, 124.dp).offset(x = 12.dp, y = (-5).dp).requiredSize(art))
            if (ring) EnergyScale(energy, true,
                Modifier.align(Alignment.BottomEnd).padding(end = 14.dp).size(64.dp)
                    .clip(CircleShape).background(cs.background).padding(5.dp))
            Column(Modifier.padding(start = 18.dp, end = art - 6.dp, top = 14.dp, bottom = 10.dp)) {
                Text(title, fontFamily = Golos, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = cs.onSurface)
                BasicText(
                    "$main ккал", Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    style = BigNumber.copy(color = cs.onSurface, letterSpacing = (-1.6).sp),
                    autoSize = TextAutoSize.StepBased(21.sp, 51.sp, .5.sp), maxLines = 1,
                )
                Text(if (eaten) "$subtitle · Цель $target" else subtitle, style = MaterialTheme.typography.bodyMedium, color = quiet)
            }
        }
        if (!ring) EnergyScale(energy, false, Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(13.dp))
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 11.dp, bottom = 16.dp)) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(cs.onSurface.copy(alpha = .15f)))
            Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                values.drop(1).forEach { item ->
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = quiet, style = MaterialTheme.typography.bodySmall)
                        BasicText(
                            "${fmtInt(item.eaten)} / ${fmtInt(item.target)} г",
                            style = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, color = cs.onSurface),
                            autoSize = TextAutoSize.StepBased(11.sp, 16.sp, .5.sp), maxLines = 1,
                        )
                        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(5.dp).clip(CircleShape)
                            .background(cs.onSurface.copy(alpha = .13f))) {
                            Box(Modifier.fillMaxWidth(item.fraction).fillMaxHeight().clip(CircleShape).background(item.color))
                        }
                    }
                }
            }
        }
    }
}
