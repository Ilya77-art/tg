package app.porcia.ui.photo

import app.porcia.ui.components.PlateIcons
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.porcia.domain.food.HandPortions
import app.porcia.domain.food.PhotoScale
import app.porcia.ui.components.NoteText
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import coil3.compose.AsyncImage
import java.io.File
import kotlin.math.min

/** Что найдено в обведённом месте снимка. */
sealed interface LassoState {
    data object Idle : LassoState
    data object Looking : LassoState
    data class Found(val candidates: List<app.porcia.domain.food.FoodCandidate>, val embedding: FloatArray?) : LassoState
    data class Failed(val message: String) : LassoState
}

/** Снимок, вписанный в рамку: где он на экране и как перевести точку экрана в долю кадра и обратно. */
private class Frame(val rect: Rect) {
    fun toImage(p: Offset) = Offset(((p.x - rect.left) / rect.width).coerceIn(0f, 1f), ((p.y - rect.top) / rect.height).coerceIn(0f, 1f))
    fun toScreen(p: Offset) = Offset(rect.left + p.x * rect.width, rect.top + p.y * rect.height)
}

private fun imageSize(file: File): Pair<Int, Int> {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, o)
    return (o.outWidth.takeIf { it > 0 } ?: 4) to (o.outHeight.takeIf { it > 0 } ?: 3)
}

/** Снимок во весь экран на тёмном фоне; [overlay] рисует поверх в рамке снимка. */
@Composable
private fun MarkupScaffold(
    file: File,
    title: String,
    onDismiss: () -> Unit,
    overlay: @Composable (Frame) -> Unit,
    panel: @Composable () -> Unit,
) {
    val (iw, ih) = remember(file) { imageSize(file) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF14120F))) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(PlateIcons.Close, contentDescription = "Закрыть", tint = Color.White) }
                Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
                val w = constraints.maxWidth.toFloat()
                val h = constraints.maxHeight.toFloat()
                val k = min(w / iw, h / ih)
                val rect = Rect(Offset((w - iw * k) / 2, (h - ih * k) / 2), androidx.compose.ui.geometry.Size(iw * k, ih * k))
                AsyncImage(model = file, contentDescription = "Ваше фото", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                overlay(Frame(rect))
            }
            Surface(color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    panel()
                }
            }
        }
    }
}

/**
 * Обвести пропущенное: соус, салат, хлеб с краю — то, что распознавание не заметило. Палец рисует
 * петлю; отпустили — телефон разглядывает только обведённое и предлагает, что это.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LassoDialog(
    vm: PhotoViewModel,
    file: File,
    onDismiss: () -> Unit,
    onSearch: () -> Unit,
) {
    val points = remember { mutableStateListOf<Offset>() }
    var closed by remember { mutableStateOf(false) }
    var tooSmall by remember { mutableStateOf(false) }
    val state = vm.lasso
    MarkupScaffold(
        file = file,
        title = "Обведите пропущенное",
        onDismiss = {
            vm.resetLasso()
            onDismiss()
        },
        overlay = { frame ->
            Canvas(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Обведите пальцем блюдо на снимке" }
                    .pointerInput(frame.rect) {
                        detectDragGestures(
                            onDragStart = { p ->
                                points.clear()
                                closed = false
                                tooSmall = false
                                vm.resetLasso()
                                points += frame.toImage(p)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                points += frame.toImage(change.position)
                            },
                            onDragEnd = {
                                closed = true
                                val xs = points.map { it.x }
                                val ys = points.map { it.y }
                                if (xs.isEmpty()) return@detectDragGestures
                                val box = Rect(xs.min(), ys.min(), xs.max(), ys.max())
                                if (box.width < 0.06f || box.height < 0.06f) {
                                    tooSmall = true
                                } else {
                                    vm.lookAt(file, box)
                                }
                            },
                        )
                    },
            ) {
                if (points.size < 2) return@Canvas
                val path = Path().apply {
                    fillType = PathFillType.EvenOdd
                    val first = frame.toScreen(points.first())
                    moveTo(first.x, first.y)
                    points.drop(1).forEach { p -> frame.toScreen(p).let { lineTo(it.x, it.y) } }
                    if (closed) close()
                }
                if (closed) {
                    // Вне петли снимок притушен — видно, что разглядываем только обведённое.
                    val outside = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(frame.rect)
                        addPath(path)
                    }
                    drawPath(outside, Color.Black.copy(alpha = 0.45f))
                }
                drawPath(path, Color.Black.copy(alpha = 0.35f), style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, Color.White, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        },
        panel = {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    tooSmall -> NoteText("Обведите крупнее: петля должна захватить всё блюдо.")
                    state is LassoState.Looking -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Разглядываем обведённое…")
                    }
                    state is LassoState.Found -> {
                        Text(if (state.candidates.isEmpty()) "Не узнали" else "Это похоже на", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.candidates.take(5).forEach { c ->
                                FilterChip(
                                    selected = vm.isOnPlate(c.food),
                                    onClick = {
                                        vm.addFromLasso(c.food, state.embedding)
                                        onDismiss()
                                    },
                                    label = { Text(c.food.name) },
                                )
                            }
                        }
                        NoteText("Выберите — блюдо ляжет на тарелку. Распознавание запомнит, как оно выглядит у вас.")
                    }
                    state is LassoState.Failed -> NoteText(state.message)
                    else -> NoteText("Обведите пальцем то, что распознавание пропустило: соус, салат, хлеб с краю тарелки.")
                }
                OutlinedButton(
                    onClick = {
                        vm.resetLasso()
                        onSearch()
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Найти в справочнике") }
            }
        },
    )
}

/** Отрезок с двумя ручками: концы — в долях кадра. */
private class Segment(a: Offset, b: Offset) {
    var a by mutableStateOf(a)
    var b by mutableStateOf(b)
}

