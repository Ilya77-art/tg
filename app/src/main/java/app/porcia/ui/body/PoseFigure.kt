package app.porcia.ui.body

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Подсказка, как встать для снимка: плавный силуэт в рамке видоискателя. Анфас — стопы на ширине
 * плеч, руки отведены от корпуса; боком — профиль, руки вытянуты вперёд, чтобы не закрывали живот
 * и спину. Контур — сплайн по опорным точкам (сетка 100 × 160), голова объединена с телом в один контур.
 */
@Composable
internal fun PoseFigure(slot: BodySlot, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val figure = remember(slot) { if (slot == BodySlot.FRONT) front() else side() }
    val line = cs.onSurfaceVariant
    val fill = Brush.verticalGradient(listOf(line.copy(alpha = 0.16f), line.copy(alpha = 0.07f)), startY = 0f, endY = VIEW_H)
    val frame = cs.outline
    Canvas(modifier) {
        val s = min(size.width / VIEW_W, size.height / VIEW_H)
        val dx = (size.width - VIEW_W * s) / 2
        val dy = (size.height - VIEW_H * s) / 2

        // Рамка видоискателя — уголки.
        val c = 9.dp.toPx()
        val inset = 1.5f
        val corner = Stroke(width = 1.5f * density, cap = StrokeCap.Round)
        listOf(
            Offset(inset, inset) to Offset(1f, 1f),
            Offset(size.width - inset, inset) to Offset(-1f, 1f),
            Offset(inset, size.height - inset) to Offset(1f, -1f),
            Offset(size.width - inset, size.height - inset) to Offset(-1f, -1f),
        ).forEach { (p, d) ->
            val path = Path().apply {
                moveTo(p.x, p.y + d.y * c)
                lineTo(p.x, p.y)
                lineTo(p.x + d.x * c, p.y)
            }
            drawPath(path, frame.copy(alpha = 0.7f), style = corner)
        }

        translate(dx, dy) {
            withTransform({ scale(s, s, pivot = Offset.Zero) }) {
                // Тень под ногами.
                drawOval(line.copy(alpha = 0.10f), topLeft = Offset(VIEW_W / 2 - 22f, 152f), size = androidx.compose.ui.geometry.Size(44f, 7f))
                drawPath(figure, fill)
                drawPath(figure, line.copy(alpha = 0.75f), style = Stroke(width = 1.3f * density / s, join = StrokeJoin.Round))
            }
        }
    }
}

private const val VIEW_W = 100f
private const val VIEW_H = 160f

/** Анфас: правая половина контура от шеи до паха, левая — зеркально. */
private fun front(): Path {
    val right = listOf(
        54f to 26f, 55.5f to 31.5f, // шея
        63f to 34.5f, 70f to 37.5f, 72.5f to 43f, // плечо
        75.5f to 58f, 79.5f to 74f, 84f to 90f, 86f to 98f, 83f to 101f, // рука снаружи, кисть
        80f to 92f, 74.5f to 76f, 69.5f to 60f, 66f to 50f, // рука изнутри до подмышки
        64.5f to 62f, 61.5f to 76f, 63.5f to 86f, 66.5f to 96f, // бок: грудь, талия, бедро
        65.5f to 116f, 62.5f to 132f, 60.5f to 146f, 59.5f to 152f, 62.5f to 156.5f, 60f to 158.5f, 53.5f to 158f, // нога снаружи, стопа
        53.5f to 150f, 54f to 132f, 54.5f to 116f, 52.5f to 104f, // нога изнутри
    )
    val left = right.reversed().map { (x, y) -> VIEW_W - x to y }
    // Пах — одна точка посередине.
    val outline = right + listOf(50f to 101.5f) + left
    return withHead(spline(outline), Rect(Offset(41f, 4f), Offset(59f, 27.5f)))
}

/** Боком: профиль лицом вправо, руки вытянуты вперёд. */
private fun side(): Path {
    val outline = listOf(
        53.5f to 26f, 55f to 32f, // горло
        60f to 36.5f, 74f to 37.5f, 88f to 38f, 93.5f to 39.5f, 94f to 43f, 89f to 45f, 74f to 45.5f, 62f to 46.5f, // руки вперёд
        60.5f to 54f, 61f to 66f, 60.5f to 76f, 59f to 88f, // грудь, живот
        58.5f to 102f, 56.5f to 120f, 55.5f to 138f, 54.5f to 151f, 61f to 155.5f, 61f to 158.5f, 45.5f to 158.5f, // нога спереди, стопа
        45.5f to 151f, 44.5f to 138f, 45.5f to 122f, 42.5f to 106f, 39.5f to 94f, // нога сзади, ягодица
        42.5f to 80f, 43.5f to 66f, 40.5f to 50f, 41f to 38f, 45.5f to 30f, // поясница, спина, лопатки, затылок
    )
    return withHead(spline(outline), Rect(Offset(40.5f, 4f), Offset(59.5f, 27.5f)))
}

private fun withHead(body: Path, head: Rect): Path {
    val h = Path().apply { addOval(head) }
    return Path().apply { op(body, h, PathOperation.Union) }
}

/** Замкнутый сплайн Катмулла — Рома через точки: плавный контур без изломов. */
private fun spline(points: List<Pair<Float, Float>>): Path {
    val p = points.map { Offset(it.first, it.second) }
    val n = p.size
    return Path().apply {
        moveTo(p[0].x, p[0].y)
        for (i in 0 until n) {
            val p0 = p[(i - 1 + n) % n]
            val p1 = p[i]
            val p2 = p[(i + 1) % n]
            val p3 = p[(i + 2) % n]
            val c1 = p1 + (p2 - p0) / 6f
            val c2 = p2 - (p3 - p1) / 6f
            cubicTo(c1.x, c1.y, c2.x, c2.y, p2.x, p2.y)
        }
        close()
    }
}
