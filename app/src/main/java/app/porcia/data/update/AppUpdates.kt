package app.porcia.data.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest

/**
 * Новая версия со страницы релизов: что нового, откуда качать APK и какой у него SHA-256.
 * [sha256] — из поля `digest`, которое GitHub считает сам при загрузке файла, или из строки
 * «SHA-256: …» в описании релиза.
 */
data class ReleaseInfo(
    val version: String,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val sha256: String?,
    val pageUrl: String?,
)

object UpdateSource {
    /** Тот же открытый репозиторий, откуда приложение качает модель распознавания. */
    const val REPO = "Ilya77-art/tg"
    const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    const val PAGE = "https://github.com/$REPO/releases"
}

object AppUpdates {

    private val json = Json { ignoreUnknownKeys = true }
    private val SHA_IN_TEXT = Regex("""(?i)sha-?256[^0-9a-f]{1,8}([0-9a-f]{64})""")

    /** Архитектуры, под которые собираются отдельные APK (имя файла содержит одну из них). */
    private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    private fun abiRx(abi: String) = Regex("(?<![a-z0-9_])" + Regex.escape(abi) + "(?![a-z0-9_])", RegexOption.IGNORE_CASE)

    /**
     * Какой APK из релиза ставить на этот телефон: сборку под первую подходящую архитектуру из [abis]
     * (Build.SUPPORTED_ABIS — от лучшей к запасной), иначе общую без архитектуры в имени.
     * 64-битная сборка на 32-битный телефон не встанет — такой файл не предлагаем.
     */
    fun pickApk(names: List<String>, abis: List<String>): String? {
        val apks = names.filter { it.endsWith(".apk", ignoreCase = true) }
        if (abis.isEmpty()) return apks.firstOrNull()
        for (abi in abis) apks.firstOrNull { abiRx(abi).containsMatchIn(it) }?.let { return it }
        return apks.firstOrNull { n -> KNOWN_ABIS.none { abiRx(it).containsMatchIn(n) } }
    }

    /** Ответ `releases/latest`. Черновик, предварительная версия или релиз без подходящего APK — не обновление. */
    fun parseRelease(body: String, abis: List<String> = emptyList()): ReleaseInfo? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        if (root.bool("draft") == true || root.bool("prerelease") == true) return null
        val tag = root.str("tag_name") ?: return null
        val version = versionOf(tag) ?: return null
        val assets = (root["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val chosen = pickApk(assets.mapNotNull { it.str("name") }, abis) ?: return null
        val apk = assets.first { it.str("name") == chosen }
        val url = apk.str("browser_download_url")?.takeIf { it.startsWith("https://") } ?: return null
        val notes = root.str("body").orEmpty().replace("\r\n", "\n").trim()
        val digest = apk.str("digest")?.lowercase()?.removePrefix("sha256:")?.takeIf { it.isSha256() }
        return ReleaseInfo(
            version = version,
            title = root.str("name")?.takeIf { it.isNotBlank() } ?: "Порция $version",
            notes = stripChecksums(notes),
            apkUrl = url,
            apkName = apk.str("name")!!,
            apkSize = apk["size"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L,
            sha256 = digest ?: SHA_IN_TEXT.find(notes)?.groupValues?.get(1)?.lowercase(),
            pageUrl = root.str("html_url"),
        )
    }

    /** «v2.7», «2.7.1», «Порция-2.8» → «2.7», «2.7.1», «2.8». */
    fun versionOf(tag: String): String? = Regex("""\d+(\.\d+)*""").find(tag)?.value

    /** Сравнение по числам: 2.10 новее 2.9, 2.7 и 2.7.0 — одно и то же. */
    fun compareVersions(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    fun isNewer(release: String, installed: String): Boolean = compareVersions(release, installed) > 0

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Описание релиза для людей: заголовки «## », пункты «- » или «* », остальное — абзацы.
     * Строку с контрольной суммой не показываем — она для проверки, а не для чтения.
     */
    fun noteBlocks(notes: String): List<NoteBlock> = notes.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { line ->
            when {
                line.startsWith("#") -> NoteBlock.Heading(line.trimStart('#').trim())
                line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> NoteBlock.Bullet(line.drop(2).trim().unbold())
                else -> NoteBlock.Text(line.unbold())
            }
        }

    private fun stripChecksums(notes: String): String =
        notes.lines().filterNot { SHA_IN_TEXT.containsMatchIn(it) }.joinToString("\n").trim()

    private fun String.unbold() = replace("**", "").replace("__", "")
    private fun String.isSha256() = length == 64 && all { it in '0'..'9' || it in 'a'..'f' }
    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
}

sealed interface NoteBlock {
    data class Heading(val text: String) : NoteBlock
    data class Bullet(val text: String) : NoteBlock
    data class Text(val text: String) : NoteBlock
}
