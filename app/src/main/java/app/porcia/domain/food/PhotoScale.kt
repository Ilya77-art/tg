package app.porcia.domain.food

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Граммы по фото с меркой. Рядом с тарелкой лежит предмет известной длины — банковская карта или
 * вилка; человек проводит по нему линию, а потом поперёк блюда. Из этого известно, сколько
 * сантиметров в пикселе, а значит — поперечник блюда, его площадь и (с типичной высотой горки и
 * плотностью продукта) примерный вес.
 *
 * Точность — как у глазомера повара, а не весов: снимок сверху даёт ошибку около четверти,
 * под углом — больше. Поэтому результат — подсказка для поля граммов, а не готовая запись.
 */
object PhotoScale {

    /** Предметы-мерки и их длина по длинной стороне. */
    enum class Reference(val title: String, val cm: Double) {
        CARD("Банковская карта", 8.56),
        FORK("Вилка", 19.0),
        SPOON("Столовая ложка", 18.0),
    }

    /**
     * Средняя высота «горки» блюда этого типа на тарелке, см, — с поправкой на форму: горка
     * сужается кверху, и её объём меньше, чем у цилиндра той же высоты.
     */
    fun height(kind: HandPortions.Kind): Double = when (kind) {
        HandPortions.Kind.FAT -> 0.2
        HandPortions.Kind.CHEESE -> 0.8
        HandPortions.Kind.SWEETS -> 1.0
        HandPortions.Kind.NUTS -> 1.0
        HandPortions.Kind.BREAD -> 1.5
        HandPortions.Kind.DRY -> 1.5
        HandPortions.Kind.PROTEIN -> 1.8
        HandPortions.Kind.COOKED -> 2.0
        HandPortions.Kind.PRODUCE -> 2.0
        HandPortions.Kind.BERRIES -> 2.0
        HandPortions.Kind.LIQUID -> 2.2
        HandPortions.Kind.FLAKES -> 2.5
        HandPortions.Kind.LEAFY -> 3.0
        HandPortions.Kind.OTHER -> 1.8
    }

    /** Длина отрезка в пикселях снимка: концы — в долях ширины и высоты кадра [w]×[h]. */
    fun lengthPx(x1: Float, y1: Float, x2: Float, y2: Float, w: Int, h: Int): Double =
        hypot(((x2 - x1) * w).toDouble(), ((y2 - y1) * h).toDouble())

    /** Поперечник блюда в сантиметрах по линии через блюдо и линии по мерке. */
    fun diameterCm(dishPx: Double, referencePx: Double, reference: Reference): Double? {
        if (referencePx < 8 || dishPx < 8) return null
        return dishPx / (referencePx / reference.cm)
    }

    /** Примерный вес порции, г (кратно 5): круглое пятно поперечником [diameterCm], горка типичной высоты. */
    fun grams(diameterCm: Double, kind: HandPortions.Kind): Double {
        val area = PI * (diameterCm / 2) * (diameterCm / 2)
        val g = area * height(kind) * kind.density
        return ((g / 5).roundToInt() * 5).toDouble().coerceAtLeast(5.0)
    }
}
