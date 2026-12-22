package app.porcia.ui.diary

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import app.porcia.ui.components.GramField
import app.porcia.ui.food.fieldText
import app.porcia.ui.parseNumber
import app.porcia.domain.food.reweigh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.porcia.container
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.Meal
import app.porcia.domain.food.Spread
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SwipeToDelete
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
import kotlinx.coroutines.launch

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


/** Белый текст поверх фото: лёгкая тень, чтобы он читался и на светлой тарелке. */
private val OnPhoto = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1.5f), blurRadius = 6f)
internal val PhotoTitle = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, shadow = OnPhoto, fontFeatureSettings = "tnum")
internal val PhotoDetails = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 16.sp, shadow = OnPhoto, fontFeatureSettings = "tnum")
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

/** Список приёмов показывает реальные названия блюд. Разворачиваем для изменения порций. */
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
    onWeight: (FoodEntryEntity) -> Unit = {},
) {
    val kcal = entries.sumOf { it.kcal }
    val spread = Spread.ofSum(entries.map { it.kcal to it.spread })
    val pictures = LocalContext.current.container.pictures
    val own = remember(entries) {
        entries.firstNotNullOfOrNull { pictures.own(it) }
            ?: entries.firstNotNullOfOrNull { it.barcode?.let(pictures::cachedProduct) ?: pictures.dishByName(it.name) }
    }
    val day = entries.firstOrNull()?.epochDay
    var expanded by rememberSaveable(day, meal) { mutableStateOf(false) }
    var editId by rememberSaveable(day, meal) { mutableStateOf<Long?>(null) }
    val single = entries.singleOrNull()?.takeIf { it.grams > 0 }
    val editSingle: () -> Unit = {
        expanded = true
        editId = single?.id
    }
    val description = remember(entries) {
        entries.joinToString(" · ") { entry ->
            if (entries.size == 1 && entry.grams > 0) "${entry.name}, ${fieldText(entry.grams)} г" else entry.name
        }
    }
    Column(modifier.liftTarget(LocalLift.current, meal)) {
        MealLine(
            meal, "${fmtApprox(kcal, spread)} ккал", if (expanded) null else description,
            own, expanded, { expanded = !expanded; editId = null }, onAdd,
            onDetail = if (single != null) editSingle else null,
        )
        if (expanded) {
            entries.forEach { e ->
                key(e.id) {
                    if (editId == e.id && e.grams > 0) {
                        InlinePortion(e, cancel = { editId = null }) { updated ->
                            editId = null
                            onWeight(updated)
                        }
                    } else {
                        // Смахнуть влево — удалить; подложка проступает только под самой строкой.
                        SwipeToDelete(onDelete = { onDelete(e) }, actionLabel = "Удалить «${e.name}»", background = Color.Transparent) {
                            PhotoEntryRow(
                                e,
                                fresh = e.id in fresh,
                                onClick = { onOpen(e) },
                                onWeight = { editId = e.id },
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
}

@Composable
private fun MealLine(
    meal: Meal, amount: String?, detail: String?, photo: Any?, expanded: Boolean?,
    onOpen: () -> Unit, onAdd: () -> Unit,
    onDetail: (() -> Unit)? = null, onRepeatQuick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val label = when (expanded) {
        null -> "Добавить еду"
        true -> "Свернуть"
        false -> "Показать записи"
    }
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = cs.outlineVariant)
    Row(
        Modifier.fillMaxWidth().padding(end = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .clickable(role = Role.Button, onClickLabel = label, onClick = onOpen)
                .semantics { if (expanded != null) stateDescription = if (expanded) "Раскрыто" else "Свёрнуто" }
                .heightIn(min = if (amount == null) 62.dp else 76.dp)
                .padding(start = 17.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (photo == null) {
                MealStamp(meal)
            } else {
                AsyncImage(photo, null, Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(meal.title, fontFamily = Golos, fontSize = 17.sp, lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold, color = cs.onSurface, modifier = Modifier.semantics { heading() })
                    if (expanded != null) Icon(if (expanded) PlateIcons.ChevronUp else PlateIcons.ChevronDown,
                        null, tint = cs.onSurfaceVariant, modifier = Modifier.padding(start = 5.dp).size(14.dp))
                }
                if (detail != null) {
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier
                            .then(if (onDetail == null) Modifier else Modifier.clickable(
                                role = Role.Button, onClickLabel = "Изменить вес", onClick = onDetail))
                            .padding(top = 3.dp, end = 6.dp))
                }
            }
            if (amount != null) Text(amount, style = MaterialTheme.typography.titleSmall, color = cs.onSurface,
                modifier = Modifier.padding(start = 5.dp), maxLines = 1)
        }
        if (onRepeatQuick != null) TextButton(onClick = onRepeatQuick) { Text("Повторить") }
        IconButton(onClick = onAdd, modifier = Modifier.size(48.dp)) {
            Icon(PlateIcons.Plus, "Добавить в ${meal.title.lowercase()}", tint = cs.primary, modifier = Modifier.size(32.dp).clip(CircleShape).background(cs.primaryContainer).padding(5.dp))
        }
    }
}

@Composable
internal fun EmptyMealCard(
    meal: Meal, repeat: RepeatMeal?, day: java.time.LocalDate,
    onAdd: () -> Unit, onRepeat: (RepeatMeal) -> Unit, modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(day.toEpochDay(), meal) { mutableStateOf(false) }
    var busy by remember(day, meal) { mutableStateOf(false) }
    val repeatOnce: () -> Unit = {
        if (repeat != null && !busy) {
            busy = true
            onRepeat(repeat)
        }
    }
    LaunchedEffect(busy) { if (busy) { kotlinx.coroutines.delay(1000); busy = false } }
    Column(modifier.liftTarget(LocalLift.current, meal)) {
        MealLine(
            meal, null, repeat?.let { "Как ${whenLabel(it.from, day)} · ${fmtInt(it.kcal)} ккал" },
            null, if (repeat == null) null else expanded,
            { if (repeat != null) expanded = !expanded else onAdd() }, onAdd,
            onRepeatQuick = if (repeat != null && !expanded) repeatOnce else null,
        )
        if (repeat != null && expanded) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { repeatOnce() }
                    .heightIn(min = 48.dp).padding(start = 59.dp, end = 20.dp, top = 6.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(repeat.entries.joinToString(", ") { it.name }, modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                Text("+ ${fmtInt(repeat.kcal)} ккал", modifier = Modifier.padding(start = 10.dp),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun PhotoEntryRow(
    e: FoodEntryEntity,
    fresh: Boolean,
    onClick: () -> Unit,
    onWeight: () -> Unit,
    onAgain: () -> Unit = {},
    onDelete: () -> Unit = {},
    onMove: (Meal) -> Unit = {},
) {
    val highlight = MaterialTheme.colorScheme.primary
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
                if (glow.value > 0f) drawRect(highlight.copy(alpha = 0.14f * glow.value))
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
        EntryRowContent(e, onWeight = onWeight)
    }
    }
}

/** Содержимое строки записи используется и в меню переноса. */
@Composable
internal fun EntryRowContent(e: FoodEntryEntity, modifier: Modifier = Modifier, lifted: Boolean = false, onWeight: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val ink = if (lifted) Color.White else cs.onSurface
    val muted = if (lifted) Color.White.copy(alpha = 0.85f) else cs.onSurfaceVariant
    val details = listOfNotNull(
        if (e.grams > 0 && onWeight == null) "${fieldText(e.grams)} г" else null,
        "Б ${fmtInt(e.protein)}", "Ж ${fmtInt(e.fat)}", "У ${fmtInt(e.carbs)}",
    ).joinToString(" · ")
    Row(modifier.padding(start = 24.dp, end = 22.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val picture = entryPicture(e)
        if (picture != null) {
            AsyncImage(picture, null, Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(e.name, style = MaterialTheme.typography.bodyLarge, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(details, style = MaterialTheme.typography.bodySmall, color = muted)
        }
        Spacer(Modifier.width(10.dp))
        if (onWeight != null && e.grams > 0) TextButton(onClick = onWeight,
            modifier = Modifier.semantics { contentDescription = "Изменить вес · ${e.name}" }) {
            Text("${fieldText(e.grams)} г")
        }
        Text("${fmtApprox(e.kcal, e.spread)} ккал", style = MaterialTheme.typography.bodyMedium, color = ink)
    }
}

/** Последняя порция из реальной записи. */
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

@Composable
internal fun QuickAddRow(foods: List<QuickFood>, onAdd: (QuickFood) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
    if (foods.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = cs.outlineVariant)
        Text("Добавить снова", color = cs.onSurface, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 20.dp, top = 15.dp, bottom = 8.dp).semantics { heading() })
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(foods, key = { (it.barcode ?: "") + "/" + it.name }) { f ->
                Row(
                    Modifier.widthIn(max = 210.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainer)
                        .clickable(role = Role.Button, onClickLabel = "Добавить ${f.name}") { onAdd(f) }
                        .heightIn(min = 54.dp).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(f.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                        Text("${fmtInt(f.grams)} г · ${fmtApprox(f.kcal, f.spread)} ккал", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Icon(PlateIcons.Plus, null, tint = cs.primary, modifier = Modifier.padding(start = 10.dp).size(18.dp))
                }
            }
            item { IconButton(onClick = onMore) { Icon(PlateIcons.Search, "Найти другое блюдо", tint = cs.primary) } }
        }
    }
}

@Composable
internal fun DiarySearchBar(
    onSearch: () -> Unit,
    onVoice: () -> Unit,
    onCamera: () -> Unit,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val sheets = LocalSheets.current
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fillMaxWidth().background(cs.background).navigationBarsPadding()) {
        HorizontalDivider(color = cs.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).sheetOrigin("search").clip(shape).background(cs.surfaceContainerLow)
                    .border(1.dp, cs.outlineVariant, shape).padding(end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 56.dp).clickable(role = Role.Button) {
                        sheets?.markOrigin("search")
                        onSearch()
                    }.padding(start = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(PlateIcons.Search, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(21.dp))
                    Spacer(Modifier.width(8.dp))
                    BasicText(
                        SEARCH_HINTS.first(), style = TextStyle(fontFamily = Golos, fontSize = 16.sp, color = cs.onSurfaceVariant),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 16.sp, stepSize = 0.5.sp),
                    )
                }
                IconButton(onClick = onVoice) { Icon(PlateIcons.Mic, "Сказать, что съели", tint = cs.onSurface) }
                IconButton(onClick = { sheets?.markOrigin("scan"); onScan() }, modifier = Modifier.sheetOrigin("scan")) {
                    Icon(PlateIcons.Scan, "Сканировать штрихкод", tint = cs.onSurface)
                }
            }
            Box(
                Modifier.size(56.dp).sheetOrigin("camera").clip(shape).background(Color(0xFFBC4221))
                    .clickable(role = Role.Button) { sheets?.markOrigin("camera"); onCamera() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(PlateIcons.Camera, "Сфотографировать еду", tint = Color.White, modifier = Modifier.size(28.dp))
            }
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

@Composable
internal fun InlinePortion(entry: FoodEntryEntity, cancel: () -> Unit, save: (FoodEntryEntity) -> Unit) {
    var text by rememberSaveable(entry.id, entry.grams) { mutableStateOf(fieldText(entry.grams)) }
    val grams = parseNumber(text)?.takeIf { it in .1..10000.0 }
    val preview = grams?.let { entry.reweigh(it) }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerLow).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(entry.name, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        GramField(text, { text = it }, Modifier.fillMaxWidth(), start = entry.grams, foodName = entry.name)
        if (preview != null) {
            Text("${fmtApprox(preview.kcal, preview.spread)} ккал    Б ${fmtInt(preview.protein)}    Ж ${fmtInt(preview.fat)}    У ${fmtInt(preview.carbs)}",
                style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = cancel) { Text("Отмена") }
            Spacer(Modifier.width(10.dp))
            Button(onClick = { if (preview != null) save(preview) }, enabled = preview != null) { Text("Сохранить") }
        }
    }
}
