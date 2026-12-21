package app.porcia.ui.food

import app.porcia.ui.theme.heavyFling
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.ProductEntity
import app.porcia.domain.food.CompareMetric
import app.porcia.domain.food.CompareRow
import app.porcia.domain.food.CompareSide
import app.porcia.domain.food.HarmBand
import app.porcia.domain.food.HarmInput
import app.porcia.domain.food.HarmScoring
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.ProductCompare
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.components.SkeletonCard
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import app.porcia.ui.parseNumber
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.ScreenTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Сторона сравнения: продукт, его цифры для сравнения и цена с ценника (текстом, как вводят). */
data class CompareSlot(val product: ProductEntity, val side: CompareSide, val band: HarmBand?, val price: String = "", val pack: String = "")

/**
 * Два продукта рядом: КБЖУ, сахар, соль, вредность и цена белка. Первый обычно приходит с карточки
 * продукта, второй выбирают поиском — свои продукты и справочник.
 */
class CompareViewModel(private val container: AppContainer, aId: String?, bId: String?) : ViewModel() {
    var a by mutableStateOf<CompareSlot?>(null)
        private set
    var b by mutableStateOf<CompareSlot?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var perPortion by mutableStateOf(false)

    init {
        viewModelScope.launch {
            a = aId?.let { container.diary.product(it) }?.let { slot(it) }
            b = bId?.let { container.diary.product(it) }?.let { slot(it) }
            loading = false
        }
    }

    private suspend fun slot(p: ProductEntity): CompareSlot {
        // Своему рецепту вредность не считаем: ни состава с упаковки, ни добавок — оценка была бы гаданием.
        val harm = if (p.recipe != null) {
            null
        } else {
            val book = container.additiveBook()
            val c = runCatching { container.diary.composition(p) }.getOrNull()?.takeUnless { it.isEmpty }
            withContext(Dispatchers.Default) {
                HarmScoring.score(HarmInput(p.name, p.kcal100, p.protein100, p.fat100, p.carbs100, Nutrients.decode(p.micros), c), book)
            }
        }
        val side = CompareSide(
            name = p.name,
            kcal100 = p.kcal100,
            protein100 = p.protein100,
            fat100 = p.fat100,
            carbs100 = p.carbs100,
            micros = Nutrients.decode(p.micros),
            harm = harm?.value,
            servingGrams = p.servingGrams,
        )
        return CompareSlot(p, side, harm?.band)
    }

    suspend fun find(query: String): List<IngredientHit> = container.findFoods(query)

    fun isChosen(hit: IngredientHit): Boolean = listOfNotNull(a, b).any { s ->
        s.product.id == hit.ref || (hit.catalogId != null && catalogIdOf(s.product.id) == hit.catalogId)
    }

    fun pick(slot: Int, hit: IngredientHit) = viewModelScope.launch {
        val p = container.productOf(hit) ?: return@launch
        val s = slot(p)
        if (slot == 0) a = s else b = s
    }

    fun swap() {
        val x = a
        a = b
        b = x
    }

    fun setPrice(slot: Int, price: String? = null, pack: String? = null) {
        fun CompareSlot.edit() = copy(price = price?.let(::money) ?: this.price, pack = pack?.let(::digits) ?: this.pack)
        if (slot == 0) a = a?.edit() else b = b?.edit()
    }

