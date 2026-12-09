package app.porcia.data

import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.remote.OpenFoodFactsClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Картинки еды для дневника и карточек продуктов.
 *
 * 1. Своё фото — снимок, по которому блюдо записали (files/photos/food).
 * 2. Фото продукта из Open Food Facts — по штрихкоду. Скачивается один раз и хранится на телефоне
 *    (files/pictures/off), дальше работает без интернета. Нет фото в карточке — помечаем и неделю
 *    не спрашиваем снова; нет связи — спросим в следующий раз.
 * 3. Картинка блюда справочника — нарисована заранее локальной моделью (assets/dishes, по одной
 *    на каждое подобранное блюдо). Ищется по id справочника или по названию записи.
 * 4. Иначе картинки нет — экран рисует оформленную подложку цвета приёма пищи.
 */
class FoodPictures(
    private val dir: File,
    private val off: OpenFoodFactsClient,
    /** Какие картинки блюд есть в приложении: id справочника. */
    dishIds: () -> Set<String> = { emptySet() },
    /** Названия блюд справочника → id: записи дневника хранят название, а не id. */
    dishNames: () -> Map<String, String> = { emptyMap() },
) {
    private val dishes by lazy(dishIds)
    private val names by lazy { dishNames().mapKeys { (k, _) -> nameKey(k) } }

    /** Картинка блюда справочника по id ("borscht") — адрес для Coil; null — картинки нет. */
    fun dish(id: String?): String? = id?.takeIf { it in dishes }?.let { "$ASSET_DIR$it.webp" }

    /** Картинка блюда по названию записи («Борщ со сметаной»). */
    fun dishByName(name: String): String? = dish(names[nameKey(name)])

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loading = ConcurrentHashMap<String, Deferred<File?>>()

    /** Своё фото записи, если файл на месте. */
    fun own(entry: FoodEntryEntity): File? = entry.photoPath?.let(::File)?.takeIf { it.isFile && it.length() > 0 }

    /** Фото продукта, если оно уже скачано. */
    fun cachedProduct(barcode: String): File? = productFile(barcode).takeIf { it.isFile && it.length() > 0 }

    /** Фото продукта: из памяти телефона или из Open Food Facts. null — фото нет или нет связи. */
    suspend fun product(barcode: String): File? {
        cachedProduct(barcode)?.let { return it }
        val key = key(barcode) ?: return null
        val none = File(dir, "off/$key.none")
        if (none.exists() && System.currentTimeMillis() - none.lastModified() < RETRY_MS) return null
        val job = loading.computeIfAbsent(key) { scope.async { fetch(barcode, none) } }
        return try {
            job.await()
        } finally {
            loading.remove(key, job)
        }
    }

    private suspend fun fetch(barcode: String, none: File): File? {
        val target = productFile(barcode)
        target.parentFile?.mkdirs()
        return try {
            val url = off.imageUrl(barcode)
            if (url != null && off.download(url, target)) {
                none.delete()
                target
            } else {
                none.createNewFile()
                none.setLastModified(System.currentTimeMillis())
                null
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun productFile(barcode: String) = File(dir, "off/${key(barcode) ?: "_"}.jpg")

    companion object {
        private const val RETRY_MS = 7L * 24 * 3600 * 1000
        private const val ASSET_DIR = "file:///android_asset/dishes/"

        internal fun nameKey(name: String) = name.trim().lowercase().replace('ё', 'е').replace(Regex("\\s+"), " ")

        /** Имя файла из штрихкода: только цифры, иначе картинку не ищем. */
        internal fun key(barcode: String): String? = barcode.takeIf { it.length in 6..14 && it.all(Char::isDigit) }
    }
}
