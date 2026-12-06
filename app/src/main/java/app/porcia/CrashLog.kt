package app.porcia

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.time.Instant

/**
 * Отчёт о последнем падении. Хранится только на телефоне и никуда не отправляется сам:
 * при следующем запуске приложение предлагает поделиться им — например, отправить разработчику.
 *
 * Ошибки в Kotlin/Java ловит обработчик ниже. Падения в нативном коде (библиотеки камеры и
 * распознавания) и зависания до него не доходят — о них Android 11+ сообщает сам, через
 * причины завершения процесса.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    private const val PREFS = "crash_log"
    private const val SEEN_EXIT = "seen_exit_timestamp"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                File(app.filesDir, FILE).writeText(header(app) + "Поток: ${thread.name}\n\n" + e.stackTraceToString())
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Текст отчёта, если в прошлый раз приложение упало; null — всё было в порядке. */
    fun pending(context: Context): String? {
        val file = File(context.filesDir, FILE)
        if (file.exists()) return runCatching { file.readText() }.getOrNull()
        return lastSystemExit(context)?.second
    }

    /** Отчёт показан: больше о нём не напоминаем. */
    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
        lastSystemExit(context)?.let { (info, _) ->
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(SEEN_EXIT, info.timestamp)
                .apply()
        }
    }

    /** Нативное падение или зависание после установки этой версии, о котором ещё не напоминали. */
    private fun lastSystemExit(context: Context): Pair<ApplicationExitInfo, String>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return null
            val kind = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "падение в нативном коде"
                ApplicationExitInfo.REASON_ANR -> "приложение не отвечало (ANR)"
                else -> return null
            }
            val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val seen = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(SEEN_EXIT, 0)
            if (info.timestamp <= maxOf(installed, seen)) return null
            val trace = if (info.reason == ApplicationExitInfo.REASON_ANR) {
                runCatching { info.traceInputStream?.bufferedReader()?.use { it.readText().take(20_000) } }.getOrNull()
            } else {
                null
            }
            info to buildString {
                append(header(context))
                append("Причина: ").append(kind).append('\n')
                append("Когда: ").append(Instant.ofEpochMilli(info.timestamp)).append('\n')
                info.description?.let { append("Описание: ").append(it).append('\n') }
                trace?.let { append('\n').append(it) }
            }
        }.getOrNull()
    }

    private fun header(context: Context): String {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        return "Порция $version\n" +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, " +
            "${Build.SUPPORTED_ABIS.firstOrNull()}\n"
    }
}
