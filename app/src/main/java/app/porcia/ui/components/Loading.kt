package app.porcia.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.porcia.ui.theme.LocalReducedMotion

/*
 * Ожидание, которое выглядит как будущий результат: вместо крутилки — силуэты строк, по которым
 * пробегает мягкий блик, и «сканирование» по фото. Если анимации в системе выключены — всё
 * статично, но силуэты остаются: видно, что будет на этом месте.
 */

/** Блик, пробегающий по элементу слева направо; один на все силуэты, чтобы они мерцали вместе. */
fun Modifier.shimmer(): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    if (reduced) return@composed background(base)
    val t by rememberInfiniteTransition(label = "shimmer").animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1_300, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerX",
    )
    val light = if (dark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.6f)
    drawWithContent {
        drawRect(base)
        val band = size.width * 0.6f
        val x = t * size.width
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent,
                0.5f to light,
                1f to Color.Transparent,
                start = Offset(x - band, 0f),
                end = Offset(x, size.height),
            ),
        )
        drawContent()
    }
}

/** Силуэт полосы текста. */
@Composable
private fun Bone(width: Dp?, height: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .shimmer(),
    )
}

/** Силуэты строк продуктов: название, подпись, калории справа. */
@Composable
fun SkeletonRows(count: Int = 3, modifier: Modifier = Modifier, label: String = "Загружаем") {
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(count) { i ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    // Разная длина — похоже на настоящие названия, а не на ровную решётку.
                    Bone(width = listOf(180.dp, 230.dp, 150.dp)[i % 3], height = 14.dp)
                    Spacer(Modifier.height(8.dp))
                    Bone(width = listOf(110.dp, 90.dp, 130.dp)[i % 3], height = 10.dp)
                }
                Spacer(Modifier.width(16.dp))
                Bone(width = 56.dp, height = 14.dp)
            }
        }
    }
}

/** Силуэт карточки продукта: заголовок и сетка БЖУ. */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier, label: String = "Загружаем") {
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(20.dp)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Bone(width = 220.dp, height = 20.dp)
        Spacer(Modifier.height(10.dp))
        Bone(width = 120.dp, height = 12.dp)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(4) { Bone(width = null, height = 40.dp, modifier = Modifier.weight(1f)) }
        }
    }
}

/**
 * «Сканирование» поверх фото, пока телефон его разбирает: светлая линия идёт сверху вниз
 * и обратно, за ней тянется мягкий шлейф; по углам — рамка видоискателя.
 */
@Composable
fun ScanSweep(modifier: Modifier = Modifier, color: Color = Color.White) {
    val reduced = LocalReducedMotion.current
    val t by rememberInfiniteTransition(label = "scan").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_600, easing = LinearEasing), RepeatMode.Reverse),
        label = "scanY",
    )
    Canvas(modifier) {
        drawRect(Color.Black.copy(alpha = 0.18f))
        val inset = 16.dp.toPx()
        val arm = 22.dp.toPx()
        val w = 3.dp.toPx()
        val l = inset
        val r = size.width - inset
        val top = inset
        val bottom = size.height - inset
        val corners = listOf(
            Offset(l, top) to Pair(Offset(arm, 0f), Offset(0f, arm)),
            Offset(r, top) to Pair(Offset(-arm, 0f), Offset(0f, arm)),
            Offset(l, bottom) to Pair(Offset(arm, 0f), Offset(0f, -arm)),
            Offset(r, bottom) to Pair(Offset(-arm, 0f), Offset(0f, -arm)),
        )
        corners.forEach { (p, d) ->
            drawLine(color, p, p + d.first, strokeWidth = w, cap = StrokeCap.Round)
            drawLine(color, p, p + d.second, strokeWidth = w, cap = StrokeCap.Round)
        }
        if (reduced) return@Canvas
        // Плавный ход: медленнее у краёв, быстрее в середине.
        val e = (1f - kotlin.math.cos(Math.PI * t).toFloat()) / 2f
        val y = top + (bottom - top) * e
        val trail = 56.dp.toPx()
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent,
                1f to color.copy(alpha = 0.28f),
                startY = y - trail,
                endY = y,
            ),
            topLeft = Offset(l, y - trail),
            size = Size(r - l, trail),
        )
        drawLine(color.copy(alpha = 0.95f), Offset(l, y), Offset(r, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}
