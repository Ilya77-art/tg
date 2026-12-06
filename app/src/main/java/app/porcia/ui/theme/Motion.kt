package app.porcia.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/*
 * Движение «Порции». Три правила:
 * 1. Пространственное движение (размер, положение, поворот) — пружиной: её можно перехватить
 *    на полпути, и она продолжит с текущей скоростью, без рывка.
 * 2. Появление — короткое замедление: элемент «приезжает» и мягко встаёт на место.
 * 3. Под пальцем — никакой анимации: жест ведёт элемент 1:1, физика включается после отпускания.
 * Если в системе отключены анимации, остаются только смены состояний без украшений.
 */
object PorciaMotion {
    /** Резкий старт, мягкая посадка — для появления и переходов. */
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    const val SHORT = 160
    const val MEDIUM = 280
    const val LONG = 520

    /** Положение и размер: быстро и почти без отскока. */
    fun <T> spatial(): SpringSpec<T> = spring(dampingRatio = 0.86f, stiffness = 420f)

    /** Числа и заливки: плавно, без отскока, чуть дольше — чтобы глаз успел заметить изменение. */
    fun <T> gentle(): SpringSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 140f)

    /** Отклик на нажатие: быстрая пружина с лёгким отскоком на отпускании. */
    fun <T> press(): SpringSpec<T> = spring(dampingRatio = 0.6f, stiffness = 900f)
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
 * Нажатие чуть сжимает элемент: обратная связь видна даже под пальцем, где не видно ripple.
 * Сжатие и возврат — пружиной, поэтому быстрое касание не обрывает анимацию.
 */
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.96f): Modifier = composed {
    val isPressed by source.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(
        if (isPressed && !reduced) pressed else 1f,
        PorciaMotion.press(),
        label = "press",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Нажимаемый элемент со сжатием и стандартной волной. */
fun Modifier.springClickable(
    role: Role = Role.Button,
    pressed: Float = 0.96f,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    this
        .pressScale(source, pressed)
        .clickable(source, LocalIndication.current, role = role, onClickLabel = onClickLabel, onClick = onClick)
}

/**
 * Однократное появление: прозрачность и сдвиг снизу на 24 dp, с задержкой по номеру —
 * карточки экрана выезжают «лесенкой», а не все разом.
 */
fun Modifier.appear(index: Int = 0): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) {
            progress.animateTo(
                1f,
                tween(durationMillis = 420, delayMillis = index.coerceIn(0, 8) * 50, easing = PorciaMotion.EmphasizedDecelerate),
            )
        }
    }
    graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 24.dp.toPx()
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
        if (reduced) anim.snapTo(value.toFloat()) else anim.animateTo(value.toFloat(), tween(700, easing = PorciaMotion.Emphasized))
    }
    // В конце — точное значение, а не округлённый Float.
    val shown = if (kotlin.math.abs(anim.value - value.toFloat()) < 1e-3f) value else anim.value.toDouble()
    Text(format(shown), modifier, style = style.merge(TabularNumbers), color = color, maxLines = maxLines)
}
