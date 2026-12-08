package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductCodesTest {

    @Test
    fun plainBarcodesPassAsTheyAre() {
        assertEquals("4601234567893", ProductCodes.parse("4601234567893"))
        assertEquals("46012345", ProductCodes.parse("46012345"))
        assertNull(ProductCodes.parse("12345"))
        assertNull(ProductCodes.parse(""))
    }

    @Test
    fun chestnyZnakDataMatrixGivesTheGtin() {
        // Молочка: 01 + GTIN-14, 21 + серийный номер, GS, 93 + криптохвост.
        val milk = "0104601234567893215Ab3Cd\u001d93dGVz"
        assertEquals("4601234567893", ProductCodes.parse(milk))
        // Со служебным префиксом сканера и FNC1 в начале.
        assertEquals("4607002012343", ProductCodes.parse("]d2\u001d0104607002012343215'qW?e\u001d91EE10\u001d92abc"))
        // В скобках, как печатают под кодом.
        assertEquals("4607002012343", ProductCodes.parse("(01)04607002012343(21)AbCdEf"))
    }

    @Test
    fun digitalLinkInQr() {
        assertEquals("4601234567893", ProductCodes.parse("https://id.gs1.org/01/04601234567893/21/abc"))
        assertNull(ProductCodes.parse("https://example.com/promo?01=123"))
    }

    @Test
    fun wrongCheckDigitIsNotAProduct() {
        assertNull(ProductCodes.parse("0104601234567890215Ab3Cd"))
        assertFalse(ProductCodes.valid("4601234567890"))
        assertTrue(ProductCodes.valid("029000012349"))
        assertTrue(ProductCodes.valid("123456789012"))
    }

    @Test
    fun outerPackagingKeepsAllDigits() {
        // Уровень упаковки 1 — коробка: код другой, ищем как есть.
        val gtin = "1460123456789"
        val body = gtin
        var s = 0
        body.reversed().forEachIndexed { i, c -> s += (c - '0') * if (i % 2 == 0) 3 else 1 }
        val full = body + ((10 - s % 10) % 10)
        assertEquals(full, ProductCodes.parse("01${full}21XYZ"))
    }

    @Test
    fun russianPrefix() {
        assertTrue(ProductCodes.russian("4601234567893"))
        assertTrue(ProductCodes.russian("04601234567893"))
        assertFalse(ProductCodes.russian("029000012349"))
        assertFalse(ProductCodes.russian("4820000000000"))
    }
}
