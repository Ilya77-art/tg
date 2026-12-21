package app.porcia.ui.profile

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import app.porcia.ui.theme.AnimatedNumber
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.porcia.data.StoredProfile
import app.porcia.domain.ActivityLevel
import app.porcia.domain.GoalType
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.domain.PACE_OPTIONS
import app.porcia.domain.Sex
import app.porcia.domain.UserProfile
import app.porcia.domain.bmi
import app.porcia.ui.components.KeyValueRow
import app.porcia.ui.components.MacroTarget
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.fmt1
import app.porcia.ui.fmtDate
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import app.porcia.ui.plural
import app.porcia.ui.theme.LocalDataColors
import java.time.LocalDate
import kotlin.math.roundToInt

@Stable
class ProfileFormState(initial: StoredProfile?, currentWeight: Double?, bodyFat: Double? = null) {
    var sex by mutableStateOf(initial?.sex ?: Sex.FEMALE)
    var age by mutableStateOf(initial?.age?.toString() ?: "")
    var height by mutableStateOf(initial?.heightCm?.let(::clean) ?: "")
    var weight by mutableStateOf((currentWeight ?: initial?.startWeightKg)?.let(::clean) ?: "")
    var target by mutableStateOf(initial?.targetWeightKg?.let(::clean) ?: "")
    var activity by mutableStateOf(initial?.activity ?: ActivityLevel.LIGHT)
    var pace by mutableStateOf(initial?.paceKgPerWeek ?: 0.5)
    val bodyFat: Double? = bodyFat
    var showErrors by mutableStateOf(false)

    val ageValue get() = age.toIntOrNull()?.takeIf { it in 14..100 }
    val heightValue get() = parseNumber(height)?.takeIf { it in 120.0..230.0 }
    val weightValue get() = parseNumber(weight)?.takeIf { it in 30.0..300.0 }
    val targetValue get() = parseNumber(target)?.takeIf { it in 30.0..300.0 }

    fun ageError() = if (showErrors && ageValue == null) "Возраст от 14 до 100 лет" else null
    fun heightError() = if (showErrors && heightValue == null) "Рост от 120 до 230 см" else null
    fun weightError() = if (showErrors && weightValue == null) "Вес от 30 до 300 кг" else null
    fun targetError() = if (showErrors && targetValue == null) "Вес от 30 до 300 кг" else null

    val bodyValid get() = ageValue != null && heightValue != null
    val weightsValid get() = weightValue != null && targetValue != null

    fun userProfile(): UserProfile? {
        return UserProfile(
            sex = sex,
            age = ageValue ?: return null,
            heightCm = heightValue ?: return null,
            weightKg = weightValue ?: return null,
            targetWeightKg = targetValue ?: return null,
            activity = activity,
            paceKgPerWeek = pace,
            bodyFatPercent = bodyFat,
        )
    }

    fun plan(): NutritionPlan? = userProfile()?.let { NutritionCalculator.plan(it) }

    fun toStored(previous: StoredProfile?): StoredProfile? {
        val u = userProfile() ?: return null
        return StoredProfile(
            sex = u.sex,
            age = u.age,
            heightCm = u.heightCm,
            targetWeightKg = u.targetWeightKg,
            activity = u.activity,
            paceKgPerWeek = u.paceKgPerWeek,
            startWeightKg = previous?.startWeightKg ?: u.weightKg,
            startEpochDay = previous?.startEpochDay ?: LocalDate.now().toEpochDay(),
            // Поправка расхода — к коэффициенту активности: сменили активность — считаем заново.
            tdeeCalibration = previous?.takeIf { it.activity == u.activity }?.tdeeCalibration ?: 1.0,
            calibratedEpochDay = previous?.takeIf { it.activity == u.activity }?.calibratedEpochDay ?: 0L,
        )
    }

    private companion object {
        fun clean(v: Double): String = if (v % 1.0 == 0.0) v.toInt().toString() else fmt1(v)
    }
}

@Composable
fun BodyBasicsFields(state: ProfileFormState) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Пол", style = MaterialTheme.typography.labelLarge)
        SegmentedChoice(Sex.entries, state.sex, { it.title }, { state.sex = it })
        NoteText("Нужен для формул обмена веществ и процента жира.")
        Spacer(Modifier.height(4.dp))
        NumberField("Возраст", state.age, { state.age = it }, suffix = "лет", decimal = false, error = state.ageError())
        NumberField("Рост", state.height, { state.height = it }, suffix = "см", error = state.heightError())
    }
}

