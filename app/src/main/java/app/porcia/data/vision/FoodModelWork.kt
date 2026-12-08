package app.porcia.data.vision

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.porcia.R
import app.porcia.container
import app.porcia.notify.EveningSummary
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Загрузка модели в фоне (WorkManager): переживает закрытие приложения, ждёт сеть, после обрыва
 * продолжает с того же места. По умолчанию — только по Wi-Fi; по мобильной сети — если человек сам попросил.
 */
object FoodModelDownloads {
    private const val WORK = "food_model"
    private const val WIFI_ONLY = "wifi_only"
    private const val PREFS = "food_model"
    private const val AUTO_DONE = "auto_started"

    /** Скачать. [wifiOnly] = false — сразу, по любой сети. */
    fun start(context: Context, wifiOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<FoodModelWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(WIFI_ONLY to wifiOnly))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Один раз после установки: поставить загрузку по Wi-Fi, чтобы к первому фото еды модель уже была.
     * Если человек отменил — больше сами не начинаем.
     */
    fun autoStart(context: Context, store: FoodModelStore) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (store.ready || prefs.getBoolean(AUTO_DONE, false)) return
        prefs.edit().putBoolean(AUTO_DONE, true).apply()
        runCatching { start(context, wifiOnly = true) }
    }

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
    }

    /** Состояние модели для экрана: готова, качается, ждёт сеть или не скачана. */
    fun state(context: Context, store: FoodModelStore): Flow<ModelState> {
        val infos: Flow<List<WorkInfo>> = runCatching { WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK) }
            .getOrElse { flowOf(emptyList()) }
        return combine(infos, store.progress, store.changes) { list, progress, _ ->
            val info = list.firstOrNull { !it.state.isFinished }
            when {
                store.ready -> ModelState.Ready
                info?.state == WorkInfo.State.RUNNING -> ModelState.Downloading(progress ?: store.partialBytes, store.total)
                info != null -> ModelState.Waiting(store.partialBytes, store.total, info.wifiOnly())
                else -> ModelState.Missing(store.partialBytes, store.total)
            }
        }
    }

    private fun WorkInfo.wifiOnly() = constraints.requiredNetworkType == NetworkType.UNMETERED

    internal const val CHANNEL = "downloads"
    internal const val NOTIFICATION_ID = 3100

    internal fun notification(context: Context, bytes: Long, total: Long, cancel: android.app.PendingIntent?): android.app.Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Загрузки", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Загрузка модели распознавания еды"
                },
            )
        }
        val mb = FoodModelStore.MB
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_plate)
            .setContentTitle("Модель распознавания еды")
            .setContentText("${bytes / mb} из ${total / mb} МБ")
            .setProgress(1000, (bytes * 1000 / total.coerceAtLeast(1)).toInt(), bytes == 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .apply { if (cancel != null) addAction(0, "Отменить", cancel) }
            .build()
    }
}

class FoodModelWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private fun info(bytes: Long, total: Long): ForegroundInfo {
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val n = FoodModelDownloads.notification(applicationContext, bytes, total, cancel)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(FoodModelDownloads.NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(FoodModelDownloads.NOTIFICATION_ID, n)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val store = applicationContext.container.foodModel
        return info(store.partialBytes, store.total)
    }

    override suspend fun doWork(): Result {
        val store = applicationContext.container.foodModel
        if (store.ready) return Result.success()
        // Долгая загрузка — с уведомлением. Если система не даёт (запуск из фона на новых Android),
        // качаем без него: при остановке продолжим с того же места.
        val foreground = runCatching { setForeground(info(store.partialBytes, store.total)) }.isSuccess
        var last = 0L
        return try {
            store.download { bytes ->
                val now = SystemClock.elapsedRealtime()
                if (now - last >= 1_000) {
                    last = now
                    setProgress(workDataOf("bytes" to bytes))
                    if (foreground && EveningSummary.canPost(applicationContext)) {
                        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
                        runCatching {
                            NotificationManagerCompat.from(applicationContext).notify(
                                FoodModelDownloads.NOTIFICATION_ID,
                                FoodModelDownloads.notification(applicationContext, bytes, store.total, cancel),
                            )
                        }
                    }
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (runAttemptCount < 30) Result.retry() else Result.failure()
        }
    }
}
