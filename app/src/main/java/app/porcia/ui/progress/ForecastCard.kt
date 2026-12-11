package app.porcia.ui.progress

import app.porcia.ui.components.PlateIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoGraph
import app.porcia.ui.theme.LocalHues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.data.Insights
import app.porcia.domain.DatedValue
import app.porcia.domain.GoalType
import app.porcia.domain.Milestone
import app.porcia.domain.NutritionCalculator
import app.porcia.ui.components.ChartSeries
import app.porcia.ui.components.KeyValueRow
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.ReferenceLine
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SeriesStyle
import app.porcia.ui.components.TimeSeriesChart
import app.porcia.ui.fmt1
import app.porcia.ui.fmtDate
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.fmtKg
import app.porcia.ui.fmtShortDate
import app.porcia.ui.fmtSigned
import app.porcia.ui.theme.LocalDataColors
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Сколько недель истории показывать слева от прогноза. */
private const val HISTORY_WEEKS = 8L

/** Дальше года прогноз не рисуем: слишком много может измениться. */
private const val MAX_WEEKS_AHEAD = 52L

/**
 * Прогноз веса: при питании по норме (пунктир на графике), по текущему темпу (дата и разброс),
 * вехи по пути к цели, состав тела у цели и реальный расход с кнопкой «Уточнить норму».
 */
@Composable
internal fun ForecastCard(
    i: Insights,
    smoothed: List<DatedValue>,
    onCalibrate: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val data = LocalDataColors.current
    val today = i.today
    val target = i.profile.targetWeightKg
    val projection = i.projection
    val atGoal = i.plan.goal == GoalType.MAINTAIN

    SectionCard(modifier, title = "Прогноз", icon = Icons.Outlined.AutoGraph, hue = LocalHues.current.saffron) {
        if (!atGoal) {
            val end = minOf(projection.goalDate ?: today.plusWeeks(26), today.plusWeeks(MAX_WEEKS_AHEAD))
            val from = maxOf(today.minusWeeks(HISTORY_WEEKS), smoothed.firstOrNull()?.date ?: today)
            val history = smoothed.filter { !it.date.isBefore(from) }
            val ahead = projection.points.filter { !it.date.isAfter(end) }.let { pts ->
                val last = pts.lastOrNull()
                if (last != null && last.date.isBefore(end)) pts + DatedValue(end, projection.weightAt(end) ?: last.value) else pts
            }
            TimeSeriesChart(
                series = listOf(
                    ChartSeries("Среднее за 7 дней", data.series1, history, SeriesStyle.LINE),
                    ChartSeries("По норме", data.series1, ahead, SeriesStyle.DASHED),
                ),
                from = from,
                to = end.plusDays(maxOf(3L, ChronoUnit.DAYS.between(from, end) / 30)),
                valueFormat = { fmtKg(it) },
                tickFormat = { fmt1(it) },
                // Справа к цели подходит пунктир — подпись цели слева, там линия веса высоко.
                reference = ReferenceLine(target, "Цель ${fmtKg(target)}", labelAtStart = true),
                contentDescription = "Прогноз веса при питании по норме: сейчас ${fmtKg(i.profile.weightKg)}" +
                    (projection.goalDate?.let { ", цель ${fmtKg(target)} — к ${fmtDate(it)}" } ?: "") + ".",
            )
            Spacer(Modifier.height(8.dp))
        }

        if (atGoal) {
            NoteText(
                "Вы на целевом весе — норма рассчитана на удержание: ${fmtKcal(i.plan.targetKcal)} в день. " +
                    "Если вес уйдёт больше чем на 1–2 кг, приложение снова посчитает дефицит.",
            )
        } else {
            projection.goalDate?.let { date ->
                KeyValueRow(
                    "По норме — цель",
                    fmtDate(date),
                    hint = "через ${weeks(today, date)}, если есть около ${fmtKcal(i.plan.targetKcal)} в день",
                )
            } ?: KeyValueRow(
                "По норме — цель",
                "дольше 2 лет",
                hint = "Проверьте цель и темп в профиле: при такой норме вес почти не меняется.",
            )
            TrendRow(i)
            listOf(4L, 12L).forEach { w ->
                val date = today.plusWeeks(w)
                if (projection.goalDate == null || date.isBefore(projection.goalDate)) {
                    projection.weightAt(date)?.let { kg ->
                        KeyValueRow("Через $w ${if (w == 4L) "недели" else "недель"}", "≈ ${fmtKg(kg)}")
                    }
                }
            }
            projection.bodyFatAtGoal?.let { fat ->
                KeyValueRow(
                    "Жир у цели",
                    "≈ ${fmt1(fat)} %",
                    hint = "Часть потерь — не жир, а мышцы и вода. Белок по норме и силовые 2–3 раза в неделю " +
                        "сохраняют мышцы — тогда жира уйдёт больше.",
                )
            }
        }

        if (projection.milestones.isNotEmpty()) {
            Subtitle("Вехи")
            projection.milestones.forEach { MilestoneRow(it) }
        }

        Subtitle("Реальный расход")
        ExpenditureBlock(i, onCalibrate, onReset)
    }
}

