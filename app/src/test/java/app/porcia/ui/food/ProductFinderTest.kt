package app.porcia.ui.food

import app.porcia.data.remote.OpenFoodFactsClient
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductFinderTest {
    @Test
    fun nameQueryKeepsTheFirstWords() {
        assertEquals("Халва подсолнечная глазированная", NameQuery.of("Халва подсолнечная глазированная в шоколадной глазури 250 г"))
        assertEquals("Сырок Б.Ю. Александров", NameQuery.of("Сырок «Б.Ю. Александров» 26%"))
        assertEquals("", NameQuery.of("250 г"))
    }

    @Test
    fun codeSpellings() {
        assertEquals(listOf("049000000443", "0049000000443"), OpenFoodFactsClient.codeVariants("049000000443"))
        assertEquals(listOf("0049000000443", "049000000443"), OpenFoodFactsClient.codeVariants("0049000000443"))
        assertEquals(listOf("4600080282004"), OpenFoodFactsClient.codeVariants("4600080282004"))
        assertEquals(listOf("46000802"), OpenFoodFactsClient.codeVariants("46000802"))
    }
}