@Composable
fun WeightFields(state: ProfileFormState, showCurrent: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showCurrent) {
            NumberField("Текущий вес", state.weight, { state.weight = it }, suffix = "кг", error = state.weightError())
        }
        val h = state.heightValue
        val healthy = h?.let {
            val m = it / 100
            "Здоровый диапазон для вашего роста: ${fmtInt(18.5 * m * m)}–${fmtInt(24.9 * m * m)} кг (ИМТ 18,5–24,9)."
        }
        NumberField(
            "Желаемый вес",
            state.target,
            { state.target = it },
            suffix = "кг",
            error = state.targetError(),
            helper = healthy,
        )
        val w = state.weightValue
        if (w != null && h != null) {
            NoteText("Ваш ИМТ сейчас: ${fmt1(bmi(w, h))}")
        }
    }
}

@Composable
fun ActivityPicker(state: ProfileFormState) {
    Column(Modifier.selectableGroup()) {
        ActivityLevel.entries.forEachIndexed { i, level ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = state.activity == level,
                        onClick = { state.activity = level },
                        role = Role.RadioButton,
                    )
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = state.activity == level, onClick = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(level.title, style = MaterialTheme.typography.bodyLarge)
                    NoteText(level.description)
                }
            }
            if (i < ActivityLevel.entries.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun PacePicker(state: ProfileFormState) {
    val goal = state.userProfile()?.let { NutritionCalculator.goalType(it.weightKg, it.targetWeightKg) }
    if (goal == GoalType.MAINTAIN) {
        NoteText("Текущий вес совпадает с целью — рассчитаем норму для поддержания.")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (goal == GoalType.GAIN) "Темп набора" else "Темп снижения",
            style = MaterialTheme.typography.labelLarge,
        )
        SegmentedChoice(PACE_OPTIONS, state.pace, { fmt1(it).replace(",0", "") }, { state.pace = it })
        NoteText(
            "Темп указан в килограммах за неделю. Это ориентир для расчёта калорий. " +
                "Его можно менять по самочувствию и динамике веса.",
        )
    }
}

/** Итог расчёта: норма, расход, дефицит, БЖУ, срок. */
@Composable
fun PlanSummary(plan: NutritionPlan) {
    val c = LocalDataColors.current
    Column {
        Text("Ваша норма", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            AnimatedNumber(plan.targetKcal.toDouble(), { fmtInt(it) }, style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.width(8.dp))
            Text(
                "ккал в день",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        Text(plan.goal.title, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MacroTile("Белки", plan.proteinG, c.protein, Modifier.weight(1f))
            MacroTile("Жиры", plan.fatG, c.fat, Modifier.weight(1f))
            MacroTile("Углеводы", plan.carbsG, c.carbs, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        KeyValueRow("Обмен в покое", fmtKcal(plan.bmr), hint = plan.bmrMethod.title + ". " + plan.bmrMethod.description)
        KeyValueRow("Расход с активностью", fmtKcal(plan.tdee))
        when {
            plan.dailyDelta > 0 -> KeyValueRow(
                "Дефицит",
                "−${fmtKcal(plan.dailyDelta)}",
                hint = "≈ ${fmt1(plan.actualPaceKgPerWeek)} кг в неделю",
            )
            plan.dailyDelta < 0 -> KeyValueRow(
                "Профицит",
                "+${fmtKcal(-plan.dailyDelta)}",
                hint = "≈ ${fmt1(plan.actualPaceKgPerWeek)} кг в неделю",
            )
        }
        plan.weeksToGoal?.let { w ->
            KeyValueRow(
                "Ориентировочная дата цели",
                plan.goalDate?.let { fmtDate(it) } ?: "",
                hint = "Примерно через $w ${plural(w, "неделю", "недели", "недель")}" +
                    (if (w > 8) " (≈ ${(w / 4.345).roundToInt()} мес.)" else ""),
            )
        }
        plan.notes.forEach { note ->
            Spacer(Modifier.height(8.dp))
            NoteText("• $note")
        }
    }
}

/** Цель по макронутриенту плиткой: цветная полоска сверху, граммы крупно, название под ними. */
@Composable
private fun MacroTile(name: String, grams: Int, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(color.copy(alpha = 0.12f))
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(Modifier.width(20.dp).height(4.dp).clip(CircleShape).background(color))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            AnimatedNumber(grams.toDouble(), { fmtInt(it) }, style = MaterialTheme.typography.headlineSmall)
            Text(" г", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp))
        }
        Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
