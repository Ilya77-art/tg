package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelParserTest {

    private fun LabelReading.v(f: LabelField) = requireNotNull(this[f]) { "нет $f в $values" }.value

    private fun assertClean(r: LabelReading, vararg fields: LabelField) {
        fields.forEach { assertNull("$it не должно быть сомнительным: ${r[it]}", r[it]?.doubt) }
    }

    @Test
    fun russianParagraph() {
        val r = LabelParser.parse(
            "Пищевая ценность на 100 г: белки 7,0 г, жиры 25,0 г, углеводы 52,0 г. " +
                "Энергетическая ценность 470 ккал/1966 кДж.",
        )
        assertEquals(7.0, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(25.0, r.v(LabelField.FAT), 0.01)
        assertEquals(52.0, r.v(LabelField.CARBS), 0.01)
        assertEquals(470.0, r.v(LabelField.ENERGY), 0.01)
        assertClean(r, LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS, LabelField.ENERGY)
        assertTrue(r.usable)
    }

    /** Так русский текст возвращает распознавание, знающее только латиницу. */
    @Test
    fun russianReadAsLatin() {
        val r = LabelParser.parse(
            "Nnwebar ueHHocTb Ha 100 r:\n6enkn 7,0 r, xupbl 25,0 r,\nyrneBogbl 52,0 r.\n" +
                "3HepreTnyeckar ueHHocTb 470 kKan / 1966 kDx",
        )
        assertEquals(7.0, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(25.0, r.v(LabelField.FAT), 0.01)
        assertEquals(52.0, r.v(LabelField.CARBS), 0.01)
        assertEquals(470.0, r.v(LabelField.ENERGY), 0.01)
        assertClean(r, LabelField.PROTEIN, LabelField.FAT, LabelField.CARBS, LabelField.ENERGY)
    }

    @Test
    fun englishTableWithServingColumn() {
        val r = LabelParser.parse(
            """
            Nutrition information
            Typical values per 100g per serving (30g)
            Energy 1854kJ/443kcal 556kJ/133kcal
            Fat 21g 6.3g
            of which saturates 9.4g 2.8g
            Carbohydrate 55g 16.5g
            of which sugars 30g 9.0g
            Fibre 2.5g 0.8g
            Protein 6.4g 1.9g
            Salt 0.60g 0.18g
            """.trimIndent(),
        )
        assertEquals(443.0, r.v(LabelField.ENERGY), 0.01)
        assertEquals(21.0, r.v(LabelField.FAT), 0.01)
        assertEquals(9.4, r.v(LabelField.SAT_FAT), 0.01)
        assertEquals(55.0, r.v(LabelField.CARBS), 0.01)
        assertEquals(30.0, r.v(LabelField.SUGAR), 0.01)
        assertEquals(2.5, r.v(LabelField.FIBER), 0.01)
        assertEquals(6.4, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(0.6, r.v(LabelField.SALT), 0.01)
        assertEquals(30.0, r.servingGrams!!, 0.01)
        assertEquals(0, r.doubtCount)
        assertTrue(r.notes.isEmpty())
        val m = r.micros()
        assertEquals(240.0, m[Nutrient.SODIUM]!!, 0.5)
        assertEquals(9.4, m[Nutrient.SAT_FAT]!!, 0.01)
    }

    /** Таблица распалась на колонки: сначала подписи, потом числа. */
    @Test
    fun columnLayout() {
        val r = LabelParser.parse(
            "Пищевая ценность на 100 г\nБелки\nЖиры\nУглеводы\nЭнергетическая ценность\n3,2 г\n2,5 г\n4,7 г\n52 ккал",
        )
        assertEquals(3.2, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(2.5, r.v(LabelField.FAT), 0.01)
        assertEquals(4.7, r.v(LabelField.CARBS), 0.01)
        assertEquals(52.0, r.v(LabelField.ENERGY), 0.01)
        assertEquals(0, r.doubtCount)
    }

    @Test
    fun lostDecimalCommaIsFlagged() {
        val r = LabelParser.parse("белки 32 г, жиры 2,5 г, углеводы 4,7 г. Энергетическая ценность 52 ккал")
        val p = r[LabelField.PROTEIN]!!
        assertEquals(3.2, p.value, 0.01)
        assertTrue(p.doubtful)
        assertClean(r, LabelField.FAT, LabelField.CARBS, LabelField.ENERGY)
    }

    @Test
    fun fixedValueIsUsedInLaterChecks() {
        val r = LabelParser.parse("белки 85 г, жиры 23,0 г, углеводы 32,0 г. Энергетическая ценность 368 ккал / 1540 кДж")
        assertEquals(8.5, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(1, r.doubtCount)
    }

    @Test
    fun inconsistentValuesAreFlagged() {
        val r = LabelParser.parse("белки 12 г, жиры 30 г, углеводы 40 г, 150 ккал")
        assertTrue(r[LabelField.ENERGY]!!.doubtful)
        assertTrue(r[LabelField.FAT]!!.doubtful)
    }

    @Test
    fun missingEnergyIsComputed() {
        val r = LabelParser.parse("белки 3,2 г; жиры 2,5 г; углеводы 4,7 г")
        val e = r[LabelField.ENERGY]!!
        assertEquals(54.1, e.value, 0.1)
        assertTrue(e.doubtful)
    }

    @Test
    fun missingMacroIsComputedFromEnergy() {
        val r = LabelParser.parse("Белки 7 г, жиры 25 г, 470 ккал")
        val c = r[LabelField.CARBS]!!
        assertEquals(54.3, c.value, 0.1)
        assertTrue(c.doubtful)
    }

    @Test
    fun dairyFatShare() {
        val r = LabelParser.parse(
            "Молоко питьевое ультрапастеризованное м.д.ж. 3,2%\n" +
                "Пищевая ценность в 100 г: белок 3,0 г, углеводы 4,7 г\nЭнергетическая ценность 58 ккал/243 кДж",
        )
        assertEquals(3.2, r.v(LabelField.FAT), 0.01)
        assertEquals(3.0, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(58.0, r.v(LabelField.ENERGY), 0.01)
        assertEquals(0, r.doubtCount)
    }

    @Test
    fun unreadableLabelsFallBackToProteinFatCarbsOrder() {
        val r = LabelParser.parse("Пищевая ценность на 100 г: Бxqzj 3,2 г, Жqzw 2,5 г, Уqqzzwvj 4,7 г; 52 ккал")
        assertEquals(3.2, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(2.5, r.v(LabelField.FAT), 0.01)
        assertEquals(4.7, r.v(LabelField.CARBS), 0.01)
        assertTrue(r[LabelField.PROTEIN]!!.doubtful)
        assertEquals(52.0, r.v(LabelField.ENERGY), 0.01)
    }

    @Test
    fun ingredientsDoNotStealNumbers() {
        val r = LabelParser.parse(
            "Состав: мука пшеничная, сахар, масло растительное, соль, разрыхлитель.\n" +
                "Пищевая ценность на 100 г: белки 7 г, жиры 25 г, углеводы 52 г, в т.ч. сахара 30 г; 470 ккал",
        )
        assertEquals(7.0, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(30.0, r.v(LabelField.SUGAR), 0.01)
        assertNull(r[LabelField.SALT])
    }

    @Test
    fun energyPairWithoutUnits() {
        val r = LabelParser.parse("Энергетическая ценность, кДж/ккал 1046/250\nБелки 10 г\nЖиры 1 г\nУглеводы 50 г")
        assertEquals(250.0, r.v(LabelField.ENERGY), 0.01)
        assertClean(r, LabelField.ENERGY)
    }

    @Test
    fun kilojoulesOnly() {
        val r = LabelParser.parse("Energy 1046 kJ\nFat 1 g\nCarbohydrate 50 g\nProtein 10 g")
        assertEquals(250.0, r.v(LabelField.ENERGY), 0.1)
        assertEquals(0, r.doubtCount)
    }

    @Test
    fun sodiumAndLessThan() {
        val r = LabelParser.parse("Белки 1 г, жиры 0,5 г, углеводы 10 г, сахара <0,5 г, натрий 240 мг, 50 ккал")
        assertEquals(0.6, r.v(LabelField.SALT), 0.01)
        assertEquals(0.0, r.v(LabelField.SUGAR), 0.01)
    }

    @Test
    fun kjKcalMismatchIsFlagged() {
        val r = LabelParser.parse("Энергетическая ценность 250 ккал / 2000 кДж; белки 10 г, жиры 1 г, углеводы 50 г")
        assertTrue(r[LabelField.ENERGY]!!.doubtful)
    }

    @Test
    fun servingOnlyGivesNote() {
        val r = LabelParser.parse("Per serving (30 g): Energy 133 kcal, Fat 6.3 g, Carbohydrate 16.5 g, Protein 1.9 g")
        assertFalse(r.notes.isEmpty())
    }

    @Test
    fun garbageGivesNothing() {
        val r = LabelParser.parse("Hello world 123 test")
        assertFalse(r.usable)
        assertTrue(r.values.isEmpty())
    }

    @Test
    fun bestPicksRicherReading() {
        val r = LabelParser.best(listOf("Белки\n3,2 г", "Белки 3,2 г, жиры 2,5 г, углеводы 4,7 г, 52 ккал"))
        assertNotNull(r[LabelField.CARBS])
    }

    @Test
    fun skeletonJoinsAlphabets() {
        assertEquals(LabelParser.skeleton("белки"), LabelParser.skeleton("6eлки"))
        assertEquals(LabelParser.skeleton("ккал"), LabelParser.skeleton("kkaл"))
    }

    /** Русский и казахский блоки на одной упаковке: второй не должен ничего перебить. */
    @Test
    fun bilingualLabel() {
        val r = LabelParser.parse(
            "Пищевая ценность в 100 г: белки 6 г, жиры 10 г, углеводы 60 г; энергетическая ценность 354 ккал\n" +
                "Тағамдық құндылығы 100 г: ақуыздар 6 г, майлар 10 г, көмірсулар 60 г; 354 ккал",
        )
        assertEquals(6.0, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(10.0, r.v(LabelField.FAT), 0.01)
        assertEquals(60.0, r.v(LabelField.CARBS), 0.01)
        assertEquals(354.0, r.v(LabelField.ENERGY), 0.01)
        assertEquals(0, r.doubtCount)
    }

    /** Единицы в заголовке строки: «Белки, г ... 3,2». */
    @Test
    fun unitsInRowHeader() {
        val r = LabelParser.parse(
            "Показатель на 100 г продукта\nБелки, г 3,2\nЖиры, г 3,6\nУглеводы, г 4,8\nЭнергетическая ценность, ккал 64",
        )
        assertEquals(3.2, r.v(LabelField.PROTEIN), 0.01)
        assertEquals(3.6, r.v(LabelField.FAT), 0.01)
        assertEquals(4.8, r.v(LabelField.CARBS), 0.01)
        assertEquals(64.0, r.v(LabelField.ENERGY), 0.01)
        assertEquals(0, r.doubtCount)
    }

    /** Строка с подписью без числа не забирает число следующей строки. */
    @Test
    fun missingRowValueStaysMissing() {
        val r = LabelParser.parse("Клетчатка\nБелки 3 г\nЖиры 2 г\nУглеводы 10 г\n70 ккал")
        assertEquals(3.0, r.v(LabelField.PROTEIN), 0.01)
        assertNull(r[LabelField.FIBER])
    }
}