@Composable
private fun TrendRow(i: Insights) {
    val t = i.trend
    val today = i.today
    when {
        t == null -> KeyValueRow(
            "По текущему темпу",
            "—",
            hint = "Нужно 3+ взвешивания за неделю и больше — тогда появится прогноз по факту.",
        )
        t.date == null -> KeyValueRow(
            "По текущему темпу",
            "не к цели",
            hint = "Сейчас ${fmtSigned(t.kgPerWeek, "кг/нед")} — при таком темпе цели не достичь. " +
                "Сверьте записи с нормой или уточните норму ниже.",
        )
        else -> {
            val range = if (t.earliest != null && t.latest != null && t.earliest != t.latest) {
                "вероятно, ${fmtShortDate(t.earliest)} — ${fmtShortDate(t.latest)}; "
            } else if (t.earliest != null && t.latest == null) {
                "не раньше ${fmtShortDate(t.earliest)}; "
            } else {
                ""
            }
            KeyValueRow(
                "По текущему темпу",
                fmtDate(t.date),
                hint = "${range}темп ${fmtSigned(t.kgPerWeek, "кг/нед")}, через ${weeks(today, t.date)}",
            )
        }
    }
}

@Composable
private fun MilestoneRow(m: Milestone) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(m.title, style = MaterialTheme.typography.bodyMedium)
            Text(fmtKg(m.weightKg), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (m.reached) {
            Icon(PlateIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("достигнуто", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.tertiary)
        } else {
            Text(m.date?.let { fmtShortDate(it) } ?: "—", style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ExpenditureBlock(i: Insights, onCalibrate: () -> Unit, onReset: () -> Unit) {
    val e = i.expenditure
    val current = i.stored.tdeeCalibration
    if (e == null) {
        NoteText(
            "Формулы ошибаются на 10–15% у конкретного человека. Когда наберётся 10+ дней записей еды за последние " +
                "4 недели и 4+ взвешивания, приложение посчитает ваш настоящий расход. Первые 2 недели не учитываются: " +
                "в начале уходит вода, и вес падает быстрее жира.",
        )
    } else {
        KeyValueRow(
            "По вашим данным",
            fmtKcal(e.kcal),
            hint = "Ели в среднем ${fmtKcal(e.avgIntake)} (${e.loggedDays} дн. с записями), вес ${fmtSigned(e.kgPerWeek, "кг/нед")}. " +
                "По формуле — ${fmtKcal(e.formulaKcal)}.",
        )
        val diff = e.calibration - current
        if (abs(diff) >= 0.02) {
            val newTarget = NutritionCalculator.plan(i.profile.copy(tdeeCalibration = e.calibration), i.today).targetKcal
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Норма станет ${fmtKcal(newTarget)} вместо ${fmtInt(i.plan.targetKcal)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                FilledTonalButton(onClick = onCalibrate) { Text("Уточнить норму") }
            }
        } else {
            NoteText("Норма уже совпадает с вашими данными.")
        }
    }
    if (current != 1.0) {
        val pct = ((current - 1) * 100).roundToInt()
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Сейчас норма уточнена${i.calibratedOn?.let { " ${fmtShortDate(it)}" } ?: ""}: " +
                    when {
                        pct > 0 -> "+$pct% к формуле"
                        pct < 0 -> "−${-pct}% к формуле"
                        else -> "почти как по формуле"
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            TextButton(onClick = onReset) { Text("Сбросить") }
        }
    }
}

@Composable
private fun Subtitle(text: String) {
    HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(4.dp))
}

private fun weeks(from: LocalDate, to: LocalDate): String {
    val days = ChronoUnit.DAYS.between(from, to)
    if (days < 14) return "$days дн."
    val w = (days / 7.0).roundToInt()
    if (w < 9) return "$w нед."
    val m = (days / 30.4).roundToInt()
    return "$m мес."
}
