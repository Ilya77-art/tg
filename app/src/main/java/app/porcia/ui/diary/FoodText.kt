package app.porcia.ui.diary

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassifier
import app.porcia.AppContainer
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.VoiceMeal
import app.porcia.ui.diaryToday
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Разобрать текст о еде — сказанный вслух или скопированный («гречка 200 г, курица 150 г»): блюда и
 * количество — сначала среди своего, что записывали за два месяца (частое — раньше), потом во всём справочнике.
 */
internal suspend fun AppContainer.understandFood(text: String): VoiceMeal.Result = withContext(Dispatchers.Default) {
    val catalog = fullCatalog()
    val history = diary.entriesBetween(diaryToday().minusDays(60), diaryToday()).first()
    val mine = history.asSequence()
        .filter { it.grams > 0 && it.kcal > 0 && it.name.isNotBlank() && it.source != FoodSource.PHOTO }
        .groupBy { it.name.trim().lowercase() }
        .values
        .sortedByDescending { it.size }
        .map { l ->
            val e = l.maxBy { it.createdAt }
            val k = 100 / e.grams
            VoiceMeal.Food(
                name = e.name.trim(), kcal100 = e.kcal * k, protein100 = e.protein * k, fat100 = e.fat * k, carbs100 = e.carbs * k,
                portionGrams = e.grams, micros100 = Nutrients.decode(e.micros).scaled(k).encode().orEmpty(), barcode = e.barcode,
                spread = e.spread,
            )
        }
        .toList()
    VoiceMeal.understand(text, catalog, mine)
}

/** Записать выбранное из разобранного текста; вернёт номера строк для «Отменить». */
internal suspend fun AppContainer.logFoods(picks: List<Pair<VoiceMeal.Food, Double>>, day: LocalDate, meal: Meal): Set<Long> {
    val now = System.currentTimeMillis()
    val entries = picks.mapIndexed { i, (f, g) ->
        FoodEntryEntity(
            epochDay = day.toEpochDay(),
            meal = meal,
            name = f.name,
            grams = g,
            kcal = f.kcal100 * g / 100,
            protein = f.protein100 * g / 100,
            fat = f.fat100 * g / 100,
            carbs = f.carbs100 * g / 100,
            source = if (f.barcode != null) FoodSource.BARCODE else FoodSource.MANUAL,
            barcode = f.barcode,
            micros = f.micros100.takeIf { it.isNotBlank() }?.let { Nutrients.decode(it).scaled(g / 100).encode() },
            createdAt = now + i,
            spread = f.spread,
        )
    }
    return diary.log(entries)
}

/** Похоже на список еды, а не на одно название: «гречка 200 г, курица 150 г», «два яйца и кофе». */
internal fun looksLikeFoodList(text: String): Boolean {
    val t = text.trim()
    if (t.length < 5 || t.length > 400) return false
    return VoiceMeal.parse(t).items.size >= 2
}

/**
 * Скопировали недавно обычный текст — можно предложить «Вставить из буфера». Сам текст не читаем:
 * система показала бы «Приложение прочитало буфер обмена»; читаем только по нажатию. Пароли
 * (отмеченные как секретные), ссылки, адреса и телефоны не предлагаем.
 */
internal fun clipboardOffer(context: Context, maxAgeMs: Long = 10 * 60_000L): Boolean {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return false
    if (!cm.hasPrimaryClip()) return false
    val d = cm.primaryClipDescription ?: return false
    if (!d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && !d.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)) return false
    if (Build.VERSION.SDK_INT >= 33 && d.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return false
    // Метка — время копирования (как System.currentTimeMillis); неправдоподобную (раньше 2020 года) не учитываем.
    val age = System.currentTimeMillis() - d.timestamp
    if (d.timestamp > 1_577_836_800_000L && age > maxAgeMs) return false
    if (Build.VERSION.SDK_INT >= 31 && d.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE) {
        val other = listOf(TextClassifier.TYPE_URL, TextClassifier.TYPE_EMAIL, TextClassifier.TYPE_PHONE, TextClassifier.TYPE_ADDRESS)
        if (other.any { d.getConfidenceScore(it) > 0.8f }) return false
    }
    return true
}

/** Текст из буфера — по нажатию «Вставить». */
internal fun clipboardText(context: Context): String? {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}
