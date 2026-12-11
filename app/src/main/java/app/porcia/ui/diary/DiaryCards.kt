package app.porcia.ui.diary

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import app.porcia.ui.components.SwipeToDelete
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.porcia.container
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.Meal
import app.porcia.ui.components.PlateIcons
import app.porcia.domain.food.Spread
import app.porcia.ui.fmtApprox
import app.porcia.ui.fmtInt
import app.porcia.ui.sheet.LocalSheets
import app.porcia.ui.sheet.sheetOrigin
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.pressScale
import coil3.compose.AsyncImage
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val Meal.icon: ImageVector
    get() = when (this) {
        Meal.BREAKFAST -> PlateIcons.Breakfast
        Meal.LUNCH -> PlateIcons.Lunch
        Meal.DINNER -> PlateIcons.Dinner
        Meal.SNACK -> PlateIcons.Snack
    }

/**
 * Подложка приёма без фото: глубокий градиент своей «кухни» — завтрак медовый, обед травяной,
 * ужин черничный, перекус коралловый. Тёмный настолько, чтобы белый текст читался (≥ 4,5:1).
 */
internal val Meal.backdrop: List<Color>
    get() = when (this) {
        Meal.BREAKFAST -> listOf(Color(0xFFB9692A), Color(0xFF7E4220))
        Meal.LUNCH -> listOf(Color(0xFF4E8340), Color(0xFF2D5634))
        Meal.DINNER -> listOf(Color(0xFF5F4E92), Color(0xFF362B62))
        Meal.SNACK -> listOf(Color(0xFFB4533F), Color(0xFF7A3128))
    }

private val time = DateTimeFormatter.ofPattern("HH:mm")

/** Белый текст поверх фото: лёгкая тень, чтобы он читался и на светлой тарелке. */
private val OnPhoto = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1.5f), blurRadius = 6f)
internal val PhotoTitle = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, shadow = OnPhoto, fontFeatureSettings = "tnum")
internal val PhotoDetails = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 16.sp, shadow = OnPhoto, fontFeatureSettings = "tnum")
private val ChipText = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp, fontFeatureSettings = "tnum")
private val PillText = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.02.em, fontFeatureSettings = "tnum")

/** Шапка приёма прописными: на шаг мельче и с разрядкой — без неё капс выглядит сжатым и «кричит». */
private val CapsText = PillText.copy(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.07.em)

/**
 * Фото, на фоне которого показывается приём пищи: самое «весомое» своё фото из записей приёма,
 * а без своих — картинка самого весомого блюда из справочника. Файл или адрес картинки для Coil.
 */
@Composable
private fun mealPhoto(entries: List<FoodEntryEntity>): Any? {
    val pictures = LocalContext.current.container.pictures
    return remember(entries) {
        val heavy = entries.sortedByDescending { it.kcal }
        heavy.firstNotNullOfOrNull { pictures.own(it) } ?: heavy.firstNotNullOfOrNull { pictures.dishByName(it.name) }
    }
}

/** Картинка записи: своё фото или фото продукта по штрихкоду (скачивается один раз и хранится). */
@Composable
internal fun entryPicture(entry: FoodEntryEntity): File? {
    val pictures = LocalContext.current.container.pictures
    val own = remember(entry.photoPath) { pictures.own(entry) }
    if (own != null) return own
    val barcode = entry.barcode ?: return null
    val file by produceState(pictures.cachedProduct(barcode), barcode) {
        if (value == null) value = pictures.product(barcode)
    }
    return file
}

/**
 * Приём пищи карточкой с фото: снимок блюда во всю карточку, слева — затемнение, на нём белым
 * время, приём и калории, ниже — записи. Нет своего фото — глубокий градиент «кухни» и её значок.
 * Нажатие на запись открывает правку, «+» в углу — добавить именно в этот приём.
 */
