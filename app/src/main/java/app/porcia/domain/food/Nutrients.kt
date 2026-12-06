package app.porcia.domain.food

import java.util.Locale

enum class NutrientGroup(val title: String) {
    CARBS("Углеводы и клетчатка"),
    FATS("Жиры и жирные кислоты"),
    MINERALS("Минералы"),
    VITAMINS("Витамины"),
    OTHER("Кофеин и алкоголь"),
}

/**
 * Нутриенты сверх калорий и БЖУ. [key] — короткий ключ для хранения в базе («fib=2.1;na=120»):
 * его нельзя менять, иначе старые записи потеряют данные.
 */
enum class Nutrient(val key: String, val title: String, val unit: String, val group: NutrientGroup) {
    FIBER("fib", "Клетчатка", "г", NutrientGroup.CARBS),
    SUGARS("sug", "Сахара", "г", NutrientGroup.CARBS),

    SAT_FAT("sfa", "Насыщенные", "г", NutrientGroup.FATS),
    MONO_FAT("mufa", "Мононенасыщенные", "г", NutrientGroup.FATS),
    POLY_FAT("pufa", "Полиненасыщенные", "г", NutrientGroup.FATS),
    CHOLESTEROL("chol", "Холестерин", "мг", NutrientGroup.FATS),

    SODIUM("na", "Натрий", "мг", NutrientGroup.MINERALS),
    POTASSIUM("k", "Калий", "мг", NutrientGroup.MINERALS),
    CALCIUM("ca", "Кальций", "мг", NutrientGroup.MINERALS),
    MAGNESIUM("mg", "Магний", "мг", NutrientGroup.MINERALS),
    PHOSPHORUS("p", "Фосфор", "мг", NutrientGroup.MINERALS),
    IRON("fe", "Железо", "мг", NutrientGroup.MINERALS),
    ZINC("zn", "Цинк", "мг", NutrientGroup.MINERALS),
    COPPER("cu", "Медь", "мг", NutrientGroup.MINERALS),
    MANGANESE("mn", "Марганец", "мг", NutrientGroup.MINERALS),
    SELENIUM("se", "Селен", "мкг", NutrientGroup.MINERALS),

    VIT_A("va", "Витамин A", "мкг", NutrientGroup.VITAMINS),
    VIT_D("vd", "Витамин D", "мкг", NutrientGroup.VITAMINS),
    VIT_E("ve", "Витамин E", "мг", NutrientGroup.VITAMINS),
    VIT_K("vk", "Витамин K", "мкг", NutrientGroup.VITAMINS),
    VIT_C("vc", "Витамин C", "мг", NutrientGroup.VITAMINS),
    B1("b1", "B1 (тиамин)", "мг", NutrientGroup.VITAMINS),
    B2("b2", "B2 (рибофлавин)", "мг", NutrientGroup.VITAMINS),
    B3("b3", "B3 (ниацин)", "мг", NutrientGroup.VITAMINS),
    B5("b5", "B5 (пантотеновая к-та)", "мг", NutrientGroup.VITAMINS),
    B6("b6", "B6", "мг", NutrientGroup.VITAMINS),
    FOLATE("b9", "B9 (фолаты)", "мкг", NutrientGroup.VITAMINS),
    B12("b12", "B12", "мкг", NutrientGroup.VITAMINS),
    CHOLINE("cho", "Холин", "мг", NutrientGroup.VITAMINS),

    CAFFEINE("caf", "Кофеин", "мг", NutrientGroup.OTHER),
    ALCOHOL("alc", "Алкоголь", "г", NutrientGroup.OTHER),
    ;

    companion object {
        private val byKey = entries.associateBy { it.key }
        fun forKey(key: String): Nutrient? = byKey[key]
    }
}

/**
 * Набор нутриентов: на 100 г (у продукта) или на порцию (у записи дневника).
 * Отсутствие ключа — «нет данных», а не ноль: иначе отчёт занизит то, чего мы просто не знаем.
 */
class Nutrients(private val values: Map<Nutrient, Double>) {

    operator fun get(n: Nutrient): Double? = values[n]

    val isEmpty: Boolean get() = values.isEmpty()
    val keys: Set<Nutrient> get() = values.keys

    fun scaled(factor: Double): Nutrients = Nutrients(values.mapValues { it.value * factor })

    /** Те же нутриенты, но с заменой: значение null убирает нутриент («нет данных»). */
    fun replaced(vararg pairs: Pair<Nutrient, Double?>): Nutrients {
        val m = values.toMutableMap()
        for ((n, v) in pairs) {
            if (v == null || v < 0 || !v.isFinite()) m.remove(n) else m[n] = v
        }
        return Nutrients(m)
    }

    operator fun plus(other: Nutrients): Nutrients {
        if (other.isEmpty) return this
        if (isEmpty) return other
        val out = HashMap(values)
        other.values.forEach { (k, v) -> out[k] = (out[k] ?: 0.0) + v }
        return Nutrients(out)
    }

    /** Строка для базы: «fib=2.1;na=120». Порядок — как в [Nutrient], чтобы одинаковые наборы давали одну строку. */
    fun encode(): String? = if (values.isEmpty()) null else Nutrient.entries
        .mapNotNull { n -> values[n]?.let { n.key + "=" + num(it) } }
        .joinToString(";")

    override fun equals(other: Any?) = other is Nutrients && other.values == values
    override fun hashCode() = values.hashCode()
    override fun toString() = encode().orEmpty()

    companion object {
        val EMPTY = Nutrients(emptyMap())

        fun of(vararg pairs: Pair<Nutrient, Double?>): Nutrients =
            Nutrients(pairs.mapNotNull { (n, v) -> v?.takeIf { it.isFinite() && it >= 0 }?.let { n to it } }.toMap())

        /** Разбор строки из базы. Неизвестные ключи (из будущих версий) и мусор пропускаем. */
        fun decode(s: String?): Nutrients {
            if (s.isNullOrBlank()) return EMPTY
            val map = HashMap<Nutrient, Double>()
            s.split(';').forEach { part ->
                val i = part.indexOf('=')
                if (i <= 0) return@forEach
                val n = Nutrient.forKey(part.substring(0, i).trim()) ?: return@forEach
                val v = part.substring(i + 1).trim().toDoubleOrNull() ?: return@forEach
                if (v.isFinite() && v >= 0) map[n] = v
            }
            return Nutrients(map)
        }

        /** Компактно: до 4 значащих цифр, без хвостовых нулей. */
        private fun num(v: Double): String {
            val s = when {
                v >= 100 -> String.format(Locale.ROOT, "%.0f", v)
                v >= 10 -> String.format(Locale.ROOT, "%.1f", v)
                v >= 1 -> String.format(Locale.ROOT, "%.2f", v)
                else -> String.format(Locale.ROOT, "%.3f", v)
            }
            return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
        }
    }
}