/**
 * Мерка на снимке: сначала линия вдоль карты или вилки, потом — поперёк блюда. Из двух линий —
 * поперечник блюда в сантиметрах и примерные граммы для выбранного блюда тарелки.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeasureDialog(
    file: File,
    items: List<PlateItem>,
    onDismiss: () -> Unit,
    onGrams: (PlateItem, Double) -> Unit,
) {
    val (iw, ih) = remember(file) { imageSize(file) }
    var reference by remember { mutableStateOf(PhotoScale.Reference.CARD) }
    var step by remember { mutableStateOf(0) }
    var item by remember { mutableStateOf(items.firstOrNull()) }
    val ref = remember { Segment(Offset(0.12f, 0.85f), Offset(0.38f, 0.85f)) }
    val dish = remember { Segment(Offset(0.3f, 0.45f), Offset(0.7f, 0.45f)) }
    val active = if (step == 0) ref else dish

    val refPx = PhotoScale.lengthPx(ref.a.x, ref.a.y, ref.b.x, ref.b.y, iw, ih)
    val dishPx = PhotoScale.lengthPx(dish.a.x, dish.a.y, dish.b.x, dish.b.y, iw, ih)
    val diameter = PhotoScale.diameterCm(dishPx, refPx, reference)
    val target = item
    val grams = if (diameter != null && target != null) {
        val f = target.food
        PhotoScale.grams(diameter, HandPortions.kind(f.name, f.kcal100, f.protein100, f.fat100, f.carbs100))
    } else {
        null
    }

    MarkupScaffold(
        file = file,
        title = if (step == 0) "Мерка: ${reference.title.lowercase()}" else "Поперёк блюда",
        onDismiss = onDismiss,
        overlay = { frame ->
            Canvas(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = if (step == 0) "Протяните линию вдоль мерки" else "Протяните линию поперёк блюда" }
                    .pointerInput(frame.rect, step) {
                        // Тянется ближайший к пальцу конец; касание далеко от обоих — новая линия от этой точки.
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val p = frame.toImage(down.position)
                            val sa = frame.toScreen(active.a)
                            val sb = frame.toScreen(active.b)
                            val da = (sa - down.position).getDistance()
                            val db = (sb - down.position).getDistance()
                            val grab = 40.dp.toPx()
                            var moveA = da <= db
                            if (min(da, db) > grab) {
                                active.a = p
                                active.b = p
                                moveA = false
                            }
                            while (true) {
                                val event = awaitPointerEvent()
                                val c = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                c.consume()
                                val q = frame.toImage(c.position)
                                if (moveA) active.a = q else active.b = q
                            }
                        }
                    },
            ) {
                listOf(ref to (step == 0), dish to (step == 1)).forEach { (seg, on) ->
                    if (seg === dish && step == 0) return@forEach
                    val a = frame.toScreen(seg.a)
                    val b = frame.toScreen(seg.b)
                    val color = if (seg === ref) Color(0xFFFFD27A) else Color.White
                    drawLine(Color.Black.copy(alpha = 0.4f), a, b, strokeWidth = 7.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(color.copy(alpha = if (on) 1f else 0.6f), a, b, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    listOf(a, b).forEach {
                        drawCircle(Color.Black.copy(alpha = 0.4f), radius = 13.dp.toPx(), center = it)
                        drawCircle(color, radius = (if (on) 10 else 7).dp.toPx(), center = it)
                    }
                }
            }
        },
        panel = {
            if (step == 0) {
                Text("Что лежит рядом с тарелкой?", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhotoScale.Reference.entries.forEach { r ->
                        FilterChip(
                            selected = reference == r,
                            onClick = { reference = r },
                            label = { Text("${r.title} · ${fmt1(r.cm).replace(",0", "")} см") },
                        )
                    }
                }
                NoteText("Протяните линию от края до края мерки — по длинной стороне. Снимок сверху точнее, чем сбоку.")
                Button(onClick = { step = 1 }, enabled = refPx >= 8, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Дальше") }
            } else {
                if (items.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.forEach { i ->
                            FilterChip(selected = item === i, onClick = { item = i }, label = { Text(i.food.name) })
                        }
                    }
                }
                Text(
                    if (diameter != null && grams != null) {
                        "≈ ${fmtInt(diameter)} см в поперечнике → ≈ ${fmtInt(grams)} г"
                    } else {
                        "Протяните линию через блюдо, от края до края"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                NoteText("Оценка по площади и обычной высоте порции — ошибка бывает до четверти. Граммы можно поправить.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { step = 0 }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Мерка") }
                    Button(
                        onClick = {
                            if (target != null && grams != null) onGrams(target, grams)
                            onDismiss()
                        },
                        enabled = grams != null && target != null,
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text(grams?.let { "Поставить ${fmtInt(it)} г" } ?: "Поставить") }
                }
            }
        },
    )
}