@Composable
internal fun MealPhotoCard(
    meal: Meal,
    entries: List<FoodEntryEntity>,
    fresh: Set<Long>,
    onOpen: (FoodEntryEntity) -> Unit,
    onDelete: (FoodEntryEntity) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    onAgain: (FoodEntryEntity) -> Unit = {},
    onMove: (FoodEntryEntity, Meal) -> Unit = { _, _ -> },
) {
    val photo = mealPhoto(entries)
    val kcal = entries.sumOf { it.kcal }
    val spread = Spread.ofSum(entries.map { it.kcal to it.spread })
    val first = entries.minOfOrNull { it.createdAt }
    val clock = first?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime().format(time) }
    CardShell(meal, photo, modifier.liftTarget(LocalLift.current, meal)) {
        Column(Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
            CardHeader(listOfNotNull(clock, meal.title.uppercase(), "${fmtApprox(kcal, spread)} ккал").joinToString(" • "), meal, onAdd)
            entries.forEach { e ->
                key(e.id) {
                    // Смахнуть влево — удалить; подложка проступает только под самой строкой.
                    SwipeToDelete(onDelete = { onDelete(e) }, actionLabel = "Удалить «${e.name}»", background = Color.Transparent) {
                        PhotoEntryRow(
                            e,
                            fresh = e.id in fresh,
                            onClick = { onOpen(e) },
                            onAgain = { onAgain(e) },
                            onDelete = { onDelete(e) },
                            onMove = { onMove(e, it) },
                        )
                    }
                }
            }
        }
    }
}

/** Подложка карточки приёма: фото во всю карточку или глубокий градиент «кухни» со значком. */
@Composable
private fun CardShell(meal: Meal, photo: Any?, modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier
            .fillMaxWidth()
            .shadow(10.dp, shape, ambientColor = Color(0x22000000), spotColor = Color(0x55000000))
            .clip(shape)
            .background(Brush.linearGradient(meal.backdrop)),
    ) {
        if (photo != null) {
            AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else {
            Icon(
                meal.icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.13f),
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(132.dp),
            )
        }
        // Затемнение слева, где текст, и чуть снизу — фото справа остаётся ярким.
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = if (photo != null) 0.62f else 0.25f),
                        0.6f to Color.Black.copy(alpha = if (photo != null) 0.32f else 0.08f),
                        1f to Color.Black.copy(alpha = if (photo != null) 0.06f else 0f),
                    ),
                ),
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.26f))))
        content()
    }
}

