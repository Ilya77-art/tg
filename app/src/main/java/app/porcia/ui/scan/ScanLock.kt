package app.porcia.ui.scan

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.util.lerp
import app.porcia.ui.theme.PorciaMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Найденный код: цифры, замерший кадр превью (если удалось снять) и где код в кадре (px превью). */
internal class ScanHit(val code: String, val frame: ImageBitmap?, val box: Rect?)

/**
 * Код прочитан: кадр замирает, уголки рамки стягиваются на сам штрихкод, внутри — короткая
 * вспышка. Затем рамка вырастает в карточку продукта — ровно туда, где её покажет следующий
 * экран, а снимок под ней растворяется в фон; переход на карточку — простое проявление.
 *
 * [preview] — где превью на этом слое, [guide] — рамка-подсказка, [card] — место будущей карточки.
 */
@Composable
internal fun ScanLock(hit: ScanHit, preview: Rect, guide: Rect, card: Rect, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val lock = remember { Animatable(0f) }
    val flash = remember { Animatable(0f) }
    val morph = remember { Animatable(0f) }
    val veil = remember { Animatable(0f) }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(hit) {
        // Четыре фазы. Захват: уголки «хватают» код с перелётом. Вспышка: код подсвечивается.
        // Пауза: кадр замер — видно, что именно поймано. Перетекание: рамка тяжело растёт в карточку.
        launch { lock.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 300f)) }
        delay(160)
        launch {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(PorciaMotion.LONG - 160, easing = PorciaMotion.EmphasizedDecelerate))
        }
        delay(380)
        launch { veil.animateTo(1f, tween(PorciaMotion.MEDIUM + 120, easing = PorciaMotion.EmphasizedDecelerate)) }
        morph.animateTo(1f, tween(PorciaMotion.LONG - 100, easing = PorciaMotion.Heavy))
        delay(120)
        done()
    }
    val pad = with(density) { 10.dp.toPx() }
    val code = (hit.box?.translate(preview.topLeft)?.inflate(pad) ?: guide).let {
        // Код у самого края кадра — рамка не вылезает за превью.
        Rect(
            it.left.coerceIn(preview.left, preview.right - 1f),
            it.top.coerceIn(preview.top, preview.bottom - 1f),
            it.right.coerceIn(preview.left + 1f, preview.right),
            it.bottom.coerceIn(preview.top + 1f, preview.bottom),
        )
    }
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val outline = MaterialTheme.colorScheme.outlineVariant
    val background = MaterialTheme.colorScheme.background
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier.fillMaxSize()) {
        hit.frame?.let { frame ->
            Image(
                frame,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .offset { preview.topLeft.round() }
                    .requiredSize(with(density) { preview.width.toDp() }, with(density) { preview.height.toDp() }),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val l = lock.value
            val m = morph.value
            val r = lerpRect(lerpRect(guide, code, l), card, m)
            val radius = lerp(4.dp.toPx(), 24.dp.toPx(), m)
            val shape = RoundRect(r, CornerRadius(radius))
            // Вокруг кода кадр притухает — взгляд остаётся на найденном.
            val dim = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                addRoundRect(shape)
            }
            drawPath(dim, Color.Black.copy(alpha = 0.42f * l.coerceIn(0f, 1f) * (1f - veil.value)))
            // Снимок растворяется в фон экрана — следующий экран проявится без шва.
            if (veil.value > 0f) drawPath(dim, background.copy(alpha = veil.value))
            if (m > 0f) {
                drawRoundRect(surface.copy(alpha = m), r.topLeft, r.size, CornerRadius(radius))
                drawRoundRect(outline.copy(alpha = m), r.topLeft, r.size, CornerRadius(radius), style = Stroke(1.dp.toPx()))
            }
            if (flash.value > 0f) drawRoundRect(Color.White.copy(alpha = 0.55f * flash.value), r.topLeft, r.size, CornerRadius(radius))
            // Уголки рамки: белые, на коде — цвета приложения; в карточке уходят.
            val corner = lerpColor(Color.White, accent, l.coerceIn(0f, 1f)).copy(alpha = (1f - m * 1.6f).coerceIn(0f, 1f))
            if (corner.alpha > 0f) brackets(r, corner, 3.dp.toPx(), minOf(22.dp.toPx(), r.width / 3f, r.height / 3f))
        }
        // Содержимое будущей карточки: цифры кода и «Ищем продукт…», как на следующем экране.
        Column(
            Modifier
                .offset { IntOffset(card.left.toInt(), card.top.toInt()) }
                .requiredSize(with(density) { card.width.toDp() }, with(density) { card.height.toDp() })
                // Текст — когда карточка почти на месте, иначе он висел бы впереди летящей рамки.
                .graphicsLayer {
                    val t = ((morph.value - 0.8f) / 0.2f).coerceIn(0f, 1f)
                    alpha = t
                    translationY = (1f - t) * 6.dp.toPx()
                }
                .padding(20.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text("Штрихкод ${hit.code}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Spacer(Modifier.height(6.dp))
            Text("Ищем продукт…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(4) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)),
                    )
                }
            }
        }
    }
}

private fun lerpRect(a: Rect, b: Rect, t: Float) = Rect(
    lerp(a.left, b.left, t),
    lerp(a.top, b.top, t),
    lerp(a.right, b.right, t),
    lerp(a.bottom, b.bottom, t),
)

private fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.brackets(r: Rect, color: Color, width: Float, arm: Float) {
    val corners = listOf(
        r.topLeft to (Offset(arm, 0f) to Offset(0f, arm)),
        r.topRight to (Offset(-arm, 0f) to Offset(0f, arm)),
        r.bottomLeft to (Offset(arm, 0f) to Offset(0f, -arm)),
        r.bottomRight to (Offset(-arm, 0f) to Offset(0f, -arm)),
    )
    corners.forEach { (p, d) ->
        drawLine(color, p, p + d.first, strokeWidth = width, cap = StrokeCap.Round)
        drawLine(color, p, p + d.second, strokeWidth = width, cap = StrokeCap.Round)
    }
}

/** Где на следующем экране встанет карточка продукта: отступ 16 dp, высота скелета загрузки. */
internal fun productCardRect(width: Float, top: Float, density: androidx.compose.ui.unit.Density): Rect = with(density) {
    val inset = 16.dp.toPx()
    Rect(inset, top + inset, width - inset, top + inset + 142.dp.toPx())
}
