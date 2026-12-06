package app.porcia.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Линейные иконки из макета «Тарелка»: контур 1,5 px, скруглённые концы, сетка 24 px.
 * Цвет задаёт Icon(tint = …), поэтому контур здесь просто чёрный.
 */
object PlateIcons {
    val Camera = line(
        "Camera",
        "M3.5 9a2 2 0 0 1 2-2h2l1.3-2h6.4l1.3 2h2a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z",
        circle(12f, 13f, 3.5f),
    )
    val Barcode = line("Barcode", "M4.5 6v12M7.5 6v12M11 6v12M13.5 6v12M16.5 6v12M19.5 6v12")
    val Pencil = line(
        "Pencil",
        "M4.5 19.5l.8-3.7L16.6 4.5a1.8 1.8 0 0 1 2.5 0l.4.4a1.8 1.8 0 0 1 0 2.5L8.2 18.7z",
        "M14.5 6.6l2.9 2.9",
    )
    val Diary = line(
        "Diary",
        "M4 5.5c2.5-.8 5.5-.8 8 .5 2.5-1.3 5.5-1.3 8-.5v12.5c-2.5-.8-5.5-.8-8 .5-2.5-1.3-5.5-1.3-8-.5z",
        "M12 6v12.5",
    )
    val Progress = line("Progress", "M4 19.5h16", "M5.5 15l4-4.5 3.2 2.8L19 6.5")
    val Body = line("Body", circle(12f, 5f, 1.8f), "M8 9.5h8M12 9.5v5M9.5 20.5L12 14.5l2.5 6")
    /** Лампочка — раздел «Советы». */
    val Advice = line(
        "Advice",
        "M12 3.5a5.5 5.5 0 0 0-3.3 9.9c.6.5.9 1.1.9 1.8v.8h4.8v-.8c0-.7.3-1.3.9-1.8A5.5 5.5 0 0 0 12 3.5z",
        "M9.7 18.5h4.6M10.5 21h3",
    )
    val Profile = line("Profile", circle(12f, 8.5f, 3.5f), "M5 20c.8-3.6 3.6-5.5 7-5.5s6.2 1.9 7 5.5")
    val ChevronLeft = line("ChevronLeft", "M14.5 6L8.5 12l6 6")
    val ChevronRight = line("ChevronRight", "M9.5 6l6 6-6 6")
    val Plus = line("Plus", "M12 5v14M5 12h14")

    /** Пустая тарелка для пустого приёма пищи (сетка 40 px). */
    val EmptyPlate = line("EmptyPlate", circle(20f, 20f, 16f), circle(20f, 20f, 9.5f), size = 40f)

    private fun circle(cx: Float, cy: Float, r: Float) =
        "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun line(name: String, vararg paths: String, size: Float = 24f): ImageVector =
        ImageVector.Builder(name, size.dp, size.dp, size, size).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 1.5f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
