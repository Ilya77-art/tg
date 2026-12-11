package app.porcia.ui.sheet

import app.porcia.ui.components.PlateIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.porcia.data.db.Meal
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Что открыто листом поверх приложения — так же, как голосовой ввод: дневник остаётся под ним. */
sealed interface Sheet {
    data class Search(val day: LocalDate, val meal: Meal, val query: String = "") : Sheet
    data class Camera(val day: LocalDate, val meal: Meal, val mode: CameraMode = CameraMode.FOOD) : Sheet
    data class Scan(val day: LocalDate, val meal: Meal) : Sheet
    data class Product(
        val day: LocalDate,
        val meal: Meal,
        val id: String? = null,
        val barcode: String? = null,
        /** Ключ строки поиска, из которой открыли: картинка и название перелетают оттуда. */
        val share: String? = null,
    ) : Sheet

    /** Справочник добавок поверх карточки продукта. */
    data object Additives : Sheet
}

/** Что снимает камера: тарелку, меню кафе или чек из магазина. */
enum class CameraMode(val title: String) {
    FOOD("Еда"),
    MENU("Меню"),
    RECEIPT("Чек"),
}

/** Страница листа: у каждой свои модели экрана — они живут, пока страница открыта. */
@Stable
class SheetEntry internal constructor(val key: Long, val sheet: Sheet) : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

/**
 * Листы поверх приложения. Открытие — «тугое»: лист вырастает из нажатой кнопки и долго, плотно
 * садится. Закрытие — почти без анимации: лист коротко сворачивается и гаснет. Закрыть можно
 * крестиком, жестом «назад» (лист сжимается за пальцем) или смахнув вниз за верхнюю часть.
 */
@Stable
class Sheets {
    internal val stack = mutableStateListOf<SheetEntry>()
    private var counter = 0L
    private val origins = HashMap<String, LayoutCoordinates>()
    private var pendingOrigin: String? = null

    /** Откуда вырастает лист: кнопка, которую нажали (в координатах окна). */
    internal var origin by mutableStateOf<Rect?>(null)
        private set

    /** Лист открыт (или открывается). Закрывается — false, пока он гаснет. */
    var visible by mutableStateOf(false)
        private set

    /** Последнее изменение страниц — шаг назад (тогда уходящая страница просто гаснет поверх). */
    internal var pop by mutableStateOf(false)
        private set

    /** Страницу заменили на месте (сканер → карточка): мягкое проявление без сдвига. */
    internal var replaced by mutableStateOf(false)
        private set

    internal val presence = Animatable(0f)
    internal val drag = Animatable(0f)
    internal var back by mutableFloatStateOf(0f)
    internal var backFromLeft = true
    internal var closing by mutableStateOf(false)

    /** Строка поиска, из которой сейчас откроют карточку (для перелёта картинки и названия). */
    var handoff: String? = null

    fun takeHandoff(): String? = handoff.also { handoff = null }

    /** Открытая страница. */
    val top: Sheet? get() = stack.lastOrNull()?.sheet

    /** Сколько страниц в листе: больше одной — «назад» ведёт на предыдущую, а не закрывает лист. */
    val depth: Int get() = stack.size

    internal fun rememberOrigin(key: String, at: LayoutCoordinates) {
        origins[key] = at
    }

    /** Следующий лист вырастет из этой кнопки, кто бы его ни открыл. */
    fun markOrigin(key: String) {
        pendingOrigin = key
    }

    fun open(sheet: Sheet, from: String? = null) {
        val key = pendingOrigin ?: from
        pendingOrigin = null
        // Место кнопки берём в момент нажатия — со всеми её сдвигами и масштабом на экране.
        origin = key?.let(origins::get)?.takeIf { it.isAttached }?.boundsInRoot()
        stack.clear()
        stack += SheetEntry(counter++, sheet)
        pop = false
        replaced = false
        visible = true
    }

    fun push(sheet: Sheet) {
        if (stack.isEmpty()) return open(sheet)
        pop = false
        replaced = false
        stack += SheetEntry(counter++, sheet)
    }

