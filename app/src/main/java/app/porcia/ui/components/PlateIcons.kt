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
    /** Галочка — записано. */
    val Check = line("Check", "M5 12.5l4.5 4.5L19 7.5")
    val Minus = line("Minus", "M5.5 12h13")
    val Close = line("Close", "M6.5 6.5l11 11M17.5 6.5l-11 11")
    /** Стрелка вверх — отправить сказанное. */
    val ArrowUp = line("ArrowUp", "M12 19V5.5", "M6.5 11L12 5.5 17.5 11")
    /** Круговая стрелка — повторить приём «как вчера». */
    val Repeat = line("Repeat", "M19.5 12a7.5 7.5 0 1 1-2.2-5.3", "M19.5 4.5v3.5H16")
    /** Стрелка из лотка — экспорт данных. */
    val Export = line("Export", "M12 15V4.5", "M8 8l4-4 4 4", "M5 13.5v4a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-4")

    /** Приёмы пищи: восход, миска, месяц, яблоко. */
    val Breakfast = line("Breakfast", "M3.5 18h17", "M7.5 18a4.5 4.5 0 0 1 9 0", "M12 8v2.5", "M5.8 11.6l1.7 1.5", "M18.2 11.6l-1.7 1.5")
    val Lunch = line(
        "Lunch",
        "M3.5 11.5h17a8.5 7.5 0 0 1-17 0z",
        "M9 4.5c-1 1 1 2.2 0 3.5",
        "M12.5 4.5c-1 1 1 2.2 0 3.5",
        "M16 4.5c-1 1 1 2.2 0 3.5",
    )
    val Dinner = line("Dinner", "M19 14.5A7.5 7.5 0 1 1 9.5 5a6 6 0 0 0 9.5 9.5z")
    val Snack = line(
        "Snack",
        "M12 8.5c-1.6-1.1-6-1.2-7 2.6-1 3.8 1.5 8.9 4.4 8.9.9 0 1.5-.5 2.6-.5s1.7.5 2.6.5c2.9 0 5.4-5.1 4.4-8.9-1-3.8-5.4-3.7-7-2.6z",
        "M12 8.5c0-1.7.6-3 1.8-3.8",
    )
    /** Лист — витамины и минералы. */
    val Leaf = line("Leaf", "M5.5 18.5c0-8 5-12.5 13.5-13.5 0 8.8-5 13.5-13 13.5z", "M5.5 18.5l7-7")
    /** Книга — источники данных. */
    val Book = line(
        "Book",
        "M6 4.5h10.5a1.5 1.5 0 0 1 1.5 1.5v13.5H7.5A1.5 1.5 0 0 1 6 18z",
        "M6 18a1.5 1.5 0 0 1 1.5-1.5H18",
        "M9.5 8.5h5",
    )
    /** Щит — конфиденциальность. */
    val Shield = line("Shield", "M12 3.5l7 2.5v5.5c0 4.3-3 7.6-7 9-4-1.4-7-4.7-7-9V6z", "M9 12l2.2 2.2L15 10.5")
    /** Искра — встроенная модель Gemini Nano, второе мнение о фото. */
    val Spark = line(
        "Spark",
        "M11 4c.7 4.2 2.8 6.3 7 7-4.2.7-6.3 2.8-7 7-.7-4.2-2.8-6.3-7-7 4.2-.7 6.3-2.8 7-7z",
        "M18.5 3.5v3M17 5h3",
    )
    val Trash = line("Trash", "M5 7h14", "M9.5 7V5h5v2", "M7 7l.8 12h8.4L17 7", "M10.5 10.5v5M13.5 10.5v5")
    /** Шкала — вес. */
    val Flag = line("Flag", "M6.5 20.5V4", "M6.5 4.5h11l-2.2 3.7 2.2 3.8h-11")
    val Scale = line(
        "Scale",
        "M5.5 4.5h13a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-13a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1z",
        "M8.5 10a3.5 3.5 0 0 1 7 0z",
        "M12 10l1.2-2",
    )

    val ChevronDown = line("ChevronDown", "M6 9.5l6 6 6-6")
    val ChevronUp = line("ChevronUp", "M6 14.5l6-6 6 6")
    /** Треугольник с восклицанием — предупреждение. */
    val Warning = line("Warning", "M10.3 4.9a2 2 0 0 1 3.4 0l6.9 11.9a2 2 0 0 1-1.7 3H5.1a2 2 0 0 1-1.7-3z", "M12 9.5v4", "M12 16.8v.2")
    /** Кружок с «i» — пояснение. */
    val Info = line("Info", circle(12f, 12f, 8.5f), "M12 11v5", "M12 7.8v.2")
    /** Пламя — калории. */
    val Flame = line(
        "Flame",
        "M12 20.5c-3.6 0-6-2.4-6-5.6 0-3.6 2.8-5.4 3.6-9.4 1.9 1.2 3 3 3.2 5 .8-.6 1.4-1.6 1.6-2.7 2 1.6 3.6 4.2 3.6 7.1 0 3.2-2.4 5.6-6 5.6z",
        "M12 20.5c-1.4 0-2.4-1-2.4-2.4 0-1.6 1.2-2.4 2.4-3.9 1.2 1.5 2.4 2.3 2.4 3.9 0 1.4-1 2.4-2.4 2.4z",
    )

    /** Две стрелки навстречу — сравнить. */
    val Compare = line("Compare", "M4.5 8.5h14", "M15 5l3.5 3.5L15 12", "M19.5 15.5h-14", "M9 12l-3.5 3.5L9 19")

    /** Кастрюля — свой рецепт. */
    val Pot = line(
        "Pot",
        "M5.5 10.5h13v6a3 3 0 0 1-3 3h-7a3 3 0 0 1-3-3z",
        "M3.5 10.5h17",
        "M5.5 13H3.5M18.5 13h2",
        "M10 8V7a2 2 0 0 1 4 0v1",
    )

    /** Пустая тарелка для пустого приёма пищи (сетка 40 px). */
    val Search = line("Search", circle(10.5f, 10.5f, 6.5f), "M15.4 15.4L20 20")
    val Mic = line(
        "Mic",
        "M9 6.5a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0z",
        "M5.5 11a6.5 6.5 0 0 0 13 0",
        "M12 17.5v3",
    )
    /** Штрихкод в рамке видоискателя — кнопка сканера. */
    val Scan = line(
        "Scan",
        "M4 8V6a2 2 0 0 1 2-2h2M16 4h2a2 2 0 0 1 2 2v2M20 16v2a2 2 0 0 1-2 2h-2M8 20H6a2 2 0 0 1-2-2v-2",
        "M8 8.5v7M10.5 8.5v7M13 8.5v7M16 8.5v7",
    )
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
