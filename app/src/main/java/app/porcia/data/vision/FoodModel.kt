package app.porcia.data.vision

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Часть файла модели: имя, размер и контрольная сумма SHA-256.
 */
data class ModelPart(val name: String, val size: Long, val sha256: String)

/**
 * Откуда качать модель распознавания еды (SigLIP 2, 306 МБ). Модель не входит в APK: так приложение
 * в четыре раза меньше и обновляется быстрее, а модель скачивается один раз и переживает обновления.
 *
 * Части лежат в открытом репозитории приложения (app/models), адрес закреплён за коммитом — содержимое
 * по нему не меняется. Каждая часть сверяется по SHA-256: битый или подменённый файл не запустится.
 */
object FoodModelSource {
    const val COMMIT = "57468b0dfdc5963e633f6062e34f5793952cbc0a"
    private const val REPO = "Ilya77-art/tg"

    val MIRRORS = listOf(
        "https://raw.githubusercontent.com/$REPO/$COMMIT/app/models/",
        "https://github.com/$REPO/raw/$COMMIT/app/models/",
    )

    val PARTS = listOf(
        ModelPart("food_vision.tflite.part00", 94_371_840, "e3e92dd6608b0fc387c2439af7448f5ce2c545572408277a5a75d068128c43c9"),
        ModelPart("food_vision.tflite.part01", 94_371_840, "fa2dd2f17ab7aceacb0e4bb91a9cf752796fac52eb912f2d5f12ea9677092999"),
        ModelPart("food_vision.tflite.part02", 94_371_840, "d0f7b513d0014f1d8f7a5ca600b96467ceaa1fe5507bc91571454f2c31332a17"),
        ModelPart("food_vision.tflite.part03", 37_866_856, "e8cc04a2f04638aace399e3eeb8f1cda98416e8daa0f56da94517ce15d445297"),
    )
}

/** Что с моделью на телефоне. */
sealed interface ModelState {
    data object Ready : ModelState

    /** Не скачана; [bytes] — сколько уже лежит от прерванной загрузки. */
    data class Missing(val bytes: Long, val total: Long) : ModelState

    /** Ждём подходящую сеть (Wi-Fi или любую — [wifiOnly]). */
    data class Waiting(val bytes: Long, val total: Long, val wifiOnly: Boolean) : ModelState
    data class Downloading(val bytes: Long, val total: Long) : ModelState
}

class ModelIntegrityException(message: String) : IOException(message)

/**
 * Файл модели на телефоне и его загрузка. Качает части по порядку в один файл, после обрыва
 * продолжает с того же байта (Range), каждую часть проверяет по SHA-256 и только целиком
 * проверенный файл переименовывает в рабочий.
 */
class FoodModelStore(
    private val dir: File,
    private val parts: List<ModelPart> = FoodModelSource.PARTS,
    private val mirrors: List<String> = FoodModelSource.MIRRORS,
    private val http: OkHttpClient = defaultClient(),
) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "models"))

    val file = File(dir, "food_vision.tflite")
    private val partial = File(dir, "food_vision.tflite.download")
    val total: Long = parts.sumOf { it.size }

    private val _progress = MutableStateFlow<Long?>(null)

    /** Сколько байт скачано, пока идёт загрузка (null — не идёт). */
    val progress: StateFlow<Long?> = _progress.asStateFlow()

    private val _changes = MutableStateFlow(0)

    /** Меняется, когда модель появилась или удалена: экраны перечитывают [ready]. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    val ready: Boolean get() = file.length() == total

    /** Сколько лежит от прерванной загрузки. */
    val partialBytes: Long get() = if (ready) total else partial.length().coerceIn(0, total)

    /**
     * Скачать недостающее. [onProgress] вызывается не чаще раза в ~256 КБ.
     * Ошибка сети — [IOException]; повреждённая часть удаляется, следующая попытка скачает её заново.
     */
    suspend fun download(onProgress: suspend (Long) -> Unit = {}) = withContext(Dispatchers.IO) {
        if (ready) return@withContext
        dir.mkdirs()
        try {
            if (partial.length() > total) truncate(total)
            var offset = 0L
            for (part in parts) {
                val end = offset + part.size
                if (partial.length() < end) fetch(part, offset, onProgress)
                if (sha256(partial, offset, part.size) != part.sha256) {
                    truncate(offset)
                    throw ModelIntegrityException("Часть модели скачалась с ошибкой — скачаем её заново.")
                }
                offset = end
            }
            if (partial.length() != total) throw ModelIntegrityException("Размер модели не сошёлся — скачаем заново.")
            file.delete()
            if (!partial.renameTo(file)) throw IOException("Не удалось сохранить модель.")
            _changes.value++
        } finally {
            _progress.value = null
        }
    }

    /** Докачать часть, начинающуюся в общем файле с байта [offset], с того места, где остановились. */
    private suspend fun fetch(part: ModelPart, offset: Long, onProgress: suspend (Long) -> Unit) {
        var lastError: IOException? = null
        for (mirror in mirrors) {
            currentCoroutineContext().ensureActive()
            val from = partial.length() - offset
            val request = Request.Builder()
                .url(mirror + part.name)
                .apply { if (from > 0) header("Range", "bytes=$from-") }
                .build()
            try {
                http.newCall(request).execute().use { response ->
                    if (response.code == 416) return // часть уже целиком у нас
                    if (!response.isSuccessful) throw IOException("Сервер ответил ${response.code}")
                    // Сервер мог проигнорировать Range и отдать файл с начала: пропускаем уже скачанное.
                    var skip = if (response.code == 206) 0L else from
                    val body = response.body
                    RandomAccessFile(partial, "rw").use { out ->
                        out.seek(offset + from)
                        val buffer = ByteArray(64 * 1024)
                        var written = offset + from
                        var reported = written
                        body.byteStream().use { input ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                var start = 0
                                var count = n
                                if (skip > 0) {
                                    val s = minOf(skip, n.toLong()).toInt()
                                    skip -= s
                                    start = s
                                    count = n - s
                                    if (count == 0) continue
                                }
                                val room = (offset + part.size - written).toInt().coerceAtLeast(0)
                                val take = minOf(count, room)
                                if (take > 0) {
                                    out.write(buffer, start, take)
                                    written += take
                                }
                                if (written - reported >= 256 * 1024) {
                                    reported = written
                                    _progress.value = written
                                    onProgress(written)
                                }
                                if (written >= offset + part.size) break
                            }
                        }
                        _progress.value = written
                        onProgress(written)
                        if (written < offset + part.size) throw IOException("Связь оборвалась на ${written / MB} МБ из ${total / MB} МБ.")
                    }
                }
                return
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Не удалось скачать модель.")
    }

    private fun truncate(length: Long) {
        if (!partial.exists()) return
        RandomAccessFile(partial, "rw").use { it.setLength(length) }
    }

    /** Удалить модель и недокачанное (освободить место). */
    fun delete() {
        file.delete()
        partial.delete()
        _changes.value++
    }

    companion object {
        const val MB = 1024L * 1024L

        fun sha256(file: File, offset: Long, length: Long): String {
            val digest = MessageDigest.getInstance("SHA-256")
            RandomAccessFile(file, "r").use { f ->
                if (f.length() < offset + length) return ""
                f.seek(offset)
                val buffer = ByteArray(256 * 1024)
                var left = length
                while (left > 0) {
                    val n = f.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) return ""
                    digest.update(buffer, 0, n)
                    left -= n
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