    fun replaceTop(sheet: Sheet) {
        if (stack.isEmpty()) return open(sheet)
        pop = false
        replaced = true
        stack.removeAt(stack.lastIndex)
        stack += SheetEntry(counter++, sheet)
    }

    /** Назад: на предыдущую страницу листа, а с первой — закрыть лист. */
    fun back() {
        if (stack.size > 1) {
            pop = true
            replaced = false
            stack.removeAt(stack.lastIndex)
        } else {
            close()
        }
    }

    fun close() {
        visible = false
    }

    internal fun finished() {
        if (!visible) stack.clear()
    }

    /** Насколько лист раскрылся: 0 — закрыт, 1 — встал на место. */
    val coverage: Float get() = presence.value

    /** Насколько приложение под листом отступило вглубь: 0 — листа нет, 1 — открыт. */
    fun depthFraction(): Float = presence.value.coerceIn(0f, 1f) * (1f - 0.6f * back)
}

val LocalSheets = staticCompositionLocalOf<Sheets?> { null }

/** Страница внутри листа: первая (крестик «Закрыть») или следующая (стрелка «Назад»). */
class SheetChrome(val root: Boolean)

val LocalSheetChrome = staticCompositionLocalOf<SheetChrome?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalSheetShared = staticCompositionLocalOf<SharedTransitionScope?> { null }
internal val LocalSheetPage = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/** Запомнить кнопку, из которой вырастает лист [key]. */
fun Modifier.sheetOrigin(key: String): Modifier = composed {
    val sheets = LocalSheets.current ?: return@composed this
    onGloballyPositioned { sheets.rememberOrigin(key, it) }
}