    private fun money(s: String) = s.filter { it.isDigit() || it == ',' || it == '.' }.take(7)
    private fun digits(s: String) = s.filter { it.isDigit() }.take(5)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(vm: CompareViewModel, onBack: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    val haptics = LocalHapticFeedback.current
    // Пришли с одним продуктом — сразу предлагаем выбрать второй.
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm.loading) {
        if (!vm.loading && !asked) {
            asked = true
            if (vm.b == null) picking = if (vm.a == null) 0 else 1
        }
    }
    val hues = LocalHues.current
    val colorA = hues.mint.accent
    val colorB = hues.saffron.accent
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Сравнение", style = ScreenTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
                },
                actions = {
                    if (vm.a != null && vm.b != null) {
                        IconButton(onClick = {
                            vm.swap()
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }) { Icon(PlateIcons.Compare, contentDescription = "Поменять местами") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (vm.loading) {
                SkeletonCard(label = "Готовим сравнение")
                return@Column
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HeadCard(vm.a, colorA, "Первый продукт", Modifier.weight(1f).fillMaxHeight()) { picking = 0 }
                HeadCard(vm.b, colorB, "С чем сравнить", Modifier.weight(1f).fillMaxHeight()) { picking = 1 }
            }
            val a = vm.a
            val b = vm.b
            if (a == null || b == null) {
                NoteText(
                    "Выберите второй продукт — сравним калории, белок, сахар, соль, оценку состава и цену белка.",
                    Modifier.padding(horizontal = 4.dp),
                )
                return@Column
            }
            VerdictCard(remember(a.side, b.side) { ProductCompare.verdict(a.side, b.side) })
            SegmentedChoice(listOf(false, true), vm.perPortion, { if (it) "На порцию" else "На 100 г" }, { vm.perPortion = it })
            AnimatedVisibility(
                visible = vm.perPortion,
                enter = fadeIn(tween(PorciaMotion.SHORT)) + expandVertically(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate)),
                exit = fadeOut(tween(PorciaMotion.SHORT)) + shrinkVertically(tween(PorciaMotion.SHORT)),
            ) {
                NoteText(
                    "Порция «${a.side.name}» — ${fmtInt(a.side.portion)} г, «${b.side.name}» — ${fmtInt(b.side.portion)} г.",
                    Modifier.padding(horizontal = 4.dp),
                )
            }
            val rows = remember(a.side, b.side, vm.perPortion) { ProductCompare.rows(a.side, b.side, vm.perPortion) }
            SectionCard(title = "Цифры", icon = PlateIcons.Scale, hue = hues.sage) {
                rows.forEachIndexed { i, r ->
                    MetricRow(r, a, b, colorA, colorB)
                    if (i < rows.size - 1) HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                }
                if (rows.none { it.metric == CompareMetric.HARM }) {
                    NoteText("Для вашего рецепта доступно сравнение КБЖУ без оценки состава упаковки.", Modifier.padding(top = 8.dp))
                }
            }
            PriceCard(vm, a, b)
        }
    }
    picking?.let { slot ->
        FoodPickerSheet(
            title = if (slot == 0) "Первый продукт" else "С чем сравнить",
            search = vm::find,
            isAdded = vm::isChosen,
            onPick = { hit ->
                vm.pick(slot, hit)
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun HeadCard(slot: CompareSlot?, color: Color, empty: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (slot == null) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) { Icon(PlateIcons.Plus, contentDescription = null) }
                Spacer(Modifier.height(10.dp))
                Text(empty, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                Text("Найти", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            } else {
                val p = slot.product
                val (catalogId, barcode) = thumbOf(p.id)
                Box {
                    DishThumb(p.name, catalogId = catalogId, barcode = barcode, size = 56.dp)
                    // Цвет стороны — тот же, что у полосок ниже.
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(color),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(p.name, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                p.brand?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f, fill = true))
                Spacer(Modifier.height(6.dp))
                Text("Заменить", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun VerdictCard(lines: List<String>) {
    SectionCard(title = "Коротко", icon = PlateIcons.Spark, hue = LocalHues.current.mint) {
        lines.forEachIndexed { i, line ->
            if (i > 0) Spacer(Modifier.height(6.dp))
            Text(line, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

private fun valueText(r: CompareRow, v: Double): String = when (r.metric) {
    CompareMetric.KCAL -> fmtInt(v)
    CompareMetric.HARM -> fmtInt(v)
    else -> fmt1(v)
}

@Composable
private fun MetricRow(r: CompareRow, a: CompareSlot, b: CompareSlot, colorA: Color, colorB: Color) {
    val unit = if (r.metric == CompareMetric.HARM) "" else " ${r.metric.unit}"
    val ta = valueText(r, r.a) + unit
    val tb = valueText(r, r.b) + unit
    val who = when (r.winner) {
        0 -> ", лучше у «${a.side.name}»"
        1 -> ", лучше у «${b.side.name}»"
        else -> ""
    }
    // Вредность красим по шкале оценки: цвет сам говорит «хорошо» или «плохо».
    val ca = if (r.metric == CompareMetric.HARM) a.band?.hue?.accent ?: colorA else colorA
    val cb = if (r.metric == CompareMetric.HARM) b.band?.hue?.accent ?: colorB else colorB
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = "${r.metric.title}: «${a.side.name}» $ta, «${b.side.name}» $tb$who" },
    ) {
        Text(
            if (r.metric == CompareMetric.HARM) "${r.metric.title}, ${r.metric.unit}" else r.metric.title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ValueCell(ta, r.winner == 0, Modifier.width(92.dp), Alignment.CenterEnd)
            Spacer(Modifier.width(8.dp))
            val max = r.max.takeIf { it > 0 } ?: 1.0
            DualBar((r.a / max).toFloat(), (r.b / max).toFloat(), ca, cb, Modifier.weight(1f).height(10.dp))
            Spacer(Modifier.width(8.dp))
            ValueCell(tb, r.winner == 1, Modifier.width(92.dp), Alignment.CenterStart)
        }
    }
}

/** Значение в строке; у лучшего — мягкая подложка шалфея, чтобы победитель читался без цвета полосок. */
@Composable
private fun ValueCell(text: String, best: Boolean, modifier: Modifier, align: Alignment) {
    val sage = LocalHues.current.sage
    Box(modifier, contentAlignment = align) {
        if (best) {
            Text(
                text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = sage.content,
                maxLines = 1,
                modifier = Modifier.clip(CircleShape).background(sage.container).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        } else {
            Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

/** Две полоски от центра в разные стороны: длина — доля от большего значения. Доезжают пружинисто. */
@Composable
private fun DualBar(fa: Float, fb: Float, ca: Color, cb: Color, modifier: Modifier) {
    val reduced = LocalReducedMotion.current
    var shown by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { shown = true }
    val spec = tween<Float>(if (reduced) 0 else 650, easing = PorciaMotion.Emphasized)
    val wa by animateFloatAsState(if (shown) fa.coerceIn(0f, 1f) else 0f, spec, label = "barA")
    val wb by animateFloatAsState(if (shown) fb.coerceIn(0f, 1f) else 0f, spec, label = "barB")
    val track = LocalPlateColors.current.meterTrack
    Canvas(modifier) {
        val gap = 2.dp.toPx()
        val half = size.width / 2 - gap
        val h = size.height
        val r = CornerRadius(h / 2)
        drawRoundRect(track, cornerRadius = r)
        val la = half * wa
        val lb = half * wb
        if (la > 0.5f) drawRoundRect(ca, topLeft = Offset(size.width / 2 - gap - la, 0f), size = Size(la, h), cornerRadius = r)
        if (lb > 0.5f) drawRoundRect(cb, topLeft = Offset(size.width / 2 + gap, 0f), size = Size(lb, h), cornerRadius = r)
    }
}

@Composable
private fun PriceCard(vm: CompareViewModel, a: CompareSlot, b: CompareSlot) {
    SectionCard(title = "Цена белка", icon = PlateIcons.Flag, hue = LocalHues.current.saffron) {
        NoteText("Цены везде разные — впишите свои с ценника, посчитаем, где белок дешевле.")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PriceInputs(a, Modifier.weight(1f), onPrice = { vm.setPrice(0, price = it) }, onPack = { vm.setPrice(0, pack = it) })
            PriceInputs(b, Modifier.weight(1f), onPrice = { vm.setPrice(1, price = it) }, onPack = { vm.setPrice(1, pack = it) })
        }
        fun costs(s: CompareSlot): Pair<Double?, Double?> {
            val price = parseNumber(s.price) ?: return null to null
            val pack = parseNumber(s.pack) ?: return null to null
            return ProductCompare.pricePer100Protein(price, pack, s.side.protein100) to ProductCompare.pricePer100g(price, pack)
        }
        val (pa, ga) = costs(a)
        val (pb, gb) = costs(b)
        AnimatedVisibility(
            visible = pa != null || pb != null || ga != null || gb != null,
            enter = fadeIn(tween(PorciaMotion.SHORT)) + expandVertically(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate)),
            exit = fadeOut(tween(PorciaMotion.SHORT)) + shrinkVertically(tween(PorciaMotion.SHORT)),
        ) {
            Column {
                Spacer(Modifier.height(8.dp))
                PriceRow("100 г белка", pa, pb, a.side.protein100, b.side.protein100)
                HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                PriceRow("100 г продукта", ga, gb, null, null)
                if (pa != null && pb != null) {
                    val ratio = maxOf(pa, pb) / minOf(pa, pb)
                    if (ratio >= 1.1) {
                        val cheaper = if (pa < pb) a.side.name else b.side.name
                        Spacer(Modifier.height(6.dp))
                        NoteText("Белок в «$cheaper» дешевле в ${fmt1(ratio)} раза.")
                    }
                }
            }
        }
    }
}

@Composable
private fun PriceInputs(s: CompareSlot, modifier: Modifier, onPrice: (String) -> Unit, onPack: (String) -> Unit) {
    Column(modifier) {
        Text(s.side.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        NumberField("Цена", s.price, onPrice, Modifier.fillMaxWidth(), suffix = "₽")
        Spacer(Modifier.height(6.dp))
        NumberField("Упаковка", s.pack, onPack, Modifier.fillMaxWidth(), suffix = "г", decimal = false)
    }
}

@Composable
private fun PriceRow(title: String, a: Double?, b: Double?, proteinA: Double?, proteinB: Double?) {
    val winner = if (a != null && b != null && maxOf(a, b) / minOf(a, b) >= 1.05) (if (a < b) 0 else 1) else null
    fun text(v: Double?, protein: Double?) = when {
        v != null -> "${fmtInt(v)} ₽"
        protein != null && protein < 1 -> "нет белка"
        else -> "—"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ValueCell(text(a, proteinA), winner == 0, Modifier.weight(1f), Alignment.Center)
            ValueCell(text(b, proteinB), winner == 1, Modifier.weight(1f), Alignment.Center)
        }
    }
}
