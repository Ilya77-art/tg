package app.porcia.data.barcode

import android.content.res.AssetManager
import org.tukaani.xz.LZMA2InputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Inflater

/** Продукт из офлайн-базы штрихкодов. null — в базе этого нет. Значения на 100 г (у напитков — на 100 мл). */
data class OfflineProduct(
    val gtin: Long,
    val name: String,
    val brand: String?,
    val kcal: Double?,
    val protein: Double?,
    val fat: Double?,
    val carbs: Double?,
    val sugars: Double?,
    val fiber: Double?,
    val satFat: Double?,
    val salt: Double?,
    val servingGrams: Double?,
    val drink: Boolean,
    val usda: Boolean = false,
    val composition: String? = null,
) {
    val hasNutrition: Boolean get() = kcal != null
}

/** Байты одной части базы: в приложении — файл из assets через mmap, в тестах — обычный файл. */
interface ShardSource {
    fun read(offset: Long, length: Int): ByteArray
}

/**
 * Офлайн-база штрихкодов — выгрузка Open Food Facts, собранная tools/barcodes/build.py (формат и что в неё
 * входит описаны там). Части базы отсортированы по коду; внутри — индекс первых кодов и блоки по 1024 записи,
 * каждый сжат LZMA2 (в первой версии формата — zlib). Поиск: двоичный по индексу, затем распаковка
 * одного блока (~45 КБ) — около миллисекунды.
 */
class OfflineBarcodes(private val sources: () -> List<ShardSource>) {
    private var loadLabels: () -> Map<Long,String> = { emptyMap() }
    private val labels by lazy { runCatching { loadLabels() }.getOrDefault(emptyMap()) }

    fun label(code: String): String? = gtin(code)?.let { labels[it] }

    private class Shard(
        val src: ShardSource,
        val version: Int,
        val firsts: LongArray,
        val offsets: IntArray,
        val lengths: IntArray,
        val dataStart: Long,
        val count: Int,
    )

    private val shards: List<Shard> by lazy {
        sources().mapNotNull { runCatching { open(it) }.getOrNull() }
            .filter { it.firsts.isNotEmpty() }
            .sortedBy { it.firsts[0] }
    }

    /** Сколько продуктов в базе. */
    val size: Int get() = shards.sumOf { it.count }

    fun lookup(code: String): OfflineProduct? {
        val gtin = gtin(code) ?: return null
        // Дополнение USDA перекрывается с OFF по диапазонам, но не по самим номерам.
        for (shard in shards.asReversed()) {
            val block = lastAtMost(shard.firsts, gtin)
            if (block < 0) continue
            val raw = shard.src.read(shard.dataStart + shard.offsets[block], shard.lengths[block])
            val data = if (shard.version >= 2) unlzma(raw) else inflate(raw)
            find(data, shard.firsts[block], gtin)?.let { product ->
                return labels[gtin]?.let { product.copy(composition = it) } ?: product
            }
        }
        return null
    }

    private fun open(src: ShardSource): Shard {
        val head = ByteBuffer.wrap(src.read(0, HEADER))
        val magic = ByteArray(4).also { head.get(it) }
        require(String(magic, Charsets.US_ASCII) == "PBC1") { "не база штрихкодов" }
        val version = head.short.toInt()
        require(version in 1..2) { "версия базы $version" }
        head.short // записей в блоке
        val count = head.int
        val blocks = head.int
        val index = ByteBuffer.wrap(src.read(HEADER.toLong(), blocks * INDEX_ENTRY))
        val firsts = LongArray(blocks)
        val offsets = IntArray(blocks)
        val lengths = IntArray(blocks)
        for (i in 0 until blocks) {
            firsts[i] = index.long
            offsets[i] = index.int
            lengths[i] = index.int
        }
        return Shard(src, version, firsts, offsets, lengths, HEADER.toLong() + blocks * INDEX_ENTRY, count)
    }

    private fun find(data: ByteArray, first: Long, gtin: Long): OfflineProduct? {
        val b = ByteBuffer.wrap(data)
        var code = first
        while (b.hasRemaining()) {
            code += varint(b)
            val mask = b.short.toInt() and 0xFFFF
            if (code > gtin) return null
            if (code < gtin) {
                // Не создаём массивы и строки для сотен соседних товаров.
                b.position(b.position() + Integer.bitCount(mask and 511) * 2)
                repeat(2) {
                    val bytes = varint(b).toInt()
                    b.position(b.position() + bytes)
                }
                continue
            }
            val values = arrayOfNulls<Double>(9)
            for (f in 0 until 9) {
                if (mask and (1 shl f) != 0) values[f] = (b.short.toInt() and 0xFFFF) / SCALES[f]
            }
            val name = string(b)
            val brand = string(b)
            if (code == gtin) {
                return OfflineProduct(
                    gtin = code,
                    name = name,
                    brand = brand.ifEmpty { null },
                    kcal = values[0],
                    protein = values[1],
                    fat = values[2],
                    carbs = values[3],
                    sugars = values[4],
                    fiber = values[5],
                    satFat = values[6],
                    salt = values[7],
                    servingGrams = values[8],
                    drink = mask and (1 shl 9) != 0,
                    usda = mask and (1 shl 10) != 0,
                )
            }
        }
        return null
    }

