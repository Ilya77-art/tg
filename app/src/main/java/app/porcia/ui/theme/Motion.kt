package app.porcia.ui.theme

import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDecay
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/*
 * Движение «Порции». Правила:
 * 1. У всего есть масса. Предмет не срывается с места мгновенно: сначала трогается, потом
 *    разгоняется и долго, мягко садится. Большое — тяжелее и медленнее малого.
 * 2. Пространственное движение (размер, положение, поворот) — пружиной: её можно перехватить
 *    на полпути, и она продолжит с текущей скоростью, без рывка. Посадка — с одним едва
 *    заметным перелётом, как у настоящего предмета, а не «в стенку».
 * 3. Переход — в несколько фаз: замах или нажатие, движение, посадка; соседние части
 *    следуют за главной с запаздыванием, а не все разом.
 * 4. Под пальцем — никакой анимации: жест ведёт элемент 1:1, физика включается после
 *    отпускания. Действие срабатывает только за порогом — с щелчком и видимой «защёлкой».
 * 5. Уход быстрее появления: исчезающее не задерживает взгляд. Закрытие и «назад» — почти без
 *    анимации: лист или экран коротко сворачивается и гаснет, а не уезжает долгой дорогой обратно.
 * 6. Открытие «тугое»: тяжёлый старт, без дрожи и отскока в конце — как выдвинуть плотный ящик.
 * Если в системе отключены анимации, остаются только смены состояний без украшений.
 */
object PorciaMotion {
    /** Инерция: неторопливый старт (предмет надо стронуть), длинная мягкая посадка. */
    val Emphasized = CubicBezierEasing(0.3f, 0f, 0.08f, 1f)

    /** Появление: въезжает уверенно и долго доводится до места. */
    val EmphasizedDecelerate = CubicBezierEasing(0.12f, 0.6f, 0.08f, 1f)

    /** Уход: разгоняется и исчезает, не тормозя в конце. */
    val EmphasizedAccelerate = CubicBezierEasing(0.42f, 0f, 0.85f, 0.25f)

    /** Большие поверхности (экраны, листы): долгий тугой разгон, скольжение и плотная посадка. */
    val Heavy = CubicBezierEasing(0.62f, 0f, 0.08f, 1f)

    /** Смена цвета, исчезновение мелочей. */
    const val QUICK = 150
    const val SHORT = 240
    const val MEDIUM = 420
    const val LONG = 760

    /** Большая хореография: раскрытие экрана, прорисовка графика. */
    const val XLONG = 1150

    /** Шаг «лесенки»: следующая часть трогается на столько позже предыдущей. */
    const val STAGGER = 70L

    /** Закрытие, «назад»: коротко свернуть и погасить — не дольше этого. */
    const val CLOSE = 140

    /** Открытие листа поверх экрана: тяжёлое и тугое — без перелёта, долгая плотная посадка. */
    fun <T> sheetOpen(): SpringSpec<T> = spring(dampingRatio = 0.96f, stiffness = 130f)

    /** Лист после жеста возвращается на место — так же туго, но быстрее: он уже был открыт. */
    fun <T> sheetSettle(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 260f)

    /** Положение и размер: с массой — трогается не мгновенно и чуть перелетает перед посадкой. */
    fun <T> spatial(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 240f)

    /** Большое и тяжёлое (поднятая карточка, лист, экран): медленнее, один заметный перелёт. */
    fun <T> heavy(): SpringSpec<T> = spring(dampingRatio = 0.72f, stiffness = 150f)

    /** Посадка после жеста: без отскока, но с инерцией — не «прилипает» к месту. */
    fun <T> settle(): SpringSpec<T> = spring(dampingRatio = 0.92f, stiffness = 190f)

    /** Числа и заливки: плавно, без отскока, долго — чтобы глаз успел заметить изменение. */
    fun <T> gentle(): SpringSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 80f)

    /** Нажатие: элемент вдавливается ровно, без дрожи. */
    fun <T> press(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 520f)

    /** Отпускание: возвращается с отдачей — чуть больше исходного, потом на место. */
    fun <T> release(): SpringSpec<T> = spring(dampingRatio = 0.46f, stiffness = 300f)

    /** «Защёлка» порога жеста: значок или подложка коротко вздрагивают. */
    fun <T> detent(): SpringSpec<T> = spring(dampingRatio = 0.4f, stiffness = 520f)
}

