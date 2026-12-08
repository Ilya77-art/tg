package app.porcia.ui.body

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import app.porcia.ui.theme.LocalReducedMotion
import kotlin.math.min

/**
 * Подсказка, как встать для снимка: фигура анфас или боком в рамке видоискателя (контуры — в PoseIcons.kt).
 * При появлении уголки рамки «наводятся» на фигуру — сходятся к ней, как фокус камеры.
 */
@Composable
internal fun PoseFigure(slot: BodySlot, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val front = slot == BodySlot.FRONT
    val (figure, frame) = remember(front) {
        val (f, r) = posePaths(front)
        parse(f) to parse(r)
    }
    val reduced = LocalReducedMotion.current
    val focus = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { focus.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 260f)) }
    val ink = cs.onSurfaceVariant
    val corner = cs.outline
    Canvas(modifier) {
        val s = min(size.width / POSE_W, size.height / POSE_H)
        val w = POSE_W * s
        val h = POSE_H * s
        val k = focus.value
        translate((size.width - w) / 2, (size.height - h) / 2) {
            // Рамка: от чуть большего размера к своему, с проявлением.
            scale(1.14f - 0.14f * k, pivot = Offset(w / 2, h / 2)) {
                scale(s, pivot = Offset.Zero) { drawPath(frame, corner.copy(alpha = corner.alpha * k.coerceIn(0f, 1f))) }
            }
            scale(s, pivot = Offset.Zero) { drawPath(figure, ink.copy(alpha = ink.alpha * (0.35f + 0.65f * k.coerceIn(0f, 1f)))) }
        }
    }
}

private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()
