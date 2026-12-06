package app.porcia.domain.body

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Поперечный срез тела: эллипс с центром ([x] — вправо, [z] — вперёд от оси тела) и размерами, см.
 * Ниже паха срезов два — ноги.
 */
data class ShapePart(val x: Double, val z: Double, val width: Double, val depth: Double) {
    val circumference: Double get() = BodyPhotoMath.ellipseCircumference(width, depth)
}

/** Срез на высоте [t]: 0 — макушка, 1 — пятки. */
data class ShapeRow(val t: Double, val parts: List<ShapePart>)

/** Зона тела для сравнения замеров. */
enum class BodyZone(val title: String, val from: Double, val to: Double, val widest: Boolean) {
    CHEST("Грудь", 0.24, 0.32, true),
    WAIST("Талия", 0.36, 0.46, false),
    HIPS("Бёдра (таз)", 0.48, 0.56, true),
    THIGH("Бедро (нога)", 0.58, 0.66, true),
}

/**
 * Форма тела по фото — основа 3D-модели. Это не скан глубины: ширину даёт фото анфас, глубину — профиль
 * (без него — типичные пропорции), а срезы считаются эллипсами. Модель показывает изменения формы,
 * а не точный рельеф.
 */
data class BodyShape(val heightCm: Double, val hasSide: Boolean, val rows: List<ShapeRow>) {

    /** Обхват зоны, см: самый широкий (грудь, бёдра) или самый узкий (талия) срез; для ноги — одна нога. */
    fun circumference(zone: BodyZone): Double? {
        // Туловище — срезы с одной частью, нога — срезы ниже паха, где частей две.
        val values = rows.filter { row ->
            row.t in zone.from..zone.to && if (zone == BodyZone.THIGH) row.parts.size >= 2 else row.parts.size == 1
        }.map { row -> row.parts.maxOf { it.circumference } }
        if (values.isEmpty()) return null
        return if (zone.widest) values.max() else values.min()
    }

    /**
     * Точки контура при повороте на [yaw] (радианы, 0 — анфас): слева и справа для каждого среза,
     * в сантиметрах от оси. Для ног — общий внешний контур.
     */
    fun outline(yaw: Double): List<Triple<Double, Double, Double>> = rows.mapNotNull { row ->
        if (row.parts.isEmpty()) return@mapNotNull null
        var left = Double.MAX_VALUE
        var right = -Double.MAX_VALUE
        for (p in row.parts) {
            val cx = p.x * cos(yaw) + p.z * sin(yaw)
            val half = halfExtent(p, yaw)
            left = minOf(left, cx - half)
            right = maxOf(right, cx + half)
        }
        Triple(row.t * heightCm, left, right)
    }

    /** Строка для базы: «v1;h=175;s=1|0.01:x,z,w,d;x,z,w,d|…». */
    fun encode(): String = buildString {
        append("v1;h=").append(num(heightCm)).append(";s=").append(if (hasSide) 1 else 0)
        rows.forEach { row ->
            append('|').append(num(row.t, 4)).append(':')
            append(row.parts.joinToString(";") { "${num(it.x)},${num(it.z)},${num(it.width)},${num(it.depth)}" })
        }
    }

    companion object {
        /** Полуширина эллипса в проекции при повороте на [yaw]. */
        fun halfExtent(p: ShapePart, yaw: Double): Double {
            val a = p.width / 2 * cos(yaw)
            val b = p.depth / 2 * sin(yaw)
            return sqrt(a * a + b * b)
        }

        fun decode(s: String?): BodyShape? {
            if (s.isNullOrBlank() || !s.startsWith("v1;")) return null
            return runCatching {
                val chunks = s.split('|')
                val head = chunks.first().split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
                val rows = chunks.drop(1).map { chunk ->
                    val t = chunk.substringBefore(':').toDouble()
                    val body = chunk.substringAfter(':')
                    val parts = if (body.isBlank()) emptyList() else body.split(';').map { p ->
                        val v = p.split(',').map { it.toDouble() }
                        ShapePart(v[0], v[1], v[2], v[3])
                    }
                    ShapeRow(t, parts)
                }
                BodyShape(head.getValue("h").toDouble(), head["s"] == "1", rows)
            }.getOrNull()
        }

        /**
         * Сборка из профилей ширины (анфас) и глубины (профиль). Каждый профиль — срезы по доле роста,
         * в сантиметрах. Без профиля глубина берётся из типичных соотношений по зонам тела.
         */
        fun build(heightCm: Double, front: List<ProfileRow>, side: List<ProfileRow>?): BodyShape? {
            if (front.size < 8) return null
            val rows = front.map { fr ->
                val sideRow = side?.minByOrNull { abs(it.t - fr.t) }?.takeIf { abs(it.t - fr.t) < 0.03 }
                val sidePart = sideRow?.parts?.maxByOrNull { it.second }
                val parts = fr.parts.map { (center, width) ->
                    val depth = sidePart?.second?.let { d ->
                        // В профиль ноги сливаются: глубина одной ноги — не больше глубины среза.
                        if (fr.parts.size > 1) minOf(d, width * 1.3) else d
                    } ?: width * typicalDepthRatio(fr.t, fr.parts.size > 1)
                    ShapePart(center, sidePart?.first ?: 0.0, width, depth)
                }
                ShapeRow(fr.t, parts)
            }
            return BodyShape(heightCm, side != null, rows)
        }

        /** Отношение глубины к ширине по высоте тела — когда фото в профиль нет. */
        fun typicalDepthRatio(t: Double, leg: Boolean): Double = when {
            leg -> 1.0
            t < 0.10 -> 1.2 // голова
            t < 0.17 -> 1.0 // шея
            t < 0.22 -> 0.55 // плечи
            t < 0.34 -> 0.68 // грудь
            t < 0.47 -> 0.75 // талия
            else -> 0.72 // таз
        }

        private fun num(v: Double, digits: Int = 2): String {
            val s = String.format(Locale.ROOT, "%.${digits}f", v)
            return s.trimEnd('0').trimEnd('.').ifEmpty { "0" }.let { if (it == "-0") "0" else it }
        }
    }
}

/** Срез силуэта на одном фото: доля роста и отрезки (центр от оси тела, ширина), см. */
data class ProfileRow(val t: Double, val parts: List<Pair<Double, Double>>)
