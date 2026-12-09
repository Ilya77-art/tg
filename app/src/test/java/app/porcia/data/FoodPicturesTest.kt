package app.porcia.data

import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.ui.food.catalogIdOf
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class FoodPicturesTest {
    private val pictures = FoodPictures(
        dir = File("build/tmp/pictures-test"),
        off = OpenFoodFactsClient(OkHttpClient()),
        dishIds = { setOf("borscht", "buckwheat") },
        dishNames = { mapOf("Борщ со сметаной" to "borscht", "Гречка отварная" to "buckwheat", "Уха" to "ukha") },
    )

    @Test
    fun dishById() {
        assertEquals("file:///android_asset/dishes/borscht.webp", pictures.dish("borscht"))
        assertNull(pictures.dish("ukha")) // блюдо есть в справочнике, а картинки нет
        assertNull(pictures.dish(null))
    }

    @Test
    fun dishByNameIgnoresCaseSpacesAndYo() {
        assertEquals("file:///android_asset/dishes/borscht.webp", pictures.dishByName("  борщ   со СМЕТАНОЙ "))
        assertEquals("file:///android_asset/dishes/buckwheat.webp", pictures.dishByName("Гречка отварная"))
        assertNull(pictures.dishByName("Уха"))
        assertNull(pictures.dishByName("Пицца"))
    }

    @Test
    fun catalogProductKeepsDishId() {
        assertEquals("borscht", catalogIdOf("custom:catalog:borscht"))
        assertNull(catalogIdOf("custom:1712345"))
        assertNull(catalogIdOf("4600000000000"))
    }
}
