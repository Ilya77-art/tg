package app.porcia.data.update

import android.content.Context
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** Проверка, загрузка с докачкой, сверка суммы и подписи — на подставном «GitHub». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateManagerTest {

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val apk = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val requests = mutableListOf<String>()
    private lateinit var dir: File

    @Before
    fun clean() {
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().clear().commit()
        dir = File(context.cacheDir, "updates-test").apply { deleteRecursively() }
    }

    private fun latest(sha: String = apkSha, version: String = "99.1") =
        """{"tag_name":"v$version","name":"Порция $version","body":"- Новое","draft":false,"prerelease":false,""" +
            """"assets":[{"name":"porcia-$version.apk","size":${apk.size},"browser_download_url":"https://github.com/x/y/porcia.apk","digest":"sha256:$sha"}]}"""

    /** «GitHub»: отдаёт описание релиза и файл; [cutAt] — оборвать первую загрузку на этом байте. */
    private fun client(release: String?, cutAt: Int? = null): OkHttpClient {
        var cut = cutAt
        return OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val req = chain.request()
            requests += req.url.toString() + (req.header("Range")?.let { " $it" } ?: "")
            val builder = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("")
            if (req.url.host == "api.github.com") {
                return@Interceptor if (release == null) {
                    builder.code(404).body("{}".toResponseBody()).build()
                } else {
                    builder.code(200).body(release.toResponseBody("application/json".toMediaType())).build()
                }
            }
            val from = req.header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val upTo = cut ?: apk.size
            cut = null
            val bytes = apk.copyOfRange(from, upTo)
            builder.code(if (from > 0) 206 else 200).body(bytes.toResponseBody("application/octet-stream".toMediaType())).build()
        }).build()
    }

    private fun manager(http: OkHttpClient, verifier: ApkVerifier = ApkVerifier { null }) =
        UpdateManager(context, CoroutineScope(SupervisorJob() + Dispatchers.IO), http, dir, verifier)

    private fun UpdateManager.awaitSettled(): UpdateState {
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            val s = state.value
            if (s !is UpdateState.Downloading && s !is UpdateState.Verifying) return s
            Thread.sleep(20)
        }
        error("Загрузка не закончилась: ${state.value}")
    }

    @Test
    fun noReleasesMeansUpToDate() {
        val m = manager(client(release = null))
        runBlocking { m.check() }
        assertTrue(m.state.value is UpdateState.UpToDate)
    }

    @Test
    fun olderReleaseIsNotOffered() {
        val m = manager(client(latest(version = "0.1")))
        runBlocking { m.check() }
        assertTrue(m.state.value is UpdateState.UpToDate)
    }

    @Test
    fun downloadsVerifiesAndRemembersRelease() {
        val m = manager(client(latest()))
        runBlocking { m.check() }
        assertTrue(m.state.value is UpdateState.Available)
        m.download()
        val s = m.awaitSettled()
        assertTrue("$s", s is UpdateState.Ready)
        val file = (s as UpdateState.Ready).file
        assertEquals(apkSha, AppUpdates.sha256(file))
        // Следующий запуск помнит о новой версии и без сети.
        val again = manager(client(release = null))
        assertTrue(again.state.value is UpdateState.Available)
    }

    @Test
    fun resumesAfterBrokenDownload() {
        val m = manager(client(latest(), cutAt = 120_000))
        runBlocking { m.check() }
        m.download()
        val broken = m.awaitSettled()
        assertTrue("$broken", broken is UpdateState.Failed)
        m.download()
        val s = m.awaitSettled()
        assertTrue("$s", s is UpdateState.Ready)
        assertTrue(requests.any { it.endsWith("bytes=120000-") })
        assertEquals(apkSha, AppUpdates.sha256((s as UpdateState.Ready).file))
    }

    @Test
    fun wrongChecksumIsRejected() {
        val m = manager(client(latest(sha = "0".repeat(64))))
        runBlocking { m.check() }
        m.download()
        val s = m.awaitSettled()
        assertTrue("$s", s is UpdateState.Failed)
        assertTrue((s as UpdateState.Failed).message.contains("Контрольная сумма"))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".apk") })
    }

    @Test
    fun foreignSignatureIsRejected() {
        val m = manager(client(latest()), verifier = { "Файл подписан другим ключом — это не наша сборка. Ставить его не будем." })
        runBlocking { m.check() }
        m.download()
        val s = m.awaitSettled()
        assertTrue("$s", s is UpdateState.Failed)
        assertTrue((s as UpdateState.Failed).message.contains("другим ключом"))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".apk") })
    }

    @Test
    fun cancelledInstallKeepsTheFile() {
        val m = manager(client(latest()))
        runBlocking { m.check() }
        m.download()
        val ready = m.awaitSettled() as UpdateState.Ready
        m.show(UpdateState.Installing(ready.info))
        m.onInstallStatus(PackageInstaller.STATUS_FAILURE_ABORTED, null, null)
        val s = m.state.value
        assertTrue("$s", s is UpdateState.Ready)
        assertTrue((s as UpdateState.Ready).note!!.contains("отменили"))
    }

    @Test
    fun whatsNewNotShownAfterFreshInstall() {
        val m = manager(client(release = null))
        assertFalse(m.whatsNewPending())
        assertFalse(m.whatsNewPending())
    }
}
