package app.porcia.ui

import app.porcia.ui.theme.PorciaMotion
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Easing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import app.porcia.ui.theme.LocalReducedMotion

/** Общая сцена переходов между экранами: в ней строка поиска дневника перетекает в поле поиска. */
@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalSharedScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** Видимость текущего экрана в навигации — по ней сцена знает, кто уходит, а кто приходит. */
internal val LocalNavScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

private const val SEARCH_BAR = "search-bar"

/** Держится до 60 % пути, потом быстро гаснет — под уже проявившимся новым содержимым. */
private val LateFade = Easing { t -> ((t - 0.6f) / 0.4f).coerceIn(0f, 1f) }

/** Тяжёлая пружина с едва заметной посадкой: капсула трогается, плывёт снизу вверх и растягивается одним движением. */
private val Glide = BoundsTransform { _: Rect, _: Rect -> spring(dampingRatio = 0.86f, stiffness = 175f) }

/**
 * Строка поиска внизу дневника и поле на экране поиска — одна капсула: при открытии поиска она
 * поднимается наверх и растягивается, при возврате — опускается обратно. Содержимое меняется
 * перекрёстным проявлением. Без анимаций (настройка «Убрать анимацию») — обычный переход.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.searchMorph(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val shared = LocalSharedScope.current ?: return this
    val nav = LocalNavScope.current ?: return this
    if (LocalReducedMotion.current) return this
    return with(shared) {
        this@searchMorph.sharedBounds(
            sharedContentState = rememberSharedContentState(SEARCH_BAR),
            animatedVisibilityScope = nav,
            // Уходящая капсула остаётся под приходящей до конца перехода: капсула всё время сплошная,
            // а новое содержимое проступает поверх старого.
            enter = fadeIn(tween(PorciaMotion.SHORT + 80, delayMillis = 70)),
            exit = fadeOut(tween(PorciaMotion.MEDIUM + 80, easing = LateFade)),
            boundsTransform = Glide,
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(CircleShape),
        )
    }
}