/**
 * Общий элемент двух страниц листа (строка поиска → карточка продукта): картинка и название
 * перелетают на новое место, а не пропадают и появляются заново.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.sheetShared(key: String, text: Boolean = false): Modifier = composed {
    val shared = LocalSheetShared.current
    val page = LocalSheetPage.current
    // Назад — без обратного перелёта: страница коротко гаснет, как и весь лист при закрытии.
    if (shared == null || page == null || LocalReducedMotion.current || LocalSheets.current?.pop == true) return@composed this
    with(shared) {
        sharedBounds(
            rememberSharedContentState(key),
            page,
            boundsTransform = { _, _ -> PorciaMotion.sheetOpen() },
            resizeMode = if (text) SharedTransitionScope.ResizeMode.scaleToBounds() else SharedTransitionScope.ResizeMode.RemeasureToBounds,
        )
    }
}

/** Слой листов поверх всего приложения. [page] рисует страницу по её описанию. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SheetLayer(sheets: Sheets, page: @Composable (Sheet) -> Unit) {
    if (sheets.stack.isEmpty()) return
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val holder = rememberSaveableStateHolder()

    LaunchedEffect(sheets.visible) {
        if (sheets.visible) {
            sheets.closing = false
            sheets.back = 0f
            sheets.drag.snapTo(0f)
            if (reduced) sheets.presence.snapTo(1f) else sheets.presence.animateTo(1f, PorciaMotion.sheetOpen())
        } else {
            sheets.closing = true
            if (reduced) {
                sheets.presence.snapTo(0f)
            } else {
                sheets.presence.animateTo(0f, tween(PorciaMotion.CLOSE, easing = PorciaMotion.EmphasizedAccelerate))
            }
            sheets.finished()
        }
    }

    // «Назад» жестом: лист сжимается и отходит от края за пальцем; отпустили — коротко гаснет.
    PredictiveBackHandler(enabled = sheets.visible) { events ->
        try {
            events.collect { e: BackEventCompat ->
                sheets.back = e.progress
                sheets.backFromLeft = e.swipeEdge == BackEventCompat.EDGE_LEFT
            }
            if (sheets.depth > 1) {
                sheets.back()
                scope.launch { animate(sheets.back, 0f, animationSpec = tween(PorciaMotion.CLOSE)) { v, _ -> sheets.back = v } }
            } else {
                sheets.close()
            }
        } catch (e: CancellationException) {
            scope.launch { animate(sheets.back, 0f, animationSpec = PorciaMotion.sheetSettle()) { v, _ -> sheets.back = v } }
            throw e
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val gap = WindowInsets.statusBars.getTop(density) + with(density) { 10.dp.toPx() }
        val target = Rect(0f, gap, w, h)
        val radius = with(density) { 28.dp.toPx() }
        val from = sheets.origin ?: with(density) { Rect(w / 2 - 28.dp.toPx(), h - 76.dp.toPx(), w / 2 + 28.dp.toPx(), h - 20.dp.toPx()) }

        // Подложка: приложение под листом темнеет; нажатие по ней закрывает лист.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.42f * sheets.presence.value.coerceIn(0f, 1f) * (1f - 0.5f * sheets.back) }
                .background(Color.Black)
                .pointerInput(sheets) { detectTapGestures { sheets.close() } },
        )
        Box(
            Modifier
                .fillMaxSize()
                .semantics { traversalIndex = -1f }
                .graphicsLayer {
                    val p = sheets.presence.value
                    val b = sheets.back
                    clip = true
                    if (!sheets.closing) {
                        val r = lerp(from, target, p.coerceIn(0f, 1.02f))
                        val corner = lerpF(from.height / 2f, radius, p.coerceIn(0f, 1f))
                        shape = WindowShape(r, corner, bottom = b > 0f || p < 0.98f)
                    } else {
                        // Закрытие: коротко сворачивается вниз и гаснет — без долгой обратной дороги.
                        shape = WindowShape(target, radius, bottom = true)
                        alpha = p
                        val s = 0.95f + 0.05f * p
                        scaleX = s
                        scaleY = s
                        translationY = (1f - p) * 40.dp.toPx()
                    }
                    translationY += sheets.drag.value
                    if (b > 0f) {
                        val s = 1f - 0.09f * b
                        scaleX *= s
                        scaleY *= s
                        translationX += (if (sheets.backFromLeft) 1f else -1f) * b * 18.dp.toPx()
                    }
                    transformOrigin = TransformOrigin(0.5f, 0.55f)
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(top = with(density) { gap.toDp() })
                    .consumeWindowInsets(WindowInsets.statusBars)
                    .background(MaterialTheme.colorScheme.background)
                    .dragToDismiss(sheets, header = with(density) { 64.dp.toPx() }),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (!sheets.closing) {
                                val p = sheets.presence.value
                                alpha = ((p - 0.28f) / 0.5f).coerceIn(0f, 1f)
                                translationY = (1f - p.coerceIn(0f, 1f)) * 56.dp.toPx()
                            }
                        },
                ) {
                    SharedTransitionLayout {
                        AnimatedContent(
                            targetState = sheets.stack.last(),
                            contentKey = { it.key },
                            transitionSpec = {
                                when {
                                    // Назад внутри листа: прежняя страница уже на месте, верхняя коротко гаснет.
                                    sheets.pop -> (EnterTransition.None togetherWith (fadeOut(tween(PorciaMotion.CLOSE)) + scaleOut(tween(PorciaMotion.CLOSE), targetScale = 0.97f)))
                                        .apply { targetContentZIndex = -1f }
                                    sheets.replaced -> fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60, easing = PorciaMotion.EmphasizedDecelerate)) togetherWith
                                        fadeOut(tween(PorciaMotion.SHORT))
                                    else -> (slideInHorizontally(tween(PorciaMotion.LONG, easing = PorciaMotion.Heavy)) { it / 3 } +
                                        fadeIn(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate))) togetherWith
                                        (scaleOut(tween(PorciaMotion.LONG, easing = PorciaMotion.Heavy), targetScale = 0.94f) +
                                            fadeOut(tween(PorciaMotion.MEDIUM, delayMillis = 160)))
                                }.using(SizeTransform(clip = false))
                            },
                            label = "sheet-page",
                        ) { entry ->
                            CompositionLocalProvider(
                                LocalSheetShared provides this@SharedTransitionLayout,
                                LocalSheetPage provides this,
                                LocalViewModelStoreOwner provides entry,
                                LocalSheetChrome provides SheetChrome(root = sheets.stack.indexOf(entry) <= 0),
                            ) {
                                holder.SaveableStateProvider(entry.key) { page(entry.sheet) }
                            }
                            DisposableEffect(entry) {
                                onDispose {
                                    if (entry !in sheets.stack) {
                                        entry.viewModelStore.clear()
                                        holder.removeState(entry.key)
                                    }
                                }
                            }
                        }
                    }
                }
                // «Ручка» листа: видно, что его можно смахнуть вниз.
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .size(36.dp, 4.dp)
                        .graphicsLayer { alpha = 0.55f }
                        .background(Color(0xFF8E8A84), CircleShape),
                )
            }
        }
    }
}

/**
 * Смахнуть лист вниз за верхнюю часть: лист идёт ровно за пальцем; отпустили дальше пятой
 * части высоты или резко — закрывается, иначе туго возвращается на место.
 */
