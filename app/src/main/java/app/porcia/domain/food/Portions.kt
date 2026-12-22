package app.porcia.domain.food

import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import kotlin.math.abs
import kotlin.math.round

/** Не исполняет введённый текст. Умножение и деление выполняются раньше сложения и вычитания. */
object PortionMath {
    const val LIMIT = 48
    fun value(raw: String): Double? {
        if (raw.isEmpty() || raw.length > LIMIT) return null
        val s = raw.replace(',', '.').replace('×','*').replace('÷','/').replace('−','-')
        var i = 0
        fun spaces() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun number(): Double? {
            spaces()
            val from = i
            while (i < s.length && (s[i] in '0'..'9' || s[i] == '.')) i++
            return s.substring(from,i).toDoubleOrNull()?.takeIf { it.isFinite() && it <= 1000000.0 }
        }
        var term = number() ?: return null
        var sum = 0.0
        while (true) {
            spaces()
            if (i == s.length) break
            val op = s[i++]
            val n = number() ?: return null
            when (op) {
                '+', '-' -> { sum += term; term = if (op == '+') n else -n }
                '*' -> term *= n
                '/' -> if (n == 0.0) return null else term /= n
                else -> return null
            }
            if (abs(term) > 1e9 || abs(sum) > 1e9) return null
        }
        return (sum + term).takeIf { it.isFinite() && it > 0.0 }
    }
    fun grams(amount: String, one: String): Double? {
        val n = value(amount) ?: return null
        val factor = value(one) ?: return null
        val g = n * factor
        return if (g in 0.1..10000.0) round(g * 100) / 100 else null
    }
}

enum class PortionUnit(val short: String, val title: String, val volume: Int = 0) {
    GRAM("г","Граммы"), ML("мл","Миллилитры",1), PIECE("шт","Штуки"),
    SMALL("ч. л.","Чайные ложки",5), LARGE("ст. л.","Столовые ложки",15);

    fun defaultMass(name: String, serving: Double?): Double? {
        if (this == GRAM) return 1.0
        val n = name.lowercase().replace('ё','е')
        if (this == PIECE) return when {
            n.startsWith("яйцо курин") || n == "яйцо" -> 50.0
            else -> serving?.takeIf { it in 0.1..10000.0 }
        }
        // Грубые подсказки для ровной мерки. Всегда показываем коэффициент и даём его изменить.
        val density = when {
            n.startsWith("мед ") || n == "мед" -> 1.4
            n.startsWith("сахар ") || n == "сахар" -> .84
            n.startsWith("мука ") || n == "мука" -> .55
            n.startsWith("оливковое масло") || n.startsWith("масло олив") ||
                n.startsWith("подсолнечное масло") || n.startsWith("масло подсолнеч") -> .92
            listOf("чай ", "кофе ", "молоко", "кефир", "сок ", "вода", "йогурт", "сметана",
                "сливки", "бульон", "простокваша","ряженка","напиток").any { (n + " ").startsWith(it) } -> 1.0
            else -> return null
        }
        return density * volume
    }
}

fun FoodEntryEntity.reweigh(weight: Double): FoodEntryEntity {
    require(grams > 0 && weight in .1..10000.0)
    val ratio = weight / grams
    return copy(grams = weight, kcal = kcal * ratio, protein = protein * ratio, fat = fat * ratio,
        carbs = carbs * ratio, micros = Nutrients.decode(micros).scaled(ratio).encode())
}

fun ProductEntity.portion(day: Long, meal: Meal, weight: Double): FoodEntryEntity {
    require(weight in .1..10000.0)
    val f = weight / 100
    return FoodEntryEntity(epochDay = day, meal = meal, name = name, grams = weight,
        kcal = kcal100 * f, protein = protein100 * f, fat = fat100 * f, carbs = carbs100 * f,
        source = if (barcode == null) FoodSource.MANUAL else FoodSource.BARCODE,
        barcode = barcode, micros = Nutrients.decode(micros).scaled(f).encode(), spread = spread)
}
