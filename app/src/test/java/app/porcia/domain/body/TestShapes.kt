package app.porcia.domain.body

/**
 * Силуэт для тестов и скриншотов: ширина (анфас) и глубина (профиль) по доле роста, см.
 * [waist] — множитель талии и живота, чтобы показать «было — стало».
 */
object TestShapes {
    private val frontWidth = listOf(
        0.00 to 6.0, 0.03 to 13.0, 0.07 to 15.0, 0.11 to 13.0, 0.13 to 10.5, 0.16 to 11.0, 0.185 to 38.0,
        0.22 to 36.0, 0.28 to 33.0, 0.34 to 29.0, 0.40 to 28.0, 0.46 to 31.0, 0.52 to 36.0, 0.55 to 35.0,
    )
    private val sideDepth = listOf(
        0.00 to 8.0, 0.03 to 17.0, 0.07 to 20.0, 0.11 to 17.0, 0.13 to 11.0, 0.16 to 12.0, 0.185 to 18.0,
        0.22 to 22.0, 0.28 to 24.0, 0.34 to 21.0, 0.40 to 21.0, 0.46 to 22.0, 0.52 to 23.0, 0.55 to 22.0,
    )

    private fun interp(points: List<Pair<Double, Double>>, t: Double): Double {
        val i = points.indexOfLast { it.first <= t }.coerceAtLeast(0)
        val a = points[i]
        val b = points.getOrNull(i + 1) ?: return a.second
        return a.second + (b.second - a.second) * (t - a.first) / (b.first - a.first)
    }

    fun shape(heightCm: Double = 168.0, waist: Double = 1.0, withSide: Boolean = true): BodyShape {
        val rows = 72
        fun waistK(t: Double) = if (t in 0.33..0.5) waist else 1.0 + (waist - 1.0) * 0.4
        val front = (0 until rows).map { i ->
            val t = (i + 0.5) / rows
            if (t < 0.56) {
                ProfileRow(t, listOf(0.0 to interp(frontWidth, t) * waistK(t)))
            } else {
                // ноги: от бедра к щиколотке, центры расходятся чуть шире таза
                val k = (t - 0.56) / 0.44
                val w = 17.0 - 10.0 * k + if (k < 0.45) 0.0 else -1.0
                ProfileRow(t, listOf(-8.5 to w * waistK(t), 8.5 to w * waistK(t)))
            }
        }
        val side = (0 until rows).map { i ->
            val t = (i + 0.5) / rows
            val d = if (t < 0.56) interp(sideDepth, t) * waistK(t) else (20.0 - 10.0 * (t - 0.56) / 0.44) * waistK(t)
            ProfileRow(t, listOf((if (t in 0.25..0.5) 1.5 else 0.0) to d))
        }
        return BodyShape.build(heightCm, front, if (withSide) side else null)!!
    }
}
