package app.porcia.domain.food

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Прошлое фото еды: вектор снимка и блюда, которые человек с него записал. */
class RememberedPhoto(val embedding: FloatArray, val foodIds: List<String>)

/**
 * Личная память распознавания: дома едят одно и то же из одной посуды, и такое фото почти совпадает
 * с прошлым. Если новый снимок очень похож на записанный раньше, блюда с того снимка поднимаются —
 * так распознавание узнаёт домашние блюда, которых модель «не знает», после первой же записи.
 *
 * Хранится только вектор снимка (2 КБ), не само фото; всё остаётся на телефоне.
 */
object PhotoMemory {

    /** Сходство, с которого фото считаем «тем же блюдом»: разные блюда так похожи в 1 случае из 1000. */
    const val FROM = 0.85f

    /** При таком сходстве — почти наверняка то же блюдо. */
    const val FULL = 0.95f

    /** Наибольшая вероятность, которую даёт память: модель с уверенным ответом она не перебивает. */
    const val TOP = 0.9f

    /** Сколько последних фото помнить. */
    const val KEEP = 1500

    fun boosts(query: FloatArray, memory: List<RememberedPhoto>): Map<String, Float> {
        val out = HashMap<String, Float>()
        for (m in memory) {
            if (m.embedding.size != query.size) continue
            val sim = dot(query, m.embedding)
            if (sim < FROM) continue
            val p = TOP * ((sim - FROM) / (FULL - FROM)).coerceIn(0f, 1f)
            for (id in m.foodIds) if (p > (out[id] ?: 0f)) out[id] = p
        }
        return out
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** Вектор в байты (float16): вдвое компактнее, точности для сходства хватает с запасом. */
    fun encode(v: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        v.forEach { b.putShort(Half.fromFloat(it)) }
        return b.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 2) { Half.toFloat(b.short) }
    }
}
