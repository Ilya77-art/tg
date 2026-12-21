package app.porcia.ui.diary

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.stateDescription
import app.porcia.R
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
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

/** Плашка открывает список записей, плюс добавляет еду именно в этот приём. */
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
    val kcal = entries.sumOf { it.kcal }
    val spread = Spread.ofSum(entries.map { it.kcal to it.spread })
    val pictures = LocalContext.current.container.pictures
    val own = remember(entries) { entries.sortedByDescending { it.kcal }.firstNotNullOfOrNull { pictures.own(it) } }
    val day = entries.firstOrNull()?.epochDay
    var expanded by rememberSaveable(day, meal) { mutableStateOf(false) }
    Column(modifier.liftTarget(LocalLift.current, meal).clip(RoundedCornerShape(15.dp)).background(Wood)) {
        MealBanner(meal, "${fmtApprox(kcal, spread)} ккал", own, expanded, { expanded = !expanded }, onAdd)
        if (expanded) {
            val first = entries.minOfOrNull { it.createdAt }
            val clock = first?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime().format(time) }
            if (clock != null) Text(clock, style = PhotoDetails, color = Color.White, modifier = Modifier.padding(start = 16.dp, top = 6.dp))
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

private val Wood = Color(0xFF351D0D)
private val Terracotta = Color(0xFFB54D22)

@Composable
private fun MealBanner(
    meal: Meal, detail: String, photo: File?, expanded: Boolean?, onOpen: () -> Unit, onAdd: () -> Unit,
) {
    val cover = when (meal) {
        Meal.BREAKFAST -> R.drawable.diary_breakfast
        Meal.LUNCH -> R.drawable.diary_lunch
        Meal.DINNER -> R.drawable.diary_dinner
        Meal.SNACK -> null
    }
    Box(Modifier.fillMaxWidth().background(Wood)) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
            if (photo != null || cover == null) {
                val model = photo ?: LocalContext.current.container.pictures.dish("nuts")
                AsyncImage(model, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                    Image(
                        painterResource(cover), null,
                        Modifier.fillMaxWidth(0.70f).fillMaxHeight(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                0.02f to Wood, 0.30f to Wood.copy(alpha = 0.98f),
                0.48f to Wood.copy(alpha = 0.20f), 0.67f to Color.Transparent, 1f to Wood.copy(alpha = 0.19f),
            )))
        }
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f)
                    .clickable(role = Role.Button, onClickLabel = if (expanded == null) "Добавить" else if (expanded) "Свернуть" else "Раскрыть", onClick = onOpen)
                    .semantics { if (expanded != null) stateDescription = if (expanded) "Раскрыто" else "Свёрнуто" }
                    .heightIn(min = 76.dp).padding(horizontal = 17.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(meal.title, style = PhotoTitle.copy(fontSize = 21.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
                    color = Color.White, modifier = Modifier.semantics { heading() })
                Text(detail, style = PhotoTitle.copy(fontSize = 17.sp, lineHeight = 21.sp), color = Color.White)
            }
            androidx.compose.material3.IconButton(onClick = onAdd, modifier = Modifier.size(48.dp)) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color(0xB3936D52))
                        .border(1.dp, Color.White.copy(alpha = 0.58f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PlateIcons.Plus, "Добавить в ${meal.title.lowercase()}", tint = Color.White, modifier = Modifier.size(23.dp))
                }
            }
        }
    }
}