/** Системная настройка «Отключить анимацию» (масштаб длительности 0). */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
internal fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        runCatching { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** Пружина или мгновенная смена, если анимации отключены. */
@Composable
fun <T> motionSpec(spec: AnimationSpec<T>): AnimationSpec<T> = if (LocalReducedMotion.current) snap() else spec

/**
 * Нажатие в две фазы. Палец лёг — элемент ровно вдавливается. Палец отпущен — возвращается
 * с отдачей, чуть больше исходного, и садится на место. Короткое касание сначала «дожимается»
 * до конца, иначе быстрый тап был бы невидим и не ощущался. Если касание отменено (начали
 * листать), элемент просто тихо возвращается — без отдачи: нажатия не было.
 */
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.95f): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val scale = remember { Animatable(1f) }
    LaunchedEffect(source, reduced, pressed) {
        if (reduced) {
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        var job: Job? = null
        source.interactions.collect { i ->
            when (i) {
                is PressInteraction.Press -> {
                    job?.cancel()
                    job = launch { scale.animateTo(pressed, PorciaMotion.press()) }
                }
                is PressInteraction.Release -> {
                    job?.cancel()
                    job = launch {
                        val depth = (1f - scale.value) / (1f - pressed)
                        if (depth < 0.75f) scale.animateTo(pressed, tween(110, easing = PorciaMotion.EmphasizedAccelerate))
                        scale.animateTo(1f, PorciaMotion.release())
                    }
                }
                is PressInteraction.Cancel -> {
                    job?.cancel()
                    job = launch { scale.animateTo(1f, PorciaMotion.settle()) }
                }
            }
        }
    }
    graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** Нажимаемый элемент со сжатием и стандартной волной. */
fun Modifier.springClickable(
    role: Role = Role.Button,
    pressed: Float = 0.95f,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    this
        .pressScale(source, pressed)
        .clickable(source, LocalIndication.current, role = role, onClickLabel = onClickLabel, onClick = onClick)
}

/**
 * Однократное появление в три фазы: карточка проступает, поднимается снизу на 28 dp и садится
 * с едва заметным перелётом, а заодно «дорастает» из 97,5% до полного размера. Задержка по
 * номеру — карточки экрана выезжают лесенкой, а не все разом. Проигрывается один раз за жизнь
 * экрана: при возврате на вкладку или назад карточки уже на месте, двигается только сам переход.
 */
fun Modifier.appear(index: Int = 0): Modifier = composed {
    val reduced = LocalReducedMotion.current
    var played by rememberSaveable { mutableStateOf(reduced) }
    val rise = remember { Animatable(if (played) 1f else 0f) }
    val fade = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (rise.value < 1f) {
            delay(index.coerceIn(0, 8) * PorciaMotion.STAGGER)
            launch { fade.animateTo(1f, tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate)) }
            rise.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 150f))
        }
        played = true
    }
    graphicsLayer {
        val p = rise.value
        alpha = fade.value
        translationY = (1f - p) * 28.dp.toPx()
        val s = 0.975f + 0.025f * p.coerceAtMost(1f)
        scaleX = s
        scaleY = s
    }
}

/**
 * Число, которое «досчитывает» до нового значения. Цифры одинаковой ширины, чтобы строка
 * не дрожала во время счёта. [from] — откуда начать при первом показе (обычно 0).
 */
@Composable
fun AnimatedNumber(
    value: Double,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    from: Double? = 0.0,
    maxLines: Int = 1,
) {
    val reduced = LocalReducedMotion.current
    val anim = remember { Animatable(if (reduced || from == null) value.toFloat() else from.toFloat()) }
    LaunchedEffect(value) {
        // Пружина, а не отрезок времени: если число поменялось на ходу (две записи подряд),
        // счёт продолжается с текущей скоростью, без рывка.
        if (reduced) anim.snapTo(value.toFloat()) else anim.animateTo(value.toFloat(), spring(dampingRatio = 1f, stiffness = 42f))
    }
    // В конце — точное значение, а не округлённый Float.
    val shown = if (kotlin.math.abs(anim.value - value.toFloat()) < 1e-3f) value else anim.value.toDouble()
    Text(format(shown), modifier, style = style.merge(TabularNumbers), color = color, maxLines = maxLines)
}

/**
 * Прокрутка с весом: тот же системный «бросок», но список тяжелее — после взмаха проезжает меньше
 * и раньше останавливается. Под пальцем прокрутка по-прежнему идёт ровно за ним.
 */
@Composable
fun heavyFling(): androidx.compose.foundation.gestures.FlingBehavior {
    val decay = androidx.compose.animation.rememberSplineBasedDecay<Float>()
    val reduced = LocalReducedMotion.current
    return remember(decay, reduced) { HeavyFling(decay, if (reduced) 1f else HEAVY_FLING) }
}

/** Какая доля скорости пальца уходит в бросок: меньше — список «тяжелее». */
private const val HEAVY_FLING = 0.72f

private class HeavyFling(
    private val decay: androidx.compose.animation.core.DecayAnimationSpec<Float>,
    private val share: Float,
) : androidx.compose.foundation.gestures.FlingBehavior {
    override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
        if (kotlin.math.abs(initialVelocity) < 1f) return initialVelocity
        var left = initialVelocity * share
        var last = 0f
        androidx.compose.animation.core.AnimationState(0f, left).animateDecay(decay) {
            val delta = value - last
            val used = scrollBy(delta)
            last = value
            left = velocity
            // Упёрлись в край — остаток скорости отдаём дальше (эффекту края), не крутим вхолостую.
            if (kotlin.math.abs(delta - used) > 0.5f) cancelAnimation()
        }
        return left
    }
}
