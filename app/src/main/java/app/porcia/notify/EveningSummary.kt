package app.porcia.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.porcia.MainActivity
import app.porcia.R
import app.porcia.container
import app.porcia.data.dayNutrients
import app.porcia.data.dayReview
import app.porcia.data.insights
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.advice.AdvicePlace
import app.porcia.ui.diaryToday
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Итог дня уведомлением в 21:00 — только если человек сам включил и в дневнике за сегодня что-то есть.
 * Пустой день не напоминаем: уведомление должно быть полезным, а не навязчивым.
 */
object EveningSummary {
    val AT: LocalTime = LocalTime.of(21, 0)
    private const val WORK = "evening_summary"
    private const val CHANNEL = "day_summary"
    private const val NOTIFICATION_ID = 2100

    /** Через сколько наступит ближайшие 21:00. */
    fun delayUntilNext(now: LocalDateTime = LocalDateTime.now()): Duration {
        var next = now.toLocalDate().atTime(AT)
        if (!next.isAfter(now.plusMinutes(1))) next = next.plusDays(1)
        return Duration.between(now, next)
    }

    /** [fresh] — заново (после включения); иначе только если ещё не запланировано. */
    fun schedule(context: Context, fresh: Boolean) {
        val request = OneTimeWorkRequestBuilder<EveningSummaryWorker>()
            .setInitialDelay(delayUntilNext().toMillis(), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK,
            if (fresh) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /** Следующий раз — завтра в то же время; ставится в очередь после текущего. */
    internal fun scheduleNext(context: Context) {
        val request = OneTimeWorkRequestBuilder<EveningSummaryWorker>()
            .setInitialDelay(delayUntilNext().toMillis(), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Собрать итог за сегодня и показать. Ничего не записано — ничего не показываем. */
    suspend fun post(context: Context) {
        if (!canPost(context)) return
        val c = context.container
        val today = diaryToday()
        val entries = c.diary.entries(today).first().filter { it.epochDay == today.toEpochDay() }
        if (entries.isEmpty()) return
        val profile = c.userProfile.first() ?: return
        val plan = NutritionCalculator.plan(profile)
        val weekly = c.insights().first()?.report?.at(AdvicePlace.DIARY).orEmpty()
        val review = dayReview(entries, plan, dayNutrients(entries, profile, plan), weekly, isToday = true) ?: return

        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Итог дня", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Вечером: как прошёл день и что сделать завтра"
                },
            )
        }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val tip = review.tips.firstOrNull()
        val body = buildString {
            append(review.detail)
            tip?.let { append("\n\n").append(it.title).append(". ").append(it.text) }
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_plate)
            .setContentTitle("Итог дня · ${review.headline}")
            .setContentText(tip?.title ?: review.detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }
}

class EveningSummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        if (!c.profileStore.eveningSummary.first()) return Result.success()
        runCatching { EveningSummary.post(applicationContext) }
        EveningSummary.scheduleNext(applicationContext)
        return Result.success()
    }
}

/**
 * Включить итог в 21:00. На Android 13+ сначала спрашиваем разрешение на уведомления — прямо в
 * момент, когда человек нажал «Присылать», чтобы было понятно, зачем оно.
 */
@Composable
fun rememberEnableEveningSummary(): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enable = remember(context) {
        {
            scope.launch {
                context.container.profileStore.setEveningSummary(true)
                runCatching { EveningSummary.schedule(context, fresh = true) }
                val day = if (LocalTime.now().isBefore(EveningSummary.AT)) "сегодня" else "завтра"
                Toast.makeText(context, "Итог дня придёт $day в 21:00", Toast.LENGTH_SHORT).show()
            }
            Unit
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            enable()
        } else {
            Toast.makeText(context, "Без разрешения на уведомления итог прийти не сможет", Toast.LENGTH_LONG).show()
        }
    }
    return remember(context) {
        {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                enable()
            }
        }
    }
}

/** Выключить: больше не присылать и снять запланированное. */
suspend fun disableEveningSummary(context: Context) {
    context.container.profileStore.setEveningSummary(false)
    runCatching { EveningSummary.cancel(context) }
}
