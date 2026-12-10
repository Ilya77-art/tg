package app.porcia.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppUpdatesTest {

    private val sha = "a".repeat(40) + "0123456789abcdef01234567"

    private fun release(
        tag: String = "v2.8",
        body: String = "## Что нового\\n- Рецепты\\n- **Кладовая**",
        assets: String = """[{"name":"porcia-2.8.apk","size":20971520,"browser_download_url":"https://github.com/x/y/releases/download/v2.8/porcia-2.8.apk","digest":"sha256:$sha"}]""",
        extra: String = "",
    ) = """{"tag_name":"$tag","name":"Порция 2.8","body":"$body","draft":false,"prerelease":false,"html_url":"https://github.com/x/y/releases/tag/v2.8","assets":$assets$extra}"""

    @Test
    fun parsesReleaseWithGithubDigest() {
        val r = AppUpdates.parseRelease(release())!!
        assertEquals("2.8", r.version)
        assertEquals("Порция 2.8", r.title)
        assertEquals(20_971_520L, r.apkSize)
        assertEquals(sha, r.sha256)
        assertTrue(r.apkUrl.endsWith("porcia-2.8.apk"))
    }

    @Test
    fun checksumFromNotesWhenNoDigestAndHiddenFromText() {
        val assets = """[{"name":"porcia-2.8.apk","size":10,"browser_download_url":"https://github.com/x/y/a.apk"}]"""
        val r = AppUpdates.parseRelease(release(body = "- Рецепты\\nSHA-256: ${sha.uppercase()}", assets = assets))!!
        assertEquals(sha, r.sha256)
        assertFalse(r.notes.contains("SHA"))
        assertEquals(listOf(NoteBlock.Bullet("Рецепты")), AppUpdates.noteBlocks(r.notes))
    }

    @Test
    fun notAnUpdate() {
        assertNull(AppUpdates.parseRelease(release(assets = "[]")))
        assertNull(AppUpdates.parseRelease(release(assets = """[{"name":"notes.txt","size":1,"browser_download_url":"https://x/notes.txt"}]""")))
        assertNull(AppUpdates.parseRelease(release(assets = """[{"name":"a.apk","size":1,"browser_download_url":"http://x/a.apk"}]""")))
        assertNull(AppUpdates.parseRelease(release().replace("\"prerelease\":false", "\"prerelease\":true")))
        assertNull(AppUpdates.parseRelease(release(tag = "latest")))
        assertNull(AppUpdates.parseRelease("<html>rate limited</html>"))
    }

    @Test
    fun picksApkForThisPhone() {
        val names = listOf("porcia-2.8-armeabi-v7a.apk", "porcia-2.8-arm64-v8a.apk", "notes.txt")
        assertEquals("porcia-2.8-arm64-v8a.apk", AppUpdates.pickApk(names, listOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertEquals("porcia-2.8-armeabi-v7a.apk", AppUpdates.pickApk(names, listOf("armeabi-v7a", "armeabi")))
        // Эмулятор x86_64: подходящей сборки нет, а «x86» не путается с «x86_64».
        assertNull(AppUpdates.pickApk(names, listOf("x86_64", "x86")))
        assertEquals("porcia-x86_64.apk", AppUpdates.pickApk(listOf("porcia-x86.apk", "porcia-x86_64.apk"), listOf("x86_64", "x86")))
        // Общая сборка — запасной вариант для любого телефона.
        assertEquals("porcia-2.8.apk", AppUpdates.pickApk(listOf("porcia-2.8-arm64-v8a.apk", "porcia-2.8.apk"), listOf("armeabi-v7a")))
        val two = """[{"name":"porcia-2.8-arm64-v8a.apk","size":2,"browser_download_url":"https://x/64.apk"},""" +
            """{"name":"porcia-2.8-armeabi-v7a.apk","size":1,"browser_download_url":"https://x/32.apk"}]"""
        assertEquals("https://x/32.apk", AppUpdates.parseRelease(release(assets = two), listOf("armeabi-v7a", "armeabi"))!!.apkUrl)
        assertEquals(2L, AppUpdates.parseRelease(release(assets = two), listOf("arm64-v8a"))!!.apkSize)
    }

    @Test
    fun versions() {
        assertEquals("2.7", AppUpdates.versionOf("v2.7"))
        assertEquals("2.7.1", AppUpdates.versionOf("Порция-2.7.1"))
        assertTrue(AppUpdates.isNewer("2.10", "2.9"))
        assertTrue(AppUpdates.isNewer("2.7.1", "2.7"))
        assertFalse(AppUpdates.isNewer("2.7.0", "2.7"))
        assertFalse(AppUpdates.isNewer("2.6", "2.7"))
        assertTrue(AppUpdates.isNewer("3", "2.99"))
    }

    @Test
    fun noteBlocks() {
        val blocks = AppUpdates.noteBlocks("## Новое\n\n- Рецепты\n* **Кладовая**\nИ ещё мелочи.")
        assertEquals(
            listOf(NoteBlock.Heading("Новое"), NoteBlock.Bullet("Рецепты"), NoteBlock.Bullet("Кладовая"), NoteBlock.Text("И ещё мелочи.")),
            blocks,
        )
    }

    @Test
    fun sha256OfFile() {
        val f = File.createTempFile("porcia", ".bin")
        f.writeText("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", AppUpdates.sha256(f))
        f.delete()
    }
}