@Composable
internal fun EmptyMealCard(
    meal: Meal,
    repeat: RepeatMeal?,
    day: java.time.LocalDate,
    onAdd: () -> Unit,
    onRepeat: (RepeatMeal) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(day.toEpochDay(), meal) { mutableStateOf(false) }
    Column(modifier.liftTarget(LocalLift.current, meal).clip(RoundedCornerShape(15.dp)).background(Wood)) {
        MealBanner(
            meal, if (repeat == null) "Добавить" else "Как ${whenLabel(repeat.from, day)}?",
            null, if (repeat == null) null else expanded,
            onOpen = { if (repeat != null) expanded = !expanded else onAdd() }, onAdd = onAdd,
        )
        if (repeat != null && expanded) {
            Box(Modifier.padding(start = 8.dp, bottom = 8.dp)) {
                GlassRepeatRow(repeat, day) { onRepeat(repeat) }
            }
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

/** Первые три плитки занимают всю ширину. Остальные доступны горизонтальной прокруткой. */
@Composable
internal fun QuickAddRow(foods: List<QuickFood>, onAdd: (QuickFood) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val pictures = LocalContext.current.container.pictures
    val cs = MaterialTheme.colorScheme
    val ink = if (cs.background.luminance() < 0.4f) cs.onSurface else Color(0xFF0C331D)
    var done by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(done) {
        if (done != null) {
            kotlinx.coroutines.delay(1600)
            done = null
        }
    }
    Column(modifier.fillMaxWidth()) {
        Text(
            "Добавить снова", color = ink, fontFamily = Golos, fontSize = 20.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 14.dp, bottom = 7.dp).semantics { heading() },
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = ((maxWidth - 32.dp) / 3).coerceIn(84.dp, 152.dp)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(foods, key = { it.name }) { f ->
                    val model = remember(f.name, f.barcode) {
                        f.barcode?.let(pictures::cachedProduct) ?: pictures.dishByName(f.name)
                    }
                    val added = done == f.name
                    Column(
                        Modifier.width(width).clip(RoundedCornerShape(15.dp)).background(cs.surfaceContainerLow)
                            .clickable(role = Role.Button, onClickLabel = "Добавить ${fmtInt(f.grams)} г") {
                                done = f.name
                                onAdd(f)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.48f), contentAlignment = Alignment.Center) {
                            if (model != null) {
                                AsyncImage(model, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                            } else {
                                Text(foodInitial(f.name), fontFamily = Golos, fontSize = 30.sp, color = ink)
                            }
                            Box(
                                Modifier.align(Alignment.BottomEnd).padding(5.dp).size(28.dp).clip(CircleShape)
                                    .background(if (added) Color(0xFF147141) else Terracotta)
                                    .border(1.5.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(if (added) PlateIcons.Check else PlateIcons.Plus, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(f.label, style = ChipText, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ink,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp))
                    }
                }
                item(key = "more") {
                    androidx.compose.material3.IconButton(onClick = onMore) {
                        Icon(PlateIcons.Plus, "Найти другую еду", tint = ink)
                    }
                }
            }
        }
    }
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
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to cs.background.copy(alpha = 0f), 0.18f to cs.background, 1f to cs.background))
            .navigationBarsPadding().padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().sheetOrigin("search").clip(shape).background(bar)
                .border(1.dp, cs.outlineVariant.copy(alpha = 0.65f), shape).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 50.dp).clickable(role = Role.Button) {
                    sheets?.markOrigin("search")
                    onSearch()
                }.padding(start = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(PlateIcons.Search, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                BasicText(
                    SEARCH_HINTS.first(), style = TextStyle(fontFamily = Golos, fontSize = 17.sp, color = cs.onSurfaceVariant),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 17.sp, stepSize = 0.5.sp),
                )
            }
            androidx.compose.material3.IconButton(onClick = onVoice) {
                Icon(PlateIcons.Mic, "Сказать, что съели", tint = cs.onSurface)
            }
            Box(Modifier.width(1.dp).height(25.dp).background(cs.outlineVariant))
            androidx.compose.material3.IconButton(
                onClick = { sheets?.markOrigin("scan"); onScan() }, modifier = Modifier.sheetOrigin("scan"),
            ) { Icon(PlateIcons.Scan, "Сканировать штрихкод", tint = cs.onSurface) }
        }
        Row(
            Modifier.fillMaxWidth().sheetOrigin("camera").clip(shape).background(Terracotta)
                .clickable(role = Role.Button) { sheets?.markOrigin("camera"); onCamera() }
                .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PlateIcons.Camera, null, tint = Color.White, modifier = Modifier.size(29.dp))
            Spacer(Modifier.width(11.dp))
            BasicText(
                "Сфотографировать еду",
                style = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = Color.White),
                maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = 18.sp, stepSize = 0.5.sp),
            )
        }
    }
}

internal val SEARCH_HINTS = listOf("Найти продукт", "Поиск еды")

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
