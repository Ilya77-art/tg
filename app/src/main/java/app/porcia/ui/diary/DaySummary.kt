package app.porcia.ui.diary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.R
import app.porcia.domain.NutritionPlan
import app.porcia.domain.food.Spread
import app.porcia.ui.fmtInt
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.LocalDataColors
import kotlin.math.abs

private val Forest = Color(0xFF0C331D)
private val Sage = Color(0xFFD9E2C2)

@Composable
private fun Figure(label: String, size: Int, modifier: Modifier = Modifier, bold: Boolean = false) {
    BasicText(
        label,
        modifier,
        style = TextStyle(
            fontFamily = Golos, fontSize = size.sp, color = Forest,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            fontFeatureSettings = "tnum",
        ),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = minOf(11, size).sp, maxFontSize = size.sp, stepSize = 0.5.sp),
    )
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
    Column(
        Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            .fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sage)
            .clickable(onClick = onToggle)
            .clearAndSetSemantics {
                contentDescription = spoken
                onClick(if (eaten) "Показать остаток" else "Показать съеденное") { onToggle(); true }
            },
    ) {
        if (ring) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                val energy = values.first()
                Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.matchParentSize().padding(6.dp)) {
                        val pen = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
                        drawCircle(Forest.copy(alpha = 0.12f), style = pen)
                        if (energy.fraction > 0) drawArc(
                            if (left < 0) Color(0xFFA64725) else Forest, -90f, 360f * energy.fraction, false, style = pen,
                        )
                    }
                    Column(Modifier.widthIn(max = 86.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Figure(title, 13)
                        Figure(main, 26, bold = true)
                        Figure("ккал", 13)
                    }
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Figure("Цель $target ккал", 16, bold = true)
                    values.drop(1).forEach { item ->
                        Column {
                            Figure("${item.name}  ${fmtInt(item.eaten)} / ${fmtInt(item.target)} г", 14)
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Forest.copy(alpha = 0.12f))) {
                                Box(Modifier.fillMaxWidth(item.fraction).fillMaxHeight().clip(CircleShape).background(item.color))
                            }
                        }
                    }
                }
            }
            Figure(subtitle, 15, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 14.dp))
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val photoHeight = (maxWidth * 0.38f).coerceIn(118.dp, 192.dp)
                Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(0.455f).height(photoHeight)) {
                    Image(
                        painterResource(R.drawable.diary_salad), null,
                        Modifier.matchParentSize(), contentScale = ContentScale.Crop, alignment = Alignment.CenterStart,
                    )
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to Sage, 0.08f to Color.Transparent)))
                }
                Column(
                    Modifier.fillMaxWidth(0.55f).heightIn(min = photoHeight).padding(start = 16.dp, end = 2.dp, top = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Figure(title, 18)
                    Figure("$main ккал", 37, bold = true)
                    Spacer(Modifier.height(3.dp))
                    Figure(subtitle, 15)
                    if (eaten) Figure("Цель $target ккал", 13)
                }
            }
            Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(1.dp).background(Forest.copy(alpha = 0.14f)))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                values.drop(1).forEachIndexed { index, item ->
                    if (index > 0) Box(Modifier.width(1.dp).height(20.dp).background(Forest.copy(alpha = 0.15f)))
                    Box(Modifier.weight(if (index == 2) 1.24f else 1f).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                        Figure("${item.name}  ${fmtInt(item.eaten)} г", 15, bold = true)
                    }
                }
            }
        }
    }
}
