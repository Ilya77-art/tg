package app.porcia.ui.food

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.porcia.domain.food.Additive
import app.porcia.domain.food.AdditiveBook
import app.porcia.domain.food.AdditiveRisk
import app.porcia.domain.food.EfsaInfo
import app.porcia.domain.food.FactorKind
import app.porcia.domain.food.HarmBand
import app.porcia.domain.food.HarmFactor
import app.porcia.domain.food.HarmPart
import app.porcia.domain.food.HarmScore
import app.porcia.domain.food.ProductComposition
import app.porcia.ui.components.Disclosure
import app.porcia.ui.components.Meter
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion

/** Полоса вредности → оттенок: от шалфея (полезно) через шафран к глине и сливе (вредно). Рядом всегда слово. */
val HarmBand.hue: Hue
    @Composable @ReadOnlyComposable
    get() = LocalHues.current.let {
        when (this) {
            HarmBand.EXCELLENT -> it.sage
            HarmBand.GOOD -> it.mint
            HarmBand.MODERATE -> it.saffron
            HarmBand.POOR -> it.clay
            HarmBand.BAD -> it.plum
        }
    }

val AdditiveRisk.hue: Hue
    @Composable @ReadOnlyComposable
    get() = LocalHues.current.let {
        when (this) {
            AdditiveRisk.SAFE -> it.sage
            AdditiveRisk.LOW -> it.mint
            AdditiveRisk.MODERATE -> it.saffron
            AdditiveRisk.HIGH -> it.clay
            AdditiveRisk.UNRATED -> it.berry
        }
    }

/** Доля части оценки → оттенок полосы. */
@Composable
@ReadOnlyComposable
private fun shareHue(share: Float): Hue = LocalHues.current.let {
    when {
        share < 0.2f -> it.sage
        share < 0.45f -> it.saffron
        share < 0.75f -> it.clay
        else -> it.plum
    }
}

