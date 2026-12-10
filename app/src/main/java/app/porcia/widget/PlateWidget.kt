package app.porcia.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import app.porcia.MainActivity
import app.porcia.QuickAction
import app.porcia.R
import app.porcia.container
import app.porcia.data.db.FoodEntryEntity
import app.porcia.domain.NutritionCalculator
import app.porcia.domain.NutritionPlan
import app.porcia.ui.DAY_START_HOUR
import app.porcia.ui.diaryToday
import app.porcia.ui.fmtInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/** Что показывает виджет: съедено за сегодня и норма. [plan] = null — анкета не заполнена. */
data class WidgetDay(
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val plan: NutritionPlan?,
) {
    val remaining: Int get() = (plan?.targetKcal ?: 0) - kcal.roundToInt()

    companion object {
        fun of(entries: List<FoodEntryEntity>, plan: NutritionPlan?) = WidgetDay(
            kcal = entries.sumOf { it.kcal },
            protein = entries.sumOf { it.protein },
            fat = entries.sumOf { it.fat },
            carbs = entries.sumOf { it.carbs },
            plan = plan,
        )
    }
}

/** Подписи виджета: «Осталось 1 240 / ккал из 1 900» или «Сверх нормы +120». */
data class WidgetText(val label: String, val value: String, val of: String, val macros: String, val spoken: String)

fun widgetText(day: WidgetDay): WidgetText {
    val plan = day.plan ?: return WidgetText(
        "Порция", "—", "Заполните анкету", "", "Порция: заполните анкету, чтобы видеть норму",
    )
    val over = day.remaining < 0
    val value = if (over) "+" + fmtInt(abs(day.remaining)) else fmtInt(day.remaining)
    val label = if (over) "Сверх нормы" else "Осталось"
    val macros = "Б ${fmtInt(day.protein)} · Ж ${fmtInt(day.fat)} · У ${fmtInt(day.carbs)} г"
    val spoken = "$label ${fmtInt(abs(day.remaining))} ккал из ${fmtInt(plan.targetKcal)}. " +
        "Белки ${fmtInt(day.protein)} из ${plan.proteinG} г, жиры ${fmtInt(day.fat)} из ${plan.fatG} г, " +
        "углеводы ${fmtInt(day.carbs)} из ${plan.carbsG} г"
    return WidgetText(label, value, "ккал из ${fmtInt(plan.targetKcal)}", macros, spoken)
}

/**
 * «Тарелка дня» на главном экране: те же кольца, что в дневнике, и сколько осталось на сегодня.
 * Широкий вариант — четыре кольца, БЖУ и кнопка «сфотографировать еду»; маленький — кольцо калорий.
 */
class PlateWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshAsync(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        refreshAsync(context)

    private fun refreshAsync(context: Context) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                refresh(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Перерисовать все поставленные виджеты. Если их нет — ничего не делает. */
        suspend fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, PlateWidget::class.java))
            if (ids.isEmpty()) return
            val c = context.container
            val entries = c.diary.entries(diaryToday()).first()
            val plan = c.userProfile.first()?.let { NutritionCalculator.plan(it) }
            val day = WidgetDay.of(entries, plan)
            ids.forEach { id ->
                runCatching { manager.updateAppWidget(id, views(context, day, manager.getAppWidgetOptions(id))) }
            }
        }

        /**
         * Пока приложение запущено: виджет меняется сразу, как только что-то записали, изменили
         * норму или начался новый день дневника (в 04:00).
         */
        @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
        suspend fun follow(context: Context) {
            val c = context.container
            val days = flow {
                while (true) {
                    val now = LocalDateTime.now()
                    val day = diaryToday(now)
                    emit(day)
                    delay(Duration.between(now, day.plusDays(1).atTime(DAY_START_HOUR, 0)).toMillis() + 1_000)
                }
            }
            days.flatMapLatest { d -> combine(c.diary.entries(d), c.userProfile) { _, _ -> d } }
                .debounce(400)
                .collect { runCatching { refresh(context) } }
        }

        private fun views(context: Context, day: WidgetDay, options: Bundle?): RemoteViews {
            val wide = build(context, day, R.layout.widget_plate_wide, wide = true)
            val small = build(context, day, R.layout.widget_plate_small, wide = false)
            if (Build.VERSION.SDK_INT >= 31) {
                return RemoteViews(mapOf(SizeF(110f, 110f) to small, SizeF(220f, 110f) to wide))
            }
            val width = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 250
            return if (width >= 220) wide else small
        }

        internal fun build(context: Context, day: WidgetDay, wide: Boolean): RemoteViews =
            build(context, day, if (wide) R.layout.widget_plate_wide else R.layout.widget_plate_small, wide)

        private fun build(context: Context, day: WidgetDay, layout: Int, wide: Boolean): RemoteViews {
            val v = RemoteViews(context.packageName, layout)
            val text = widgetText(day)
            v.setTextViewText(R.id.kcal, text.value)
            if (wide) {
                v.setTextViewText(R.id.label, text.label)
                v.setTextViewText(R.id.of, text.of)
                v.setTextViewText(R.id.macros, text.macros)
            } else {
                v.setTextViewText(R.id.label, if (day.plan == null) "анкета" else text.label.lowercase())
            }
            v.setContentDescription(R.id.text, text.spoken)
            val sizeDp = if (wide) 84f else 120f
            v.setImageViewBitmap(R.id.rings_day, rings(context, day, sizeDp, dark = false, macros = wide))
            v.setImageViewBitmap(R.id.rings_night, rings(context, day, sizeDp, dark = true, macros = wide))

            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            v.setOnClickPendingIntent(android.R.id.background, open)
            // Без анкеты ярлык всё равно не сработает — кнопку не показываем.
            if (wide) v.setViewVisibility(R.id.add, if (day.plan == null) android.view.View.GONE else android.view.View.VISIBLE)
            if (wide && day.plan != null) {
                val photo = PendingIntent.getActivity(
                    context,
                    1,
                    Intent(context, MainActivity::class.java)
                        .setAction(QuickAction.PHOTO.action)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                v.setOnClickPendingIntent(R.id.add, photo)
            }
            return v
        }

        private class Ring(val fraction: Float, val color: Int, val strokeDp: Float)

        /** Кольца картинкой: RemoteViews не умеет рисовать, а Canvas здесь тот же, что у Compose. */
        private fun rings(context: Context, day: WidgetDay, sizeDp: Float, dark: Boolean, macros: Boolean): Bitmap {
            val density = context.resources.displayMetrics.density
            val px = (sizeDp * density).roundToInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val plan = day.plan
            fun f(v: Double, of: Int) = if (of > 0) (v / of).toFloat() else 0f
            val kcal = if (dark) 0xFFE0896A.toInt() else 0xFFA5472B.toInt()
            val list = buildList {
                add(Ring(f(day.kcal, plan?.targetKcal ?: 0), kcal, if (macros) 9f else 8f))
                if (macros) {
                    add(Ring(f(day.protein, plan?.proteinG ?: 0), if (dark) 0xFF5B95CC.toInt() else 0xFF005B8A.toInt(), 6f))
                    add(Ring(f(day.fat, plan?.fatG ?: 0), if (dark) 0xFFC4912D.toInt() else 0xFFB17F0F.toInt(), 6f))
                    add(Ring(f(day.carbs, plan?.carbsG ?: 0), if (dark) 0xFF32AFB5.toInt() else 0xFF299BB7.toInt(), 6f))
                }
            }
            val track = if (dark) 0x26F0E9DF else 0x1A2B2521
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            var inset = 0f
            list.forEach { r ->
                val stroke = r.strokeDp * density
                val half = stroke / 2f
                val rect = RectF(inset + half, inset + half, px - inset - half, px - inset - half)
                paint.strokeWidth = stroke
                paint.color = track
                canvas.drawArc(rect, 0f, 360f, false, paint)
                val sweep = 360f * r.fraction.coerceIn(0f, 1f)
                if (sweep > 0.5f) {
                    paint.color = r.color
                    canvas.drawArc(rect, -90f, sweep, false, paint)
                }
                inset += stroke + 2f * density
            }
            return bitmap
        }
    }
}