/** Тёмная стеклянная плашка «08:30 • ЗАВТРАК • 410 ккал» и круглый «+» справа. */
@Composable
private fun CardHeader(text: String, meal: Meal, onAdd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Text(
                text,
                style = CapsText,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .semantics { heading() }
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.34f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Добавить", onClick = onAdd)
                .semantics { contentDescription = "Добавить в «${meal.title}»" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.3f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PlateIcons.Plus, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Приём, в котором пока пусто (тот, что сейчас по времени): та же карточка «кухни», приглашение
 * добавить и «как вчера» — повторить недавний такой приём одним нажатием.
 */
@Composable
internal fun EmptyMealCard(
    meal: Meal,
    repeat: RepeatMeal?,
    day: java.time.LocalDate,
    onAdd: () -> Unit,
    onRepeat: (RepeatMeal) -> Unit,
    modifier: Modifier = Modifier,
) {
    CardShell(meal, photo = null, modifier.liftTarget(LocalLift.current, meal)) {
        Column(Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 12.dp)) {
            CardHeader(meal.title.uppercase(), meal, onAdd)
            Text(
                "Пока ничего не записано",
                style = PhotoTitle,
                color = Color.White,
                modifier = Modifier.padding(start = 6.dp, top = 10.dp, end = 12.dp),
            )
            Text(
                "Сфотографируйте, найдите или скажите вслух — строка поиска внизу",
                style = PhotoDetails,
                color = Color.White.copy(alpha = 0.84f),
                modifier = Modifier.padding(start = 6.dp, top = 2.dp, end = 64.dp, bottom = if (repeat != null) 12.dp else 4.dp),
            )
            if (repeat != null) GlassRepeatRow(repeat, day) { onRepeat(repeat) }
        }
    }
}

/** «Как вчера · 410 ккал» на стекле: что именно повторится и сколько это калорий. */
@Composable
private fun GlassRepeatRow(repeat: RepeatMeal, day: java.time.LocalDate, onClick: () -> Unit) {
    val names = repeat.entries.joinToString(", ") { it.name }
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier
            .padding(end = 8.dp)
            .fillMaxWidth()
            .pressScale(source, 0.97f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), role = Role.Button, onClickLabel = "Повторить", onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PlateIcons.Repeat, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Как ${whenLabel(repeat.from, day)} · ${fmtInt(repeat.kcal)} ккал", style = PhotoTitle, color = Color.White, maxLines = 1)
            Text(names, style = PhotoDetails, color = Color.White.copy(alpha = 0.84f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text("Повторить", style = PillText, color = Color.White)
    }
}

@Composable
private fun PhotoEntryRow(
    e: FoodEntryEntity,
    fresh: Boolean,
    onClick: () -> Unit,
    onAgain: () -> Unit = {},
    onDelete: () -> Unit = {},
    onMove: (Meal) -> Unit = {},
) {
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    // Долгое нажатие поднимает строку над размытым дневником с меню рядом; не отпуская — унести в другой приём.
    val lift = LocalLift.current
    val lifted = lift?.lifted?.entry?.id == e.id
    var coords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val grab = remember { floatArrayOf(0f, 0f) }
    val actions = LiftActions(onEdit = onClick, onAgain = onAgain, onDelete = onDelete, onMove = onMove)
    // Удержание «заряжается»: пока палец лежит, строка постепенно вдавливается и темнеет — видно,
    // что сейчас что-то случится. Отпустили раньше — пружинит обратно, и это был обычный тап.
    val press = remember { MutableInteractionSource() }
    val charge = remember { Animatable(0f) }
    LaunchedEffect(press, reduced) {
        if (reduced) return@LaunchedEffect
        var job: kotlinx.coroutines.Job? = null
        press.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> {
                    job?.cancel()
                    job = launch { charge.animateTo(1f, tween(LIFT_HOLD_MS.toInt(), easing = PorciaMotion.EmphasizedAccelerate)) }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    job?.cancel()
                    job = launch { charge.animateTo(0f, PorciaMotion.release()) }
                }
            }
        }
    }
    // Только что записанное на миг подсвечивается — глаз сразу находит, куда легла еда.
    val glow = remember { Animatable(if (fresh && !reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (glow.value > 0f) {
            kotlinx.coroutines.delay(600)
            glow.animateTo(0f, tween(2400, easing = PorciaMotion.EmphasizedDecelerate))
        }
    }
    val baseConfig = LocalViewConfiguration.current
    val holdConfig = remember(baseConfig) { HoldConfig(baseConfig) }
    CompositionLocalProvider(LocalViewConfiguration provides holdConfig) {
    Row(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords = it }
            // Пока запись «в руке», на её месте пусто — она сама парит над дневником.
            .graphicsLayer {
                alpha = if (lifted) 0f else 1f
                val sq = 1f - 0.03f * charge.value
                scaleX = sq
                scaleY = sq
            }
            .clip(RoundedCornerShape(14.dp))
            .drawBehind {
                if (glow.value > 0f) drawRect(Color.White.copy(alpha = 0.22f * glow.value))
            }
            .drawWithContent {
                drawContent()
                if (charge.value > 0.01f) drawRect(Color.Black.copy(alpha = 0.14f * charge.value))
            }
            .semantics {
                customActions = Meal.entries.filter { it != e.meal }.map { m ->
                    CustomAccessibilityAction("Перенести в «${m.title.lowercase()}»") { onMove(m); true }
                }
            }
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                role = Role.Button,
                onLongClickLabel = "Ещё действия",
                onLongClick = {
                    val c = coords
                    if (lift != null && c != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        lift.open(e, c, Offset(grab[0], grab[1]), actions)
                    }
                },
                onClick = onClick,
            )
            // Где палец лёг — оттуда и тянем: запись не прыгает центром под палец.
            .liftDrag(lift, e.id, coords = { coords }, onDown = { grab[0] = it.x; grab[1] = it.y })
            .heightIn(min = 48.dp),
    ) {
        EntryRowContent(e)
    }
    }
}

/** Содержимое строки записи — одно и то же в карточке и в «поднятой» копии над дневником. */
@Composable
internal fun EntryRowContent(e: FoodEntryEntity, modifier: Modifier = Modifier) {
    val details = listOfNotNull(
        if (e.grams > 0) "${fmtInt(e.grams)} г" else null,
        "Б ${fmtInt(e.protein)}",
        "Ж ${fmtInt(e.fat)}",
        "У ${fmtInt(e.carbs)}",
    ).joinToString(" · ")
    // Длинное название — в две строки; калории стоят вровень с первой.
    Row(modifier.padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)) {
        EntryBadge(e, Modifier.align(Alignment.CenterVertically))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).alignByBaseline()) {
            Text(e.name, style = PhotoTitle, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(details, style = PhotoDetails, color = Color.White.copy(alpha = 0.84f), maxLines = 1)
        }
        Spacer(Modifier.width(10.dp))
        Text("${fmtApprox(e.kcal, e.spread)} ккал", style = PhotoTitle, color = Color.White, maxLines = 1, modifier = Modifier.alignByBaseline())
    }
}

