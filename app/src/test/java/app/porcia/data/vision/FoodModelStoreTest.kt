package app.porcia.data.vision

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FoodModelStoreTest {

    private val data = ByteArray(300_000) { (it * 31 + it / 7).toByte() }
    private val sizes = listOf(120_000, 120_000, 60_000)
    private val parts = sizes.runningFold(0) { a, b -> a + b }.zipWithNext().mapIndexed { i, (from, to) ->
        ModelPart("m.part0$i", (to - from).toLong(), sha(data.copyOfRange(from, to)))
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun chunk(name: String): ByteArray {
        val i = name.last().digitToInt()
        val from = sizes.take(i).sum()
        return data.copyOfRange(from, from + sizes[i])
    }

    /** Поддельный сервер: отдаёт части, умеет Range; [cutAfter] — оборвать ответ после стольких байт. */
    private class Server(
        val files: (String) -> ByteArray?,
        var honourRange: Boolean = true,
        var cutAfter: Int? = null,
        var corrupt: String? = null,
        val down: Set<String> = emptySet(),
    ) : Interceptor {
        val ranges = mutableListOf<String?>()
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val host = request.url.host
            val name = request.url.pathSegments.last()
            fun reply(code: Int, body: ByteArray) = Response.Builder()
                .request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/octet-stream".toMediaType()))
                .build()
            if (host in down) throw IOException("нет связи с $host")
            var bytes = files(name) ?: return reply(404, ByteArray(0))
            if (name == corrupt) bytes = bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
            val range = request.header("Range")
            ranges += range
            var code = 200
            if (range != null && honourRange) {
                val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
                if (from >= bytes.size) return reply(416, ByteArray(0))
                bytes = bytes.copyOfRange(from, bytes.size)
                code = 206
            }
            cutAfter?.let { n -> if (bytes.size > n) bytes = bytes.copyOf(n) }
            return reply(code, bytes)
        }
    }

    private fun store(dir: File, server: Server, mirrors: List<String> = listOf("https://a.example/m/")) =
        FoodModelStore(dir, parts, mirrors, OkHttpClient.Builder().addInterceptor(server).build())

    private fun tempDir(): File = Files.createTempDirectory("model").toFile()

    @Test
    fun downloadsAllPartsIntoOneVerifiedFile() = runBlocking {
        val dir = tempDir()
        val s = store(dir, Server(::chunk))
        assertFalse(s.ready)
        var last = 0L
        s.download { last = it }
        assertTrue(s.ready)
        assertArrayEquals(data, s.file.readBytes())
        assertEquals(data.size.toLong(), last)
    }

    @Test
    fun resumesFromTheSameByteAfterABrokenConnection() = runBlocking {
        val dir = tempDir()
        val server = Server(::chunk, cutAfter = 50_000)
        val s = store(dir, server)
        try {
            s.download()
            fail("связь оборвалась — должна быть ошибка")
        } catch (e: IOException) {
        }
        assertEquals(50_000L, s.partialBytes)
        server.cutAfter = null
        server.ranges.clear()
        s.download()
        assertEquals("bytes=50000-", server.ranges.first())
        assertArrayEquals(data, s.file.readBytes())
    }

    @Test
    fun copesWithAServerThatIgnoresRange() = runBlocking {
        val dir = tempDir()
        val server = Server(::chunk, cutAfter = 70_000)
        val s = store(dir, server)
        runCatching { s.download() }
        server.cutAfter = null
        server.honourRange = false
        s.download()
        assertArrayEquals(data, s.file.readBytes())
    }

    @Test
    fun damagedPartIsDroppedAndDownloadedAgain() = runBlocking {
        val dir = tempDir()
        val server = Server(::chunk, corrupt = "m.part01")
        val s = store(dir, server)
        try {
            s.download()
            fail("битая часть не должна пройти проверку")
        } catch (e: ModelIntegrityException) {
        }
        // Первая часть цела и осталась, вторая удалена.
        assertEquals(120_000L, s.partialBytes)
        assertFalse(s.ready)
        server.corrupt = null
        s.download()
        assertArrayEquals(data, s.file.readBytes())
    }

    @Test
    fun fallsBackToTheSecondMirror() = runBlocking {
        val dir = tempDir()
        val server = Server(::chunk, down = setOf("a.example"))
        val s = store(dir, server, listOf("https://a.example/m/", "https://b.example/m/"))
        s.download()
        assertTrue(s.ready)
    }

    @Test
    fun deleteFreesTheSpace() = runBlocking {
        val dir = tempDir()
        val s = store(dir, Server(::chunk))
        s.download()
        val before = s.changes.value
        s.delete()
        assertFalse(s.ready)
        assertEquals(0L, s.partialBytes)
        assertTrue(s.changes.value > before)
    }

    /** Размеры и суммы в приложении совпадают с частями модели в репозитории — их и качает телефон. */
    @Test
    fun publishedPartsMatchTheRepository() {
        val models = File("models").takeIf { it.isDirectory } ?: File("app/models")
        FoodModelSource.PARTS.forEach { part ->
            val f = File(models, part.name)
            assertTrue("нет ${f.path}", f.isFile)
            assertEquals(part.name, part.size, f.length())
            assertEquals(part.name, part.sha256, FoodModelStore.sha256(f, 0, f.length()))
        }
        assertTrue(FoodModelSource.MIRRORS.all { it.contains(FoodModelSource.COMMIT) })
    }
}