/** Оценка вредности: число 1–100 на дуге, словесная оценка, шкала, Nutri-Score и NOVA. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarmSummaryCard(score: HarmScore, modifier: Modifier = Modifier) {
    if (score.nutri == null && score.nova == null && score.additives.isEmpty()) {
        SectionCard(modifier, title = "Состав пока неизвестен", icon = PlateIcons.Shield, hue = LocalHues.current.saffron) {
            NoteText("Для общей оценки мало данных. Добавьте состав и таблицу пищевой ценности с упаковки.")
        }
        return
    }
    val hue = score.band.hue
    SectionCard(modifier, title = "Оценка состава", icon = PlateIcons.Shield, hue = hue) {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = "Оценка состава ${score.value} из 100: ${score.band.title.lowercase()}. ${score.band.verdict}"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScoreDial(score.value, hue)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(score.band.title, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = app.porcia.ui.theme.Geologica, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = hue.content)
                Text(score.band.verdict, style = MaterialTheme.typography.bodyMedium)
                if (!score.complete) {
                    Spacer(Modifier.height(4.dp))
                    NoteText("Оценка неполная — подробности ниже")
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        HarmScale(score.value)
        NoteText("Это шкала приложения для сравнения составов. По ней нельзя определить риск для здоровья от порции.")
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            score.nutri?.let { n ->
                val from = if (score.nutriFromSource) "" else " (расчёт)"
                Pill("Nutri-Score ${n.grade}$from", gradeHue(n.grade))
            }
            score.nova?.let { nova ->
                val what = when (nova) {
                    1 -> "натуральный"
                    2 -> "ингредиент"
                    3 -> "переработанный"
                    else -> "ультраобработанный"
                }
                Pill("NOVA $nova · $what", novaHue(nova))
            }
            val high = score.additives.count { it.risk == AdditiveRisk.HIGH }
            if (high > 0) Pill("Особые отметки · $high", AdditiveRisk.HIGH.hue)
        }
    }
}

/** Почему такая оценка: четыре составляющие, что ухудшает и что хорошо, чего не хватает, как считаем. */
@Composable
fun HarmBreakdownCard(
    score: HarmScore,
    onAdditive: (Additive) -> Unit,
    modifier: Modifier = Modifier,
    offline: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    SectionCard(modifier, title = "Почему такая оценка", icon = PlateIcons.Advice, hue = LocalHues.current.berry) {
        score.parts.forEach { (part, points) ->
            if (points > 0 || score.complete) PartRow(part, points)
        }

        val bad = score.factors.filter { it.kind == FactorKind.BAD }
        val info = score.factors.filter { it.kind == FactorKind.INFO }
        val good = score.factors.filter { it.kind == FactorKind.GOOD }
        if (bad.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SubHeading("На что обратить внимание")
            bad.forEach { FactorRow(it, onAdditive) }
        }
        if (good.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SubHeading("Сильные стороны")
            good.forEach { FactorRow(it, onAdditive) }
        }
        if (info.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SubHeading("О составе")
            info.forEach { FactorRow(it, onAdditive) }
        }
        if (score.missing.isNotEmpty() || offline) {
            Spacer(Modifier.height(12.dp))
            val why = buildList {
                if (offline) add("нет связи — состав не загрузился")
                addAll(score.missing)
            }
            Surface(shape = MaterialTheme.shapes.medium, color = LocalHues.current.saffron.container) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Оценка неполная", style = MaterialTheme.typography.titleSmall)
                    Text(why.joinToString(" · ").replaceFirstChar { it.uppercase() } + ".", style = MaterialTheme.typography.bodySmall)
                    if (onRetry != null && offline) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Загрузить состав") }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Disclosure("Как считаем") { HowWeScore() }
    }
}

/** Дуга 270° с числом в центре; заливка доезжает до значения. */
@Composable
private fun ScoreDial(value: Int, hue: Hue) {
    val reduced = LocalReducedMotion.current
    val target = value / 100f
    val anim = remember { Animatable(if (reduced) target else 0f) }
    LaunchedEffect(target) {
        if (reduced) anim.snapTo(target) else anim.animateTo(target, tween(PorciaMotion.LONG + 200, easing = PorciaMotion.Emphasized))
    }
    val track = LocalPlateColors.current.ringTrack
    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(104.dp)) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 135f, 270f, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
            val sweep = 270f * anim.value.coerceIn(0.01f, 1f)
            drawArc(hue.accent, 135f, sweep, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$value", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurface)
            Text("из 100", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Пять полос шкалы и отметка значения; под ней — подписи концов. */
@Composable
private fun HarmScale(value: Int) {
    val bands = HarmBand.entries.map { it.hue }
    val marker = HarmBand.of(value).hue.accent
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    Column {
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val h = 8.dp.toPx()
            val top = (size.height - h) / 2
            val gap = 2.dp.toPx()
            val w = (size.width - gap * 4) / 5
            bands.forEachIndexed { i, hue ->
                drawRoundRect(
                    hue.container,
                    topLeft = Offset(i * (w + gap), top),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(h / 2),
                )
            }
            val x = (size.width * (value - 1) / 99f).coerceIn(size.height / 2, size.width - size.height / 2)
            drawCircle(surface, radius = size.height / 2, center = Offset(x, size.height / 2))
            drawCircle(marker, radius = size.height / 2 - 2.dp.toPx(), center = Offset(x, size.height / 2))
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text("1 · ниже", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("100 · выше", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PartRow(part: HarmPart, points: Int) {
    val share = points.toFloat() / part.max
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(part.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("$points из ${part.max}", style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(4.dp))
        Meter(share, shareHue(share).accent)
    }
}

@Composable
private fun SubHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(vertical = 4.dp).semantics { heading() },
    )
}

/** Причина оценки: метка (минус, нейтрально, плюс), пояснение, баллы; добавка открывается по нажатию. */
@Composable
private fun FactorRow(f: HarmFactor, onAdditive: (Additive) -> Unit) {
    val hues = LocalHues.current
    val hue = when {
        f.kind == FactorKind.GOOD -> hues.sage
        f.additive != null -> f.additive.risk.hue
        f.kind == FactorKind.BAD -> hues.clay
        else -> hues.saffron
    }
    val click = f.additive?.let { a -> Modifier.clickable(role = Role.Button, onClickLabel = "Подробнее о добавке") { onAdditive(a) } } ?: Modifier
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(click)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 2.dp).size(20.dp).clip(CircleShape).background(hue.container), contentAlignment = Alignment.Center) {
            if (f.kind == FactorKind.GOOD) {
                Icon(PlateIcons.Check, contentDescription = null, tint = hue.content, modifier = Modifier.size(14.dp))
            } else {
                Box(Modifier.size(6.dp).clip(CircleShape).background(hue.accent))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(f.title, style = MaterialTheme.typography.titleSmall)
            Text(f.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        f.points?.takeIf { it > 0 }?.let {
            Spacer(Modifier.width(8.dp))
            Text("+$it", style = MaterialTheme.typography.labelLarge, color = hue.content)
        }
        if (f.additive != null) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
@ReadOnlyComposable
private fun gradeHue(g: Char): Hue = LocalHues.current.let {
    when (g) {
        'A' -> it.sage
        'B' -> it.mint
        'C' -> it.saffron
        'D' -> it.clay
        else -> it.plum
    }
}

@Composable
@ReadOnlyComposable
private fun novaHue(nova: Int): Hue = LocalHues.current.let {
    when (nova) {
        1 -> it.sage
        2 -> it.mint
        3 -> it.saffron
        else -> it.clay
    }
}

/** Короткая метка на светлой плашке оттенка. */
@Composable
fun Pill(text: String, hue: Hue, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(50), color = hue.container, contentColor = hue.content) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** Код добавки на плашке цвета риска. */
@Composable
fun CodePill(code: String, risk: AdditiveRisk, modifier: Modifier = Modifier) {
    val hue = risk.hue
    Surface(modifier.widthIn(min = 64.dp), shape = RoundedCornerShape(10.dp), color = hue.container, contentColor = hue.content) {
        Text(
            code,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun HowWeScore() {
    val body = MaterialTheme.typography.bodyMedium
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Text("Баллы складываются из четырёх частей. Чем выше число, тем больше факторов стоит учесть при выборе. Оценка относится к составу продукта и не зависит от размера порции.", style = body)
        Text(
            "• Пищевая ценность, до 55 — алгоритм Nutri-Score 2023: сахара, насыщенные жиры, соль и калорийность " +
                "против белка, клетчатки, овощей, фруктов и орехов. У напитков, жиров и сыров — свои таблицы.",
            style = body,
        )
        Text(
            "• Обработка, до 20 — группа NOVA. Ультраобработанные продукты (NOVA 4) в обзоре 45 метаанализов " +
                "(BMJ, 2024) связаны с болезнями сердца, диабетом 2 типа, тревогой и депрессией.",
            style = body,
        )
        Text(
            "• Добавки, до 30 — по справочнику: особая отметка даёт 14 баллов, промежуточная 5, низкая 1. Уровни — по оценкам " +
                "EFSA, Международного агентства по изучению рака (МАИР), ВОЗ и исследованиям последних лет.",
            style = body,
        )
        Text(
            "• Особые ингредиенты, до 40 — трансжиры, переработанное мясо, алкоголь, подсластители, пальмовое масло, " +
                "глюкозно-фруктозный сироп, много кофеина.",
            style = body,
        )
        Text(
            "Добавка с особой отметкой не даёт оценке опуститься ниже 41, а переработанное мясо, трансжиры и алкоголь — ниже 61.",
            style = body,
        )
        NoteText(
            "Это ориентир для выбора в магазине, а не диагноз. При болезнях, беременности и аллергии решения о питании " +
                "принимайте вместе с врачом.",
        )
    }
}

/** Состав с упаковки: добавки подсвечены и нажимаются; аллергены, следы и особые отметки. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompositionCard(
    composition: ProductComposition?,
    book: AdditiveBook,
    onAdditive: (Additive) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hues = LocalHues.current
    SectionCard(modifier, title = "Состав", icon = PlateIcons.Leaf, hue = hues.sage) {
        val text = composition?.ingredients
        if (text.isNullOrBlank()) {
            Text("Состава этого продукта нет в базе.", style = MaterialTheme.typography.bodyMedium)
            NoteText("Перепишите его с упаковки — найдём добавки и уточним оценку состава.")
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) { Text("Добавить состав") }
        } else {
            val ranges = remember(text, book) { book.codeRanges(text) }
            val risks = ranges.associate { it.second.key to it.second.risk }
            val styles = AdditiveRisk.entries.associateWith { r ->
                val h = r.hue
                TextLinkStyles(SpanStyle(background = h.container, color = h.content, fontWeight = FontWeight.SemiBold))
            }
            val annotated = buildAnnotatedString {
                var at = 0
                for ((range, a) in ranges) {
                    if (range.first < at) continue
                    append(text.substring(at, range.first))
                    withLink(LinkAnnotation.Clickable(a.key, styles[risks.getValue(a.key)]) { onAdditive(a) }) {
                        append(text.substring(range.first, range.last + 1))
                    }
                    at = range.last + 1
                }
                append(text.substring(at))
            }
            Text(annotated, style = MaterialTheme.typography.bodyLarge)
            if (ranges.isNotEmpty()) {
                NoteText("Нажмите на выделенную добавку, чтобы прочитать о ней.", Modifier.padding(top = 6.dp))
            }
        }

        val unknown = remember(composition, book) { book.unrecognized(composition?.ingredients.orEmpty(), composition?.additives.orEmpty()) }
        if (unknown.isNotEmpty()) NoteText("Сверьте с упаковкой. Нет в справочнике — " + unknown.joinToString())
        if (!text.isNullOrBlank() || !composition?.additives.isNullOrEmpty()) {
            NoteText("Совпадения по названиям и меткам могут быть неточными. При аллергии проверьте состав и предупреждения на самой упаковке.")
        }
        val allergens = composition?.allergens.orEmpty()
        val traces = composition?.traces.orEmpty().filter { it !in allergens }
        if (allergens.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SubHeading("Аллергены")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                allergens.forEach { Pill(ProductComposition.allergenTitle(it), hues.clay) }
            }
        }
        if (traces.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SubHeading("Может содержать следы")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                traces.forEach { OutlinePill(ProductComposition.allergenTitle(it)) }
            }
        }
        val flags = composition?.let { analysisFlags(it) }.orEmpty()
        if (flags.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                flags.forEach { (title, good) ->
                    if (good == null) OutlinePill(title) else Pill(title, if (good) hues.sage else hues.clay)
                }
            }
        }
    }
}

@Composable
private fun OutlinePill(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** Отметки Open Food Facts о составе: true — плюс, false — минус, null — просто сведения. */
private fun analysisFlags(c: ProductComposition): List<Pair<String, Boolean?>> {
    val t = c.analysis.toSet()
    return buildList {
        when {
            "en:palm-oil" in t -> add("Пальмовое масло" to false)
            "en:may-contain-palm-oil" in t -> add("Возможно, пальмовое масло" to null)
            "en:palm-oil-free" in t -> add("Без пальмового масла" to true)
        }
        when {
            "en:vegan" in t -> add("Подходит веганам" to null)
            "en:maybe-vegan" in t -> add("Возможно, веганский" to null)
            "en:non-vegan" in t -> add("Не веганский" to null)
        }
        when {
            "en:vegetarian" in t && "en:vegan" !in t -> add("Вегетарианский" to null)
            "en:non-vegetarian" in t -> add("Не вегетарианский" to null)
        }
    }
}

/** Список найденных добавок: код цвета риска, название, назначение. */
@Composable
fun AdditivesCard(additives: List<Additive>, onAdditive: (Additive) -> Unit, modifier: Modifier = Modifier) {
    if (additives.isEmpty()) return
    val sorted = additives.sortedWith(compareByDescending<Additive> { it.level }.thenBy { it.code.length }.thenBy { it.code })
    SectionCard(modifier, title = "Добавки · ${additives.size}", icon = PlateIcons.Book, hue = LocalHues.current.saffron) {
        sorted.forEachIndexed { i, a ->
            if (i > 0) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            AdditiveRow(a) { onAdditive(a) }
        }
    }
}

@Composable
fun AdditiveRow(a: Additive, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClickLabel = "Подробнее") { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CodePill(a.code, a.risk)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name, style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(a.functions.joinToString(", ").takeIf { it.isNotEmpty() }, a.risk.title.lowercase()).joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Карточка добавки снизу экрана: риск, описание, особые свойства, оценка EFSA. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdditiveSheet(a: Additive, onDismiss: () -> Unit, onOpenBook: (() -> Unit)? = null) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        AdditiveDetails(a, onOpenBook)
    }
}

/** Содержимое карточки добавки (отдельно — чтобы показать и без шторки). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdditiveDetails(a: Additive, onOpenBook: (() -> Unit)? = null) {
    val hue = a.risk.hue
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CodePill(a.code, a.risk)
            Spacer(Modifier.width(12.dp))
            Text(a.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        }
        if (a.functions.isNotEmpty()) NoteText(a.functions.joinToString(", "))
        app.porcia.domain.food.EaeuCodes.reference(a)?.let { row ->
            NoteText("Индекс $row есть в приложении 2 ТР ТС 029/2012 от 27.02.2024. Условия зависят от вида продукта и количества добавки.")
        }
        NoteText("Е-код обозначает вещество. Его количество в порции обычно неизвестно.")
        Surface(shape = MaterialTheme.shapes.medium, color = hue.container, contentColor = MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(a.risk.title, style = MaterialTheme.typography.titleMedium, color = hue.content)
                Text(a.risk.explanation, style = MaterialTheme.typography.bodyMedium)
            }
        }
        a.summary?.let { text ->
            // «Нитрит натрия — придаёт…» под заголовком «Нитрит натрия»: название второй раз не повторяем.
            val body = text.removePrefix("${a.name} — ").takeIf { it != text }?.replaceFirstChar { it.uppercase() } ?: text
            Text(body, style = MaterialTheme.typography.bodyLarge)
        }
        a.from?.let { NoteText("Описание общее для группы $it.") }

        val tags = a.tagList
        if (tags.isNotEmpty()) {
            SubHeading("Важно знать")
            tags.forEach { t ->
                Column(Modifier.fillMaxWidth()) {
                    Pill(t.badge, LocalHues.current.saffron)
                    Spacer(Modifier.height(4.dp))
                    Text(t.note, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        a.efsa?.let { EfsaBlock(it) }

        val diet = buildList {
            when (a.vegan) {
                "no" -> add("Не подходит веганам: получают из животного сырья.")
                "maybe" -> add("Веганам — с осторожностью: бывает животного происхождения.")
            }
            if (a.vegetarian == "no") add("Не подходит вегетарианцам.")
            if (a.palm != null) add(if (a.palm == "yes") "Получают из пальмового масла." else "Может быть получена из пальмового масла.")
        }
        if (diet.isNotEmpty()) {
            SubHeading("Происхождение")
            diet.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        NoteText(
            "Источники: заключения EFSA, классификация МАИР, рекомендации ВОЗ, таксономия добавок Open Food Facts (ODbL). " +
                "Уровень риска — оценка приложения по этим данным.",
        )
        if (onOpenBook != null) {
            OutlinedButton(onClick = onOpenBook, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Все добавки в справочнике")
            }
        }
    }
}

@Composable
private fun EfsaBlock(e: EfsaInfo) {
    val lines = buildList {
        e.year?.let { add("Последняя оценка — $it год.") }
        e.riskTitle?.let { add("Риск превысить допустимую суточную дозу: $it.") }
        val mean = e.meanOver.mapNotNull(EfsaInfo::group)
        if (mean.isNotEmpty()) add("В среднем дозу превышают у ${mean.joinToString(", ")}.")
        val p95 = e.p95Over.mapNotNull(EfsaInfo::group)
        if (p95.isNotEmpty()) add("Среди тех, кто ест такие продукты чаще всех, превышают у ${p95.joinToString(", ")}.")
        e.adi?.let { add("Допустимая суточная доза — $it мг на кг веса.") }
    }
    if (lines.isEmpty()) return
    SubHeading("Оценка EFSA")
    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
}