    companion object {
        private const val HEADER = 16
        private const val INDEX_ENTRY = 16

        /** Словарь LZMA2 блоков второй версии — DICT в tools/barcodes/build.py. */
        private const val LZMA2_DICT = 1 shl 17
        private val SCALES = doubleArrayOf(10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 100.0, 1.0)

        /** Папка базы в assets. */
        const val ASSET_DIR = "barcodes"

        /**
         * Штрихкод как число GTIN: ведущие нули не важны — «0012345678905» и «12345678905» один код.
         * null — не штрихкод товара (буквы, слишком короткий или длинный).
         */
        fun gtin(code: String): Long? {
            val c = code.trim()
            if (c.length !in 8..14 || !c.all { it in '0'..'9' }) return null
            return c.toLong().takeIf { it > 0 }
        }

        private fun readLabels(reader: java.io.BufferedReader): Map<Long,String> = reader.useLines { lines ->
            lines.associate { line -> line.substringBefore('\t').toLong() to line.substringAfter('\t') }
        }

        /** База из assets. Файлы хранятся несжатыми (noCompress), поэтому читаются через mmap без распаковки. */
        fun fromAssets(assets: AssetManager): OfflineBarcodes = OfflineBarcodes {
            assets.list(ASSET_DIR).orEmpty()
                .filter { it.startsWith("barcodes-") && it.endsWith(".bin") }
                .sorted()
                .map { AssetShard(assets, "$ASSET_DIR/$it") }
        }.also { it.loadLabels = { readLabels(assets.open("$ASSET_DIR/labels.tsv").bufferedReader()) } }

        /** База из папки на диске (тесты и проверка сборки). */
        fun fromDirectory(dir: File): OfflineBarcodes = OfflineBarcodes {
            dir.listFiles { f -> f.name.startsWith("barcodes-") && f.name.endsWith(".bin") }.orEmpty()
                .sortedBy { it.name }
                .map { FileShard(it) }
        }.also { it.loadLabels = { readLabels(File(dir, "labels.tsv").bufferedReader()) } }

        private fun lastAtMost(a: LongArray, x: Long): Int {
            var lo = 0
            var hi = a.size - 1
            var ans = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (a[mid] <= x) {
                    ans = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return ans
        }

        private fun unlzma(raw: ByteArray): ByteArray =
            LZMA2InputStream(ByteArrayInputStream(raw), LZMA2_DICT).use { it.readBytes() }

        private fun inflate(raw: ByteArray): ByteArray {
            val inf = Inflater()
            try {
                inf.setInput(raw)
                val out = ByteArrayOutputStream(raw.size * 4)
                val buf = ByteArray(8192)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            } finally {
                inf.end()
            }
        }

        private fun varint(b: ByteBuffer): Long {
            var shift = 0
            var result = 0L
            while (true) {
                val x = b.get().toInt() and 0xFF
                result = result or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return result
                shift += 7
            }
        }

        private fun string(b: ByteBuffer): String {
            val n = varint(b).toInt()
            if (n == 0) return ""
            val bytes = ByteArray(n)
            b.get(bytes)
            return String(bytes, Charsets.UTF_8)
        }
    }
}

/** Часть базы из assets: mmap, если файл не сжат; иначе — чтение потоком (так бывает в тестах). */
private class AssetShard(private val assets: AssetManager, private val path: String) : ShardSource {
    private val mapped: ByteBuffer? by lazy {
        runCatching {
            assets.openFd(path).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
            }
        }.getOrNull()
    }

    override fun read(offset: Long, length: Int): ByteArray {
        val out = ByteArray(length)
        val m = mapped
        if (m != null) {
            val b = m.duplicate()
            b.position(offset.toInt())
            b.get(out)
            return out
        }
        assets.open(path).use { input ->
            var skip = offset
            while (skip > 0) {
                val s = input.skip(skip)
                if (s <= 0) error("конец файла")
                skip -= s
            }
            var read = 0
            while (read < length) {
                val n = input.read(out, read, length - read)
                if (n < 0) error("конец файла")
                read += n
            }
        }
        return out
    }
}

private class FileShard(private val file: File) : ShardSource {
    override fun read(offset: Long, length: Int): ByteArray = RandomAccessFile(file, "r").use { f ->
        ByteArray(length).also {
            f.seek(offset)
            f.readFully(it)
        }
    }
}
