package app.porcia.ui.diary

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.searchMorph
import app.porcia.ui.theme.PorciaMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.exp

/**
 * «Потянуть, чтобы искать», как Spotlight: от самого верха дневник тянется вниз с сопротивлением,
 * в открывшейся щели из точки вытягивается капсула поиска. За порогом — щелчок и «Отпустите»;
 * отпустили — капсула перетекает в поле поиска, клавиатура поднимается. Не дотянули — всё
 * мягко возвращается.
 */
@Stable
internal class PullToSearch(private val scope: CoroutineScope) {
    internal var canPull: () -> Boolean = { false }
    internal var onOpen: () -> Unit = {}
    internal var haptics: HapticFeedback? = null
    internal var maxPx = 540f
    internal var thresholdPx = 216f

    /** Сколько прошёл палец; на экране — меньше, с сопротивлением ([visual]). */
    var raw by mutableFloatStateOf(0f)
        private set
    var armed by mutableStateOf(false)
        private set
    /** Поиск открыт этим жестом: капсула сверху — источник перехода, дневник остаётся оттянутым. */
    var opened by mutableStateOf(false)
        private set
    private var settling: Job? = null

    val visual: Float get() = maxPx * (1f - exp(-raw / maxPx))
    val progress: Float get() = (visual / thresholdPx).coerceIn(0f, 1f)

    private fun update(next: Float) {
        raw = next.coerceAtLeast(0f)
        val now = visual >= thresholdPx
        if (now != armed) {
            armed = now
            // Порог чувствуется: щелчок при взводе, лёгкий тик, если передумали.
            haptics?.performHapticFeedback(if (now) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentFrequentTick)
        }
    }

    private fun settle() {
        settling?.cancel()
        settling = scope.launch {
            // Не дотянули — дневник тяжело, без суеты оседает на место.
            animate(raw, 0f, animationSpec = spring(dampingRatio = 0.86f, stiffness = 210f)) { v, _ -> raw = v }
            armed = false
        }
    }

    /** Вернулись в дневник — всё на месте. */
    fun reset() {
        settling?.cancel()
        raw = 0f
        armed = false
        opened = false
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // Повели обратно вверх — сначала убирается оттяжка, потом уже листается список.
            if (raw > 0f && available.y < 0f && source == NestedScrollSource.UserInput && !opened) {
                settling?.cancel()
                val take = maxOf(available.y, -raw)
                update(raw + take)
                return Offset(0f, take)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y > 0f && source == NestedScrollSource.UserInput && !opened && canPull()) {
                settling?.cancel()
                update(raw + available.y)
                return Offset(0f, available.y)
            }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (raw <= 0f || opened) return Velocity.Zero
            if (armed) {
                opened = true
                haptics?.performHapticFeedback(HapticFeedbackType.Confirm)
                onOpen()
            } else {
                settle()
            }
            // Отпускание забирает и скорость: список не должен улететь после оттяжки.
            return available
        }
    }
}

@Composable
internal fun rememberPullToSearch(scope: CoroutineScope, max: Dp = 200.dp, threshold: Dp = 88.dp): PullToSearch {
    val pull = remember { PullToSearch(scope) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    pull.maxPx = with(density) { max.toPx() }
    pull.thresholdPx = with(density) { threshold.toPx() }
    pull.haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    return pull
}

/**
 * Капсула в щели над оттянутым дневником. Растёт из точки: сначала узкая «капля», к порогу —
 * во всю ширину; лупа доворачивается, а у порога капсула коротко «вздыхает» и подсвечивается.
 */
@Composable
internal fun PullSearchCapsule(pull: PullToSearch, top: Dp, reduced: Boolean, modifier: Modifier = Modifier) {
    if (pull.raw <= 0f && !pull.opened) return
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val bar = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val height = 52.dp
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(pull.armed) {
        if (pull.armed && !reduced) {
            pulse.snapTo(1f)
            // Вдох и выдох: капсула набирает объём и с одной отдачей садится — порог «щёлкнул».
            pulse.animateTo(1.06f, tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate))
            pulse.animateTo(1f, PorciaMotion.detent())
        }
    }
    val edge = if (pull.armed) cs.primary else cs.outlineVariant.copy(alpha = 0.6f)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .graphicsLayer {
                val p = pull.progress
                val ease = 1f - (1f - p) * (1f - p) * (1f - p)
                // В середине щели над дневником, но не выше шапки.
                translationY = top.toPx() + ((pull.visual - height.toPx()) / 2f).coerceAtLeast(-height.toPx() / 3f)
                alpha = ((p - 0.15f) / 0.45f).coerceIn(0f, 1f)
                if (!reduced) {
                    scaleX = (0.28f + 0.72f * ease) * pulse.value
                    scaleY = (0.62f + 0.38f * ease) * pulse.value
                }
            }
            // Отпустили за порогом — эта капсула и становится полем поиска.
            .searchMorph(enabled = pull.armed || pull.opened)
            .shadow(12.dp, CircleShape, ambientColor = Color(0x1A000000), spotColor = Color(0x30000000))
            .clip(CircleShape)
            .background(bar)
            .border(if (pull.armed) 1.5.dp else 1.dp, edge, CircleShape)
            .height(height)
            .padding(horizontal = 18.dp)
            .clearAndSetSemantics { },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            PlateIcons.Search,
            contentDescription = null,
            tint = if (pull.armed) cs.primary else cs.onSurfaceVariant,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer { if (!reduced) rotationZ = -70f * (1f - pull.progress) },
        )
        Spacer(Modifier.width(10.dp))
        AnimatedContent(
            targetState = pull.armed,
            transitionSpec = {
                (fadeIn(tween(PorciaMotion.SHORT)) + slideInVertically(PorciaMotion.spatial()) { it / 2 })
                    .togetherWith(fadeOut(tween(PorciaMotion.QUICK)) + slideOutVertically(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedAccelerate)) { -it / 2 })
            },
            label = "pull-hint",
        ) { ready ->
            Text(
                if (ready) "Отпустите — поиск" else "Потяните, чтобы искать",
                style = MaterialTheme.typography.bodyLarge,
                color = if (ready) cs.onSurface else cs.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