private fun Modifier.dragToDismiss(sheets: Sheets, header: Float): Modifier = composed {
    val scope = rememberCoroutineScope()
    pointerInput(sheets) {
        val fling = 1100.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.y > header) return@awaitEachGesture
            val tracker = VelocityTracker()
            var start = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                if (over > 0f) change.consume()
            } ?: return@awaitEachGesture
            tracker.addPosition(start.uptimeMillis, start.position)
            var offset = sheets.drag.value
            verticalDrag(start.id) { c ->
                offset = (offset + c.positionChange().y).coerceAtLeast(0f)
                tracker.addPosition(c.uptimeMillis, c.position)
                scope.launch { sheets.drag.snapTo(offset) }
                c.consume()
            }
            val v = tracker.calculateVelocity().y
            if (offset > size.height * 0.2f || v > fling && offset > 24.dp.toPx()) {
                sheets.close()
            } else {
                scope.launch { sheets.drag.animateTo(0f, PorciaMotion.sheetSettle(), initialVelocity = v) }
            }
        }
    }
}

/** Окно листа: прямоугольник со скруглёнными верхними (а пока растёт или сжимается — всеми) углами. */
private class WindowShape(private val r: Rect, private val corner: Float, private val bottom: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = CornerRadius(corner, corner)
        val b = if (bottom) c else CornerRadius.Zero
        return Outline.Rounded(RoundRect(r.left, r.top, r.right, r.bottom, c, c, b, b))
    }
}

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun lerp(a: Rect, b: Rect, t: Float) = Rect(
    lerpF(a.left, b.left, t),
    lerpF(a.top, b.top, t),
    lerpF(a.right, b.right, t),
    lerpF(a.bottom, b.bottom, t),
)

/**
 * Кнопка слева в шапке экрана. В листе на первой странице — крестик «Закрыть» (лист закрывается
 * целиком), на следующих — стрелка «Назад»; вне листа — обычная стрелка.
 */
@Composable
fun SheetNavIcon(onBack: () -> Unit) {
    val chrome = LocalSheetChrome.current
    androidx.compose.material3.IconButton(onClick = onBack) {
        if (chrome?.root == true) {
            androidx.compose.material3.Icon(PlateIcons.Close, contentDescription = "Закрыть")
        } else {
            androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
        }
    }
}

/** В листе шапке не нужен отступ под строку состояния — лист и так начинается ниже неё. */
@Composable
fun sheetBarInsets(): WindowInsets =
    if (LocalSheetChrome.current != null) WindowInsets(0) else androidx.compose.material3.TopAppBarDefaults.windowInsets

/** Фон шапки: в листе — цвет самого листа, чтобы шапка не казалась отдельной полосой. */
@Composable
fun sheetBarColors(): androidx.compose.material3.TopAppBarColors =
    if (LocalSheetChrome.current != null) {
        androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        )
    } else {
        androidx.compose.material3.TopAppBarDefaults.topAppBarColors()
    }
