package app.porcia.ui.nutrients

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.food.FoodDataSource
import app.porcia.domain.food.NormKind
import app.porcia.domain.food.NutrientAnalysis
import app.porcia.domain.food.NutrientGroup
import app.porcia.domain.food.NutrientIntake
import app.porcia.domain.food.NutrientLine
import app.porcia.domain.food.NutrientNorms
import app.porcia.domain.food.NutrientReport
import app.porcia.domain.food.NutrientStatus
import app.porcia.domain.food.Nutrient
import app.porcia.ui.components.Meter
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.fmtDay
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtShortDate
import app.porcia.ui.theme.ScreenTitle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

enum class NutrientPeriod(val title: String, val days: Long) {
    DAY("День", 1),
    WEEK("7 дней", 7),
}

data class NutrientsUi(val day: LocalDate, val period: NutrientPeriod, val report: NutrientReport)

@OptIn(ExperimentalCoroutinesApi::class)
class NutrientsViewModel(private val container: AppContainer, val day: LocalDate) : ViewModel() {
    val period = MutableStateFlow(NutrientPeriod.DAY)

    val ui: StateFlow<NutrientsUi?> = period.flatMapLatest { p ->
        val from = day.minusDays(p.days - 1)
        combine(container.diary.entriesBetween(from, day), container.userProfile) { entries, profile ->
            val energy = profile?.let { NutritionCalculator.plan(it).targetKcal.toDouble() } ?: 2000.0
            val norms = NutrientNorms.forPerson(
                profile?.sex ?: app.porcia.domain.Sex.FEMALE,
                profile?.age ?: 30,
                energy,
            )
            NutrientsUi(
                day,
                p,
                NutrientAnalysis.report(entries.map { NutrientIntake(it.epochDay, it.kcal, it.micros) }, norms),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/**
 * Витамины, минералы, жирные кислоты и кофеин за день или в среднем за 7 дней — против норм EFSA и ВОЗ.
 * Если состав части еды неизвестен («только калории», свои продукты без состава), это сказано прямо,
 * а оценку по нутриенту с малым покрытием не ставим.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NutrientsScreen(vm: NutrientsViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Витамины и минералы", style = ScreenTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SegmentedChoice(NutrientPeriod.entries, period, { it.title }, { vm.period.value = it })
                val u = ui
                if (u != null) {
                    NoteText(
                        if (u.period == NutrientPeriod.DAY) {
                            fmtDay(u.day).replaceFirstChar { it.uppercase() }
                        } else {
                            "${fmtShortDate(u.day.minusDays(6))} — ${fmtShortDate(u.day)}, в среднем за день с записями"
                        },
                        Modifier.padding(top = 8.dp),
                    )
                }
            }
            val u = ui ?: return@LazyColumn
            val r = u.report
            if (r.isEmpty) {
                item {
                    SectionCard {
                        Text("Записей нет", style = MaterialTheme.typography.titleMedium)
                        NoteText(
                            "Добавьте еду в дневник — здесь появятся витамины, минералы, жирные кислоты и кофеин. " +
                                "Больше всего данных у продуктов из справочника и блюд, найденных по фото.",
                            Modifier.padding(top = 4.dp),
                        )
                    }
                }
                return@LazyColumn
            }
            item { SummaryCard(r) }
            NutrientGroup.entries.forEach { group ->
                item(key = group.name) { GroupCard(group, r.lines.filter { it.nutrient.group == group }) }
            }
            item { SourcesCard() }
        }
    }
}

@Composable
private fun SummaryCard(r: NutrientReport) {
    SectionCard(title = "Главное") {
        val coverage = (r.coverage * 100).roundToInt()
        CoverageNote(coverage)
        val gaps = r.gaps.take(3)
        val excess = r.excess
        if (gaps.isEmpty() && excess.isEmpty()) {
            Text(
                "По известным данным всё в норме.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        if (excess.isNotEmpty()) {
            Text("Больше нормы", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            excess.forEach { l ->
                Text(
                    "${l.nutrient.title}: ${amount(l.value)} ${l.nutrient.unit} — ${limitText(l)}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (gaps.isNotEmpty()) {
            Text("Чего не хватает", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            gaps.forEach { l ->
                Column(Modifier.padding(top = 6.dp)) {
                    Text(
                        "${l.nutrient.title}: ${percent(l)} нормы",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    NutrientNorms.sourcesOf[l.nutrient]?.let { NoteText("Где взять: $it") }
                }
            }
        }
    }
}

@Composable
private fun CoverageNote(coverage: Int) {
    NoteText(
        when {
            coverage >= 90 -> "Состав известен почти для всей еды — оценке можно доверять."
            coverage >= 50 -> "Состав известен для $coverage% калорий: остальное — «только калории» или продукты без состава. " +
                "Реальные цифры немного выше."
            else -> "Состав известен только для $coverage% калорий — цифры заметно занижены. Больше данных у продуктов " +
                "из справочника и блюд по фото."
        },
    )
}

@Composable
private fun GroupCard(group: NutrientGroup, lines: List<NutrientLine>) {
    SectionCard(title = group.title) {
        lines.forEachIndexed { i, line ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NutrientRow(line)
        }
    }
}

@Composable
private fun NutrientRow(l: NutrientLine) {
    var open by rememberSaveable(l.nutrient.key) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val color = statusColor(l.status)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { open = !open }
            .semantics { stateDescription = if (open) "раскрыто" else "свёрнуто" }
            .padding(vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(l.nutrient.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueText(l), style = MaterialTheme.typography.titleSmall)
        }
        if (l.norm.kind != NormKind.INFO && l.enoughData) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Meter((l.fraction ?: 0.0).toFloat().coerceIn(0f, 1f), color, Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                StatusLabel(l.status)
            }
        } else if (!l.enoughData) {
            NoteText("Мало данных: состав известен для ${(l.coverage * 100).roundToInt()}% калорий", Modifier.padding(top = 2.dp))
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 6.dp)) {
                NoteText(l.norm.note)
                if (l.status == NutrientStatus.LOW || l.status == NutrientStatus.CLOSE) {
                    NutrientNorms.sourcesOf[l.nutrient]?.let { NoteText("Где взять: $it", Modifier.padding(top = 4.dp)) }
                }
                l.norm.upper?.let {
                    NoteText("Верхний безопасный уровень: ${amount(it)} ${l.nutrient.unit} в день.", Modifier.padding(top = 4.dp))
                }
                Text(
                    "Источник: ${l.norm.sources}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** Цвет полосы дублируется словом рядом — оценка не передаётся только цветом. */
@Composable
private fun StatusLabel(status: NutrientStatus) {
    if (status == NutrientStatus.NONE) return
    val cs = MaterialTheme.colorScheme
    val (bg, fg, icon) = when (status) {
        NutrientStatus.GOOD -> Triple(cs.tertiaryContainer, cs.onTertiaryContainer, Icons.Outlined.Check)
        NutrientStatus.CLOSE -> Triple(cs.secondaryContainer, cs.onSecondaryContainer, Icons.Outlined.Info)
        NutrientStatus.LOW -> Triple(cs.surfaceContainerHighest, cs.onSurface, Icons.Outlined.Info)
        else -> Triple(cs.errorContainer, cs.onErrorContainer, Icons.Outlined.WarningAmber)
    }
    Pill(status.label, icon, bg, fg)
}

@Composable
private fun Pill(text: String, icon: ImageVector, bg: Color, fg: Color) {
    Row(
        Modifier.clip(CircleShape).background(bg).padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@Composable
private fun statusColor(s: NutrientStatus): Color {
    val cs = MaterialTheme.colorScheme
    return when (s) {
        NutrientStatus.GOOD -> cs.tertiary
        NutrientStatus.CLOSE -> cs.secondary
        NutrientStatus.LOW -> cs.outline
        NutrientStatus.OVER, NutrientStatus.ABOVE_UPPER -> cs.error
        NutrientStatus.NONE -> cs.outline
    }
}

@Composable
private fun SourcesCard() {
    SectionCard(title = "Откуда данные") {
        NoteText(
            "Нормы — EFSA (Европейское агентство по безопасности пищевых продуктов, Dietary Reference Values) и ВОЗ: " +
                "соль, калий, насыщенные жиры, сахара, алкоголь. Для взрослых; при беременности, кормлении, болезнях " +
                "нормы другие — их назначает врач.",
        )
        Spacer(Modifier.height(8.dp))
        FoodDataSource.entries.forEach { NoteText("${it.short}: ${it.credit}", Modifier.padding(top = 4.dp)) }
        NoteText(
            "Open Food Facts: данные покупателей, лицензия ODbL. Кофеин для кофе, чая, колы и шоколада оценён по типу напитка.",
            Modifier.padding(top = 4.dp),
        )
    }
}

private fun valueText(l: NutrientLine): String {
    val v = "${amount(l.value)} ${l.nutrient.unit}"
    val a = l.norm.amount ?: return v
    return when (l.norm.kind) {
        NormKind.AIM -> "$v из ${amount(a)}"
        NormKind.LIMIT -> "$v / до ${amount(a)}"
        NormKind.INFO -> v
    }
}

private fun percent(l: NutrientLine): String = "${((l.fraction ?: 0.0) * 100).roundToInt()}%"

private fun limitText(l: NutrientLine): String = when (l.status) {
    NutrientStatus.ABOVE_UPPER -> "выше безопасного уровня ${amount(l.norm.upper ?: 0.0)} ${l.nutrient.unit}"
    else -> "норма до ${amount(l.norm.amount ?: 0.0)} ${l.nutrient.unit}"
}

private val symbols = DecimalFormatSymbols(Locale.forLanguageTag("ru")).apply { groupingSeparator = ' ' }
private val f0 = DecimalFormat("#,##0", symbols)
private val f1 = DecimalFormat("0.#", symbols)
private val f2 = DecimalFormat("0.##", symbols)

/** Количество с разумной точностью: 1 450 мг, 12,5 г, 0,83 мг. */
fun amount(v: Double): String = when {
    v >= 100 -> f0.format(v)
    v >= 10 -> f1.format(v)
    else -> f2.format(v)
}

/** Короткая строка для дневника: клетчатка, натрий, кофеин — то, что чаще всего важно. */
fun diaryNutrientsLine(r: NutrientReport): String = listOfNotNull(
    r.line(Nutrient.FIBER)?.takeIf { it.enoughData }?.let { "клетчатка ${amount(it.value)} из ${amount(it.norm.amount ?: 25.0)} г" },
    r.line(Nutrient.SODIUM)?.takeIf { it.enoughData }?.let { "натрий ${amount(it.value)} мг" },
    r.line(Nutrient.CAFFEINE)?.takeIf { it.value > 0 }?.let { "кофеин ${fmtInt(it.value)} мг" },
).joinToString(" · ").replaceFirstChar { it.uppercase() }
