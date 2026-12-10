package app.porcia.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import app.porcia.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface UpdateState {
    /** Ещё не проверяли (или автопроверка выключена). */
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAt: Long) : UpdateState
    data class Available(val info: ReleaseInfo) : UpdateState
    data class Downloading(val info: ReleaseInfo, val bytes: Long, val total: Long) : UpdateState
    data class Verifying(val info: ReleaseInfo) : UpdateState
    /** Скачано и проверено; [note] — почему ещё не установлено (например, установку отменили). */
    data class Ready(val info: ReleaseInfo, val file: File, val note: String? = null) : UpdateState
    data class Installing(val info: ReleaseInfo) : UpdateState
    data class Failed(val info: ReleaseInfo?, val message: String) : UpdateState
}

/** Новая сборка — та же «Порция», новее установленной и подписана тем же ключом. */
fun interface ApkVerifier {
    /** null — всё в порядке, иначе понятная причина отказа. */
    fun problem(file: File): String?
}

/**
 * Обновление из релизов GitHub: узнать о новой версии, скачать APK (с докачкой после обрыва),
 * проверить его и отдать системе на установку.
 *
 * Проверок три, и любая из них останавливает установку: размер и SHA-256 файла совпадают с тем,
 * что опубликовано в релизе; внутри — пакет «Порции» новее установленного; он подписан тем же
 * сертификатом, что и установленное приложение. Последнюю проверку повторяет и сама Android:
 * обновление с другой подписью она не поставит.
 */
class UpdateManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val http: OkHttpClient = defaultClient(),
    private val dir: File = File(context.cacheDir, "updates"),
    private val verifier: ApkVerifier = SignatureVerifier(context),
    /** Архитектуры телефона, от лучшей к запасной: по ним выбирается APK из релиза. */
    private val abis: List<String> = Build.SUPPORTED_ABIS.toList(),
) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private val installedInfo: PackageInfo? = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    val installedVersion: String = installedInfo?.versionName ?: "0"
    private val installedCode: Long = installedInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _auto = MutableStateFlow(prefs.getBoolean(KEY_AUTO, true))

    /** Раз в день самому узнавать о новой версии (это один короткий запрос к GitHub). */
    val autoCheck: StateFlow<Boolean> = _auto.asStateFlow()

    private val _confirm = MutableStateFlow<Intent?>(null)

    /** Системное окно «Обновить приложение?» — открывает его экран, который сейчас на виду. */
    val confirm: StateFlow<Intent?> = _confirm.asStateFlow()

    private var job: Job? = null

    init {
        // Уже знаем о новой версии с прошлой проверки — точка на профиле видна и без сети.
        prefs.getString(KEY_RELEASE, null)?.let { AppUpdates.parseRelease(it, abis) }?.let { info ->
            if (AppUpdates.isNewer(info.version, installedVersion)) _state.value = UpdateState.Available(info)
        }
        // Скачанные установщики старых версий больше не нужны.
        dir.listFiles()?.forEach { f ->
            val v = AppUpdates.versionOf(f.name.removePrefix("porcia-"))
            if (v == null || !AppUpdates.isNewer(v, installedVersion)) f.delete()
        }
    }

    /** Есть что показать точкой на кнопке профиля. */
    val hasNews: Boolean
        get() = when (_state.value) {
            is UpdateState.Available, is UpdateState.Downloading, is UpdateState.Verifying, is UpdateState.Ready -> true
            else -> false
        }

    fun setAutoCheck(on: Boolean) {
        _auto.value = on
        prefs.edit().putBoolean(KEY_AUTO, on).apply()
    }

    /** При запуске: не чаще раза в [AUTO_EVERY_MS], тихо, без сообщений об ошибках. */
    fun maybeAutoCheck(now: Long = System.currentTimeMillis()) {
        if (!_auto.value || Build.FINGERPRINT == "robolectric") return
        if (now - prefs.getLong(KEY_CHECKED, 0L) < AUTO_EVERY_MS) return
        if (_state.value !is UpdateState.Idle && _state.value !is UpdateState.Available) return
        scope.launch { check(manual = false) }
    }

    suspend fun check(manual: Boolean = true) {
        val before = _state.value
        if (before is UpdateState.Checking || before is UpdateState.Downloading || before is UpdateState.Installing) return
        if (manual) _state.value = UpdateState.Checking
        val result = runCatching { fetchLatest() }
        val now = System.currentTimeMillis()
        result.onSuccess { info ->
            prefs.edit().putLong(KEY_CHECKED, now).putString(KEY_RELEASE, info?.second).apply()
            val release = info?.first
            _state.value = when {
                release == null || !AppUpdates.isNewer(release.version, installedVersion) -> UpdateState.UpToDate(now)
                before is UpdateState.Ready && before.info.version == release.version -> before
                else -> UpdateState.Available(release)
            }
        }.onFailure { e ->
            if (manual) {
                _state.value = UpdateState.Failed(null, friendly(e, "Не получилось связаться с GitHub. Проверьте интернет и попробуйте ещё раз."))
            } else if (before is UpdateState.Checking) {
                _state.value = UpdateState.Idle
            }
        }
    }

    /** Скачать и проверить. Идёт в фоне приложения: можно закрыть окно и вернуться. */
    fun download() {
        val info = when (val s = _state.value) {
            is UpdateState.Available -> s.info
            is UpdateState.Failed -> s.info ?: return
            else -> return
        }
        job?.cancel()
        // Сразу, а не из фона: кнопка в ту же секунду превращается в полосу загрузки.
        _state.value = UpdateState.Downloading(info, 0, info.apkSize)
        job = scope.launch {
            val file = runCatching { fetchApk(info) }.getOrElse { e ->
                if (e is kotlinx.coroutines.CancellationException) {
                    _state.value = UpdateState.Available(info)
                    throw e
                }
                _state.value = UpdateState.Failed(info, friendly(e, "Загрузка прервалась. Нажмите «Повторить» — продолжим с того же места."))
                return@launch
            }
            _state.value = UpdateState.Verifying(info)
            val problem = withContext(Dispatchers.IO) { verifier.problem(file) }
            if (problem != null) {
                file.delete()
                _state.value = UpdateState.Failed(info, problem)
                return@launch
            }
            _state.value = UpdateState.Ready(info, file)
        }
    }

    fun cancelDownload() {
        job?.cancel()
        job = null
    }

    /** Разрешено ли «Порции» ставить приложения (Android спрашивает это один раз). */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Отдать проверенный файл установщику Android. Он спросит подтверждение и перезапустит приложение. */
    fun install() {
        val ready = _state.value as? UpdateState.Ready ?: return
        scope.launch(Dispatchers.IO) {
            _state.value = UpdateState.Installing(ready.info)
            runCatching { commit(ready.file) }.onFailure { e ->
                _state.value = ready.copy(note = friendly(e, "Не удалось начать установку."))
            }
        }
    }

    /** Ответ установщика: попросить подтверждение, сообщить об отказе или ошибке. */
    internal fun onInstallStatus(status: Int, message: String?, confirm: Intent?) {
        val ready = (_state.value as? UpdateState.Installing)?.info
            ?: (_state.value as? UpdateState.Ready)?.info
        val file = ready?.let { File(dir, fileName(it)) }
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> _confirm.value = confirm
            PackageInstaller.STATUS_SUCCESS -> Unit // приложение сейчас перезапустится
            else -> {
                val note = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Установку отменили. Можно поставить позже — файл уже скачан."
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "Не хватает места на телефоне для установки."
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "Android не принял обновление: подпись или версия не подходят. Скачайте его со страницы релизов."
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Установка заблокирована настройками телефона."
                    else -> "Установка не удалась" + (message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ".")
                }
                _state.value = if (ready != null && file != null && file.exists()) {
                    UpdateState.Ready(ready, file, note)
                } else {
                    UpdateState.Failed(ready, note)
                }
            }
        }
    }

    fun confirmShown() {
        _confirm.value = null
    }

    // --- «Что нового» после обновления ---

    /** Первая встреча с этой версией после обновления (а не после первой установки). */
    fun whatsNewPending(): Boolean {
        val seen = prefs.getLong(KEY_SEEN, -1L)
        if (seen >= 0) return seen < installedCode
        val info = installedInfo ?: return false
        val updated = info.lastUpdateTime > info.firstInstallTime
        if (!updated) whatsNewSeen()
        return updated
    }

    fun whatsNewSeen() {
        prefs.edit().putLong(KEY_SEEN, installedCode).apply()
    }

    /** Для снимков экрана и проверок: поставить состояние напрямую. */
    internal fun show(state: UpdateState) {
        _state.value = state
    }

    // --- сеть ---

    private suspend fun fetchLatest(): Pair<ReleaseInfo, String>? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(UpdateSource.LATEST)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Porcia-Android")
            .build()
        http.newCall(request).execute().use { r ->
            // Релизов ещё нет — значит, обновляться не на что.
            if (r.code == 404) return@withContext null
            if (r.code == 403 || r.code == 429) throw IOException("GitHub просит подождать: слишком много проверок. Попробуйте через час.")
            if (!r.isSuccessful) throw IOException("GitHub ответил ${r.code}.")
            val body = r.body.string()
            AppUpdates.parseRelease(body, abis)?.let { it to body }
        }
    }

    private fun fileName(info: ReleaseInfo) = "porcia-${info.version}.apk"

    private suspend fun fetchApk(info: ReleaseInfo): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val target = File(dir, fileName(info))
        val part = File(dir, fileName(info) + ".part")
        dir.listFiles()?.filter { it != target && it != part }?.forEach { it.delete() }
        if (target.exists() && matches(target, info)) return@withContext target
        target.delete()
        var from = part.length()
        if (info.apkSize in 1 until from) {
            part.delete()
            from = 0
        }
        if (info.apkSize <= 0 || from < info.apkSize) {
            val request = Request.Builder()
                .url(info.apkUrl)
                .header("User-Agent", "Porcia-Android")
                .apply { if (from > 0) header("Range", "bytes=$from-") }
                .build()
            http.newCall(request).execute().use { r ->
                if (r.code != 416) {
                    if (!r.isSuccessful) throw IOException("GitHub ответил ${r.code}.")
                    // Сервер не умеет докачку — начинаем файл заново.
                    val append = r.code == 206 && from > 0
                    if (!append) from = 0
                    val total = info.apkSize.takeIf { it > 0 } ?: (from + r.body.contentLength()).coerceAtLeast(0)
                    FileOutputStream(part, append).use { out ->
                        r.body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            var done = from
                            var shown = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (done - shown >= 128 * 1024 || done == total) {
                                    shown = done
                                    _state.value = UpdateState.Downloading(info, done, total)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (info.apkSize > 0 && part.length() != info.apkSize) {
            throw IOException("Файл скачался не целиком. Нажмите «Повторить» — продолжим с того же места.")
        }
        if (info.sha256 != null && AppUpdates.sha256(part) != info.sha256) {
            part.delete()
            throw IntegrityException("Контрольная сумма не сошлась: файл повреждён в дороге. Скачаем его заново.")
        }
        if (!part.renameTo(target)) throw IOException("Не удалось сохранить файл обновления.")
        target
    }

    private fun matches(file: File, info: ReleaseInfo): Boolean =
        (info.apkSize <= 0 || file.length() == info.apkSize) && (info.sha256 == null || AppUpdates.sha256(file) == info.sha256)

    private fun commit(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= 34) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("porcia.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out, 64 * 1024) }
                    session.fsync(out)
                }
                val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(UpdateInstallReceiver.ACTION)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(context, id, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun friendly(e: Throwable, fallback: String): String = when (e) {
        is IntegrityException -> e.message ?: fallback
        is IOException -> e.message?.takeIf { it.any { c -> c in 'а'..'я' } } ?: fallback
        else -> fallback
    }

    class IntegrityException(message: String) : IOException(message)

    companion object {
        private const val KEY_AUTO = "auto"
        private const val KEY_CHECKED = "checked_at"
        private const val KEY_RELEASE = "release"
        private const val KEY_SEEN = "seen_code"
        const val AUTO_EVERY_MS = 20L * 60 * 60 * 1000
        const val MB = 1024L * 1024

        private fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

/** Проверка внутри APK: тот же пакет, версия новее, тот же сертификат подписи. */
class SignatureVerifier(private val context: Context) : ApkVerifier {
    override fun problem(file: File): String? {
        val pm = context.packageManager
        val archive = archiveInfo(pm, file, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return "Скачанный файл не открывается как приложение. Попробуйте скачать заново."
        if (archive.packageName != context.packageName) return "В файле другое приложение — ставить его не будем."
        val installed = runCatching { pm.getPackageInfo(context.packageName, 0) }.getOrNull()
        if (installed != null && PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
            return "В файле та же или более старая версия — обновлять нечем."
        }
        @Suppress("DEPRECATION")
        val signers = archive.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() }
            ?: archiveInfo(pm, file, PackageManager.GET_SIGNATURES)?.signatures
        if (signers.isNullOrEmpty()) return "У файла нет подписи — ставить его небезопасно."
        val same = signers.all { pm.hasSigningCertificate(context.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }
        return if (same) null else "Файл подписан другим ключом — это не наша сборка. Ставить его не будем."
    }

    private fun archiveInfo(pm: PackageManager, file: File, flags: Int): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(file.path, flags)
        }
    }.getOrNull()
}

/** Сюда установщик Android сообщает, как идёт установка. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        context.container.updates.onInstallStatus(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), confirm)
    }

    companion object {
        const val ACTION = "app.porcia.UPDATE_INSTALL_STATUS"
    }
}