/** Значок записи: фото продукта или картинка блюда в кружке, а без них — первая буква названия. */
@Composable
private fun EntryBadge(e: FoodEntryEntity, modifier: Modifier = Modifier) {
    val pictures = LocalContext.current.container.pictures
    val dish = remember(e.name) { pictures.dishByName(e.name) }
    val picture: Any? = e.barcode?.let { entryPicture(e) } ?: dish
    Box(modifier.size(26.dp), contentAlignment = Alignment.Center) {
        if (picture != null) {
            AsyncImage(
                model = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape),
            )
        } else {
            // Без картинки — буква названия на белом кружке, как у фото рядом: эмодзи у каждого
            // производителя свои и ярче палитры, а монограмма везде одинаковая и тихая.
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(foodInitial(e.name), style = MonogramText.copy(fontSize = 13.sp, lineHeight = 16.sp), color = Color(0xFF5E5349))
            }
        }
    }
}

/** Что можно добавить одним нажатием: свои частые блюда, а для начала — простые продукты. */
data class QuickFood(
    val label: String,
    val name: String,
    val grams: Double,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val micros: String? = null,
    val barcode: String? = null,
    val spread: Double = 0.0,
)

/** Ряд «+ Творог», «+ Куриная грудка», … и круглый «+» в конце — открыть поиск. */
@Composable
internal fun QuickAddRow(foods: List<QuickFood>, onAdd: (QuickFood) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    // Нажатая кнопка на миг показывает галочку вместо «+»: записано, можно не проверять.
    var done by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(done) {
        if (done != null) {
            kotlinx.coroutines.delay(1600)
            done = null
        }
    }
    val ok = app.porcia.ui.navAccent()
    // Края ряда мягко тают, пока за ними есть кнопки: видно, что ряд листается, и ничего не обрезано ножом.
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val fadeStart by androidx.compose.animation.core.animateFloatAsState(if (state.canScrollBackward) 1f else 0f, tween(PorciaMotion.SHORT), label = "fadeStart")
    val fadeEnd by androidx.compose.animation.core.animateFloatAsState(if (state.canScrollForward) 1f else 0f, tween(PorciaMotion.SHORT), label = "fadeEnd")
    LazyRow(
        modifier
            .fillMaxWidth()
            .graphicsLayer(compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val edge = 24.dp.toPx()
                val dstIn = androidx.compose.ui.graphics.BlendMode.DstIn
                if (fadeStart > 0f) {
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Black.copy(alpha = 1f - fadeStart), 1f to Color.Black, startX = 0f, endX = edge),
                        size = androidx.compose.ui.geometry.Size(edge, size.height),
                        blendMode = dstIn,
                    )
                }
                if (fadeEnd > 0f) {
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - fadeEnd), startX = size.width - edge, endX = size.width),
                        topLeft = Offset(size.width - edge, 0f),
                        size = androidx.compose.ui.geometry.Size(edge, size.height),
                        blendMode = dstIn,
                    )
                }
            },
        state = state,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(foods, key = { it.name }) { f ->
            val added = done == f.name
            Pill(
                onClick = {
                    // Отклик — двойной «тук-тук» дневника, когда запись ляжет.
                    done = f.name
                    onAdd(f)
                },
                label = "Добавить: ${f.label}, ${fmtInt(f.grams)} г",
                accent = if (added) ok else null,
            ) {
                AnimatedContent(
                    targetState = added,
                    transitionSpec = {
                        // Галочка «впрыгивает» с отдачей, плюс уходит быстрее, чем она появляется.
                        (scaleIn(PorciaMotion.detent(), initialScale = 0.3f) + fadeIn(tween(PorciaMotion.SHORT)))
                            .togetherWith(scaleOut(tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate), targetScale = 0.3f) + fadeOut(tween(PorciaMotion.QUICK)))
                    },
                    label = "chipIcon",
                ) { yes ->
                    Icon(
                        if (yes) PlateIcons.Check else PlateIcons.Plus,
                        contentDescription = null,
                        tint = if (yes) ok else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(f.label, style = ChipText, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
        }
        item(key = "more") {
            Pill(onClick = onMore, label = "Найти другую еду", round = true) {
                Icon(PlateIcons.Plus, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun Pill(onClick: () -> Unit, label: String, round: Boolean = false, accent: Color? = null, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val edge by animateColorAsState(accent ?: cs.outlineVariant.copy(alpha = 0.7f), tween(PorciaMotion.MEDIUM), label = "pillEdge")
    val base = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val fill by animateColorAsState(accent?.let { lerp(base, it, 0.12f) } ?: base, tween(PorciaMotion.MEDIUM), label = "pillFill")
    Row(
        Modifier
            .pressScale(source, 0.96f)
            .shadow(if (dark) 0.dp else 3.dp, CircleShape, ambientColor = Color(0x14000000), spotColor = Color(0x22000000))
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, edge, CircleShape)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .height(48.dp)
            .padding(horizontal = if (round) 14.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/**
 * Нижняя строка: поиск (нажатие открывает поиск с клавиатурой), голос, фото и штрихкод — все
 * способы добавить еду в одном месте, под большим пальцем.
 */
@Composable
internal fun DiarySearchBar(
    onSearch: () -> Unit,
    onVoice: () -> Unit,
    onCamera: () -> Unit,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val bar = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val sheets = LocalSheets.current
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to cs.background.copy(alpha = 0f), 0.35f to cs.background.copy(alpha = 0.9f), 1f to cs.background))
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, top = 18.dp, bottom = 10.dp),
    ) {
        val searchSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Row(
            Modifier
                .fillMaxWidth()
                // Открыли поиск — лист поиска вырастает из этой капсулы.
                .sheetOrigin("search")
                .pressScale(searchSource, 0.985f)
                .shadow(16.dp, CircleShape, ambientColor = Color(0x1A000000), spotColor = Color(0x38000000))
                .clip(CircleShape)
                .background(bar)
                .border(1.dp, cs.outlineVariant.copy(alpha = 0.6f), CircleShape)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .height(56.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = searchSource,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.Button,
                        onClickLabel = "Искать",
                        onClick = {
                            sheets?.markOrigin("search")
                            onSearch()
                        },
                    )
                    .semantics { contentDescription = "Поиск еды" }
                    .padding(start = 14.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PlateIcons.Search, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                // Подсказка целиком, как в макете: шрифт чуть уменьшается, а на совсем узком экране
                // подсказка короче — кнопки голоса и камеры рядом говорят сами за себя.
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
                    val measurer = rememberTextMeasurer()
                    val style = TextStyle(fontFamily = Golos, fontSize = 16.5.sp, lineHeight = 22.sp, color = cs.onSurfaceVariant, fontFeatureSettings = "tnum")
                    val room = constraints.maxWidth
                    // Самая полная подсказка, что помещается целиком хотя бы мелким кеглем, — без «…» посреди слова.
                    val hint = remember(room, style) {
                        SEARCH_HINTS.firstOrNull { measurer.measure(it, style.copy(fontSize = 14.sp), maxLines = 1).size.width <= room }
                            ?: SEARCH_HINTS.last()
                    }
                    BasicText(
                        hint,
                        style = style,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 16.5.sp, stepSize = 0.25.sp),
                    )
                }
            }
            Tool(PlateIcons.Mic, "Сказать, что съели", onVoice)
            Tool(PlateIcons.Camera, "Сфотографировать еду", onCamera, origin = "camera")
            // Последняя кнопка стоит у скругления капсулы: отступ справа больше, чтобы её углы шли
            // по дуге капсулы на том же расстоянии, что верх и низ, — иначе она кажется зажатой.
            Tool(PlateIcons.Scan, "Сканировать штрихкод", onScan, trailing = ToolEndInset, origin = "scan")
        }
    }
}

internal val SEARCH_HINTS = listOf("Поиск, голос или фото еды…", "Поиск, голос, фото…", "Поиск еды…")

/**
 * Капсула поиска — 66 dp (поле 56 + по 5 сверху и снизу), квадраты кнопок — 48 dp: до верха и низа
 * капсулы по 9 dp, между квадратами — 8 dp. У правого края капсула скругляется радиусом 33 dp; чтобы угол
 * квадрата (радиус 16 dp) отстоял от дуги на те же 9 dp, его правый край должен быть в 17 dp от края
 * капсулы: 5 — внутренний отступ капсулы, 4 — поле кнопки, остальное — [ToolEndInset].
 */
private val ToolEndInset = 8.dp

/** Кнопка в строке поиска: скруглённый квадрат 48 dp, нажимается вся зона вокруг. */
@Composable
private fun Tool(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    trailing: androidx.compose.ui.unit.Dp = 0.dp,
    /** Лист, который открывает кнопка, вырастает из её квадрата. */
    origin: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val sheets = LocalSheets.current
    val dark = cs.background.luminance() < 0.4f
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .height(56.dp)
            .width(56.dp + trailing)
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                if (origin != null) sheets?.markOrigin(origin)
                onClick()
            }
            .semantics { contentDescription = label }
            .padding(start = 4.dp, end = 4.dp + trailing),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .then(if (origin != null) Modifier.sheetOrigin(origin) else Modifier)
                .pressScale(source, 0.9f)
                .shadow(if (dark) 0.dp else 2.dp, shape, ambientColor = Color(0x10000000), spotColor = Color(0x1A000000))
                .clip(shape)
                .background(if (dark) cs.surfaceContainerHighest else cs.surfaceContainerLowest)
                .border(1.dp, cs.outlineVariant.copy(alpha = 0.8f), shape)
                .indication(source, androidx.compose.material3.ripple()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = cs.onSurface, modifier = Modifier.size(24.dp))
        }
    }
}

