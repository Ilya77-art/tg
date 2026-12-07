package app.porcia.domain.food

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

class FoodTextIndexTest {

    @Test
    fun `half precision round trip`() {
        for (v in listOf(0f, 1f, -1f, 0.5f, 0.0312f, -0.2071f, 6.1e-5f, 1e-7f, 65504f)) {
            val back = Half.toFloat(Half.fromFloat(v))
            assertTrue("$v → $back", abs(back - v) <= maxOf(abs(v) * 1e-3f, 6e-8f))
        }
        assertEquals(0x3C00, Half.fromFloat(1f).toInt() and 0xFFFF)
        assertEquals(Float.POSITIVE_INFINITY, Half.toFloat(0x7C00.toShort()))
    }

    @Test
    fun `reads the file and takes the best description of each dish`() {
        val rows = listOf("soup" to floatArrayOf(1f, 0f), "soup" to floatArrayOf(0f, 1f), "_nonfood" to floatArrayOf(-1f, 0f))
        val index = FoodTextIndex.read(file(rows, scale = 10f, bias = -5f))
        assertEquals(listOf("soup", "soup", "_nonfood"), index.rowIds)
        assertEquals(setOf("soup"), index.foodIds)
        val p = index.probabilities(floatArrayOf(0f, 1f))
        // лучшее описание супа совпадает со снимком: sigmoid(10 · 1 − 5)
        assertEquals(FoodTextIndex.sigmoid(5f), p.getValue("soup"), 1e-4f)
        assertEquals(FoodTextIndex.sigmoid(-5f), p.getValue("_nonfood"), 1e-4f)
    }

    @Test
    fun `shipped vectors are unit length`() {
        val bytes = File("src/main/assets/models/food_text.bin").readBytes()
        val index = FoodTextIndex.read(bytes)
        assertTrue(index.rowIds.size > 500)
        // Вектор снимка, совпадающий с первым описанием, должен давать этому блюду почти единицу.
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.position(24)
        val names = b.int
        b.position(28 + names)
        val first = FloatArray(index.dim) { Half.toFloat(b.short) }
        val norm = sqrt(first.sumOf { (it * it).toDouble() })
        assertEquals(1.0, norm, 0.01)
        assertTrue(index.probabilities(first).getValue(index.rowIds[0]) > 0.99f)
    }

    @Test
    fun `memory needs a really similar photo`() {
        val a = unit(floatArrayOf(1f, 0f, 0f))
        val same = unit(floatArrayOf(0.98f, 0.2f, 0f)) // сходство ≈ 0,98
        val other = unit(floatArrayOf(0.8f, 0.6f, 0f)) // сходство 0,8
        val memory = listOf(RememberedPhoto(same, listOf("borscht", "p_rye_bread")), RememberedPhoto(other, listOf("pizza")))
        val boosts = PhotoMemory.boosts(a, memory)
        assertEquals(setOf("borscht", "p_rye_bread"), boosts.keys)
        assertEquals(PhotoMemory.TOP, boosts.getValue("borscht"), 1e-4f)
        // вектор в байтах и обратно
        val back = PhotoMemory.decode(PhotoMemory.encode(same))
        same.indices.forEach { assertEquals(same[it], back[it], 1e-3f) }
    }

    private fun unit(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(v.size) { v[it] / n }
    }

    private fun file(rows: List<Pair<String, FloatArray>>, scale: Float, bias: Float): ByteArray {
        val dim = rows.first().second.size
        val names = rows.joinToString("\n") { it.first }.toByteArray()
        val b = ByteBuffer.allocate(28 + names.size + rows.size * dim * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("PTXT".toByteArray()).putInt(1).putInt(dim).putInt(rows.size).putFloat(scale).putFloat(bias)
        b.putInt(names.size).put(names)
        rows.forEach { (_, v) -> v.forEach { b.putShort(Half.fromFloat(it)) } }
        return b.array()
    }
}
