package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AdditiveBookTest {

    private val book = AdditiveBook.parse(File("src/main/assets/additives.json").readText())

    private fun codes(text: String) = book.findInText(text).map { it.code }

    @Test
    fun `book is complete and readable`() {
        assertTrue(book.all.size > 600)
        // Все названия — по-русски: латиница допустима только внутри (AC, FCF, TBHQ).
        val foreign = book.all.filter { a -> !a.name.any { it in 'а'..'я' || it in 'А'..'Я' } }
        assertTrue("Без русского названия: ${foreign.map { it.code }}", foreign.isEmpty())
        val sentence = book.all.filter { it.name.endsWith(".") || it.name.length > 70 }
        assertTrue("Название — обрывок описания: ${sentence.map { it.code + " " + it.name }}", sentence.isEmpty())
        // Описания и пояснения меток есть у всех добавок высокого риска.
        book.all.filter { it.risk == AdditiveRisk.HIGH }.forEach { assertNotNull(it.code, it.summary) }
        // Метки — только известные приложению.
        book.all.forEach { a -> assertEquals(a.code, a.tags.size, a.tagList.size) }
    }

    @Test
    fun `finds codes written any way`() {
        assertEquals("E250", book.find("en:e250")?.code)
        assertEquals("E250", book.find("Е-250")?.code) // русская «Е»
        assertEquals("E160a", book.find("E 160 a")?.code)
        assertEquals("E160a", book.find("е160а")?.code) // русские «е» и «а»
        assertEquals("E101(iv)", book.find("e101iv")?.code)
        assertEquals("E450(iii)", book.find("E450(iii)")?.code)
        assertNull(book.find("сахар"))
        assertNull(book.find("E9"))
    }

    @Test
    fun `risk levels follow the evidence`() {
        assertEquals(AdditiveRisk.HIGH, book.find("E250")!!.risk) // нитрит: нитрозамины
        assertEquals(AdditiveRisk.HIGH, book.find("E171")!!.risk) // диоксид титана, запрещён в ЕС с 2022
        assertEquals(AdditiveRisk.HIGH, book.find("E102")!!.risk) // тартразин, «саутгемптонский» краситель
        assertEquals(AdditiveRisk.SAFE, book.find("E330")!!.risk) // лимонная кислота
        assertEquals(AdditiveRisk.SAFE, book.find("E300")!!.risk) // витамин C
        assertTrue(book.find("E951")!!.isNonNutritiveSweetener)
        assertTrue(AdditiveTag.PKU in book.find("E951")!!.tagList)
        assertFalse(book.find("E965")!!.isNonNutritiveSweetener) // мальтит — сахарный спирт
    }

    @Test
    fun `finds additives in a russian ingredient list`() {
        val text = "Состав: мука пшеничная, сахар, масло подсолнечное, эмульгатор лецитин соевый, " +
            "разрыхлитель гидрокарбонат натрия, консервант Е-202, краситель E160a, агар-агар."
        assertEquals(listOf("E322", "E500(ii)", "E202", "E160a", "E406"), codes(text))
    }

    @Test
    fun `names match whole words only`() {
        // «сорбат калия» не должен найтись внутри «полисорбат калия»
        assertFalse("E202" in codes("эмульгатор полисорбат калия"))
        // «а» после кода — союз, а не подвид E322a
        assertEquals(listOf("E322"), codes("эмульгатор Е322 а также следы сои").filter { it.startsWith("E322") })
        // Конфета «карамель» — не краситель E150
        assertTrue(codes("карамель леденцовая, сахар, патока").isEmpty())
    }

    @Test
    fun `sub-type wins over its parent and repeats are dropped`() {
        assertEquals(listOf("E322(i)"), codes("E322, E322(i), лецитин E322"))
        assertEquals(listOf("E330"), codes("лимонная кислота (E330), кислота лимонная"))
    }

    @Test
    fun `highlight ranges point at the text`() {
        val text = "Вода, Е-211, нитрит натрия"
        val ranges = book.codeRanges(text)
        assertEquals(listOf("E211", "E250"), ranges.map { it.second.code })
        assertEquals("Е-211", text.substring(ranges[0].first))
        assertEquals("нитрит натрия", text.substring(ranges[1].first))
    }

    @Test fun wholeEaeuIndexAndAllSubtypesAreReachable() {
        assertEquals(343, EaeuCodes.index.size)
        val mapped = book.all.map { it.key }.toSet()
        assertEquals(book.all.size, mapped.size)
        assertTrue("Missing codes " + (EaeuCodes.index.keys - mapped), mapped.containsAll(EaeuCodes.index.keys))
        for (a in book.all) {
            assertEquals(a.code, a, book.find(a.code))
            assertEquals(a.code, listOf(a.code), codes(a.code))
            assertEquals(a.code, a, app.porcia.ui.food.filter(book.all, book, a.code, null).first())
        }
        println("ADDITIVES=${mapped.size} EAEU_INDEX=${EaeuCodes.index.size}")
    }

    @Test fun unknownCodesArePreservedWithoutInventingAParentOrRisk() {
        assertEquals(listOf("E160z", "E9988"), book.unrecognized("E160z, Е‑9988, E9988, E‑330"))
        assertNull(book.find("E160z"))
        assertEquals(listOf("E423", "E386", "E479", "E450(iii)"), codes("Е‑423, ЭДТА динатрий, Е479, Е 450(III)"))
        assertEquals(listOf("E100", "E1000"), book.specific(listOf(Additive("E100","а",0),Additive("E1000","б",0))).map { it.code })
        val score = HarmScoring.score(HarmInput("Тест", 100.0, 0.0, 0.0, 25.0, Nutrients.decode(null),
            ProductComposition(ingredients="Е423, Е9988")), book)
        assertEquals(0, score.parts.getValue(HarmPart.ADDITIVES))
        assertTrue(score.missing.any { "E9988" in it })
        assertFalse(score.complete)
    }
}
