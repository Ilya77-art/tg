package app.porcia.ui.photo

import app.porcia.ui.theme.PorciaMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.LocalReducedMotion
import kotlinx.coroutines.delay

/** Подпись блюда на фото: название и, если уже на тарелке, калории. */
internal class RevealLabel(val key: String, val text: String)

private val LabelText = TextStyle(fontFamily = Golos, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")

/**
 * Разбор фото готов: по снимку один раз проходит волна света — по диагонали, от угла к углу, —
 * и следом в углу снимка по одной выходят подписи найденных блюд, каждая с лёгким щелчком.
 * Повторно (поворот экрана, возврат) не играется — [played] запоминается для этого снимка.
 * Подписи — стопкой в углу, а не «на блюдах»: где именно лежит каждое блюдо, модель не знает.
 */
@Composable
internal fun BoxScope.PhotoReveal(photoKey: String, labels: List<RevealLabel>) {
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    var played by rememberSaveable(photoKey) { mutableStateOf(reduced) }
    val wave = remember(photoKey) { Animatable(if (played) 1f else 0f) }
    var shown by rememberSaveable(photoKey) { mutableStateOf(if (played) Int.MAX_VALUE else 0) }
    // Что уже было видно до этого показа (поворот экрана) — стоит на месте, не выезжает заново.
    val already = remember(photoKey) { shown }
    LaunchedEffect(photoKey) {
        if (!played) {
            // Ровный ход с мягкими краями: волну видно на всём пути, а не только в первые кадры.
            wave.animateTo(1f, tween(PorciaMotion.XLONG + 250, easing = androidx.compose.animation.core.CubicBezierEasing(0.35f, 0f, 0.25f, 1f)))
            played = true
        }
    }
    // Подписи выходят, когда волна прошла больше половины снимка, — по одной, с интервалом.
    LaunchedEffect(photoKey, labels.size) {
        if (shown >= labels.size) return@LaunchedEffect
        while (wave.value < 0.55f) delay(16)
        while (shown < labels.size) {
            shown++
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            delay(PorciaMotion.STAGGER * 2 + 20)
        }
    }
    if (wave.value < 1f) {
        Canvas(Modifier.matchParentSize().clip(androidx.compose.material3.MaterialTheme.shapes.large)) {
            val t = wave.value
            // Полоса под углом: идёт из-за левого верхнего угла за правый нижний.
            val dir = Offset(0.82f, 0.57f)
            // Путь вдоль направления волны: от «до снимка» до «после снимка».
            val path = dir.x * size.width + dir.y * size.height
            val band = 0.2f * path
            val center = -band + t * (path + 2f * band)
            val start = Offset(dir.x * (center - band), dir.y * (center - band))
            val end = Offset(dir.x * (center + band), dir.y * (center + band))
            val fade = if (t > 0.85f) (1f - t) / 0.15f else 1f
            drawRect(
                Brush.linearGradient(
                    0f to Color.Transparent,
                    0.34f to Color.White.copy(alpha = 0.14f * fade),
                    0.5f to Color.White.copy(alpha = 0.58f * fade),
                    0.66f to Color.White.copy(alpha = 0.14f * fade),
                    1f to Color.Transparent,
                    start = start,
                    end = end,
                ),
            )
        }
    }
    Column(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth(0.72f)
            .padding(12.dp)
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.take(4).forEachIndexed { i, label ->
            if (i < shown) key(label.key) { LabelPill(label, animate = i >= already && !reduced) }
        }
    }
}

@Composable
private fun LabelPill(label: RevealLabel, animate: Boolean) {
    val p = remember { Animatable(if (animate) 0f else 1f) }
    // Подпись «выпрыгивает» с массой: трогается, слегка перелетает и садится.
    LaunchedEffect(Unit) { p.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 260f)) }
    Box(
        Modifier
            .graphicsLayer {
                val v = p.value
                alpha = (v * 1.8f).coerceIn(0f, 1f)
                translationY = (1f - v) * 10.dp.toPx()
                val s = 0.86f + 0.14f * v
                scaleX = s
                scaleY = s
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
            }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label.text, style = LabelText, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