/** Высота «К сегодня» вместе с полями: на столько больше отступ под списком, пока она видна. */
internal val TodayPillHeight = 48.dp

/** «К сегодня» — над строкой поиска, когда открыт прошлый день. */
@Composable
internal fun TodayPill(onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(Modifier.height(TodayPillHeight), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .pressScale(source, 0.95f)
                .shadow(10.dp, CircleShape, ambientColor = Color(0x1A000000), spotColor = Color(0x33000000))
                .clip(CircleShape)
                .background(cs.inverseSurface)
                .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
                .height(40.dp)
                .padding(start = 12.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PlateIcons.ChevronRight, contentDescription = null, tint = cs.inverseOnSurface, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("К сегодня", style = PillText.copy(fontSize = 14.sp), color = cs.inverseOnSurface)
        }
    }
}

/** Эмодзи блюда по названию: сначала составные блюда, потом продукты. Ничего не нашлось — тарелка. */
private val EMOJI: List<Pair<List<String>, String>> = listOf(
    listOf("суп", "борщ", "щи ", "солянк", "бульон", "уха ", "рассольник") to "🍲",
    listOf("салат", "винегрет") to "🥗",
    listOf("пицц") to "🍕",
    listOf("бургер", "гамбургер", "чизбургер") to "🍔",
    listOf("бутерброд", "сэндвич", "тост") to "🥪",
    listOf("шаурм", "шаверм", "ролл с", "буррито") to "🌯",
    listOf("суши", "ролл") to "🍣",
    listOf("пельмен", "вареник", "манты", "хинкал") to "🥟",
    listOf("блин", "оладь", "панкейк") to "🥞",
    listOf("омлет", "яичниц", "глазунь") to "🍳",
    // Напитки — раньше молочного: «кофе с молоком» — это кофе.
    listOf("кофе", "латте", "капучино", "эспрессо", "американо") to "☕",
    listOf("чай ") to "🍵",
    listOf("сырник", "запеканк", "творож", "творог") to "🥣",
    listOf("каша", "овсян", "гречк", "пшён", "пшен", "манк", "мюсли", "гранол", "хлопь") to "🥣",
    listOf("плов", "рис ", "рисов") to "🍚",
    listOf("макарон", "паста", "спагетт", "лапш", "вермишел") to "🍝",
    listOf("фри ") to "🍟",
    listOf("картоф", "картош", "пюре") to "🥔",
    // Яйца — раньше птицы: «яйца куриные» — это яйца.
    listOf("яйц", "яйко") to "🥚",
    listOf("курин", "курица", "индейк", "грудк", "крыл", "бедр") to "🍗",
    listOf("говяд", "свинин", "баранин", "телят", "мяс", "котлет", "стейк", "фарш", "шашлык", "колбас", "сосиск") to "🥩",
    listOf("кревет", "кальмар", "мидии") to "🍤",
    listOf("рыб", "лосос", "сёмг", "семг", "форел", "тунец", "треск", "минтай", "скумбри", "сельд", "горбуш") to "🐟",
    listOf("хлеб", "батон", "лаваш", "багет", "хлебц") to "🍞",
    listOf("круассан", "булоч", "пирож", "выпечк", "пирог", "слойк") to "🥐",
    listOf("торт", "пирожн", "чизкейк", "десерт") to "🍰",
    listOf("печень", "кекс", "маффин", "вафл") to "🍪",
    listOf("шоколад") to "🍫",
    listOf("морожен", "пломбир") to "🍦",
    listOf("конфет", "мармелад", "зефир", "пастил") to "🍬",
    listOf("сыр") to "🧀",
    listOf("молок", "кефир", "ряженк", "йогурт", "простокваш", "айран") to "🥛",
    listOf("сок ", "смузи", "морс", "компот") to "🧃",
    listOf("пиво ") to "🍺",
    listOf("вино ") to "🍷",
    listOf("вода") to "💧",
    listOf("яблок") to "🍎",
    listOf("банан") to "🍌",
    listOf("апельсин", "мандарин") to "🍊",
    listOf("груш") to "🍐",
    listOf("виноград", "изюм") to "🍇",
    listOf("клубник", "земляник", "малин") to "🍓",
    listOf("черник", "голубик", "ягод") to "🫐",
    listOf("арбуз", "дын") to "🍉",
    listOf("персик", "абрикос", "нектарин") to "🍑",
    listOf("киви") to "🥝",
    listOf("авокадо") to "🥑",
    listOf("лимон") to "🍋",
    listOf("огур") to "🥒",
    listOf("помидор", "томат") to "🍅",
    listOf("морков") to "🥕",
    listOf("брокол") to "🥦",
    listOf("капуст", "шпинат", "зелен") to "🥬",
    listOf("перец") to "🫑",
    listOf("кукуруз") to "🌽",
    listOf("гриб", "шампиньон") to "🍄",
    listOf("орех", "миндал", "арахис", "фисташ", "кешью") to "🥜",
)

/** «Сырой» — не «сыр»: морковь сырая не должна получать кусок сыра. «С сыром» не трогаем. */
private val RAW = Regex("сыр(ой|ая|ое|ые|ого|ых|ую)")

/** Монограмма блюда без картинки: заглавная первая буква названия («творог» → «Т»). */
internal fun foodInitial(name: String): String =
    name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "·"

/** Буква-монограмма вместо картинки блюда. */
internal val MonogramText = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 18.sp)

internal fun foodEmoji(name: String): String {
    val n = name.lowercase().replace(RAW, "") + " "
    return EMOJI.firstOrNull { (keys, _) -> keys.any { it in n } }?.second ?: "🍽️"
}
