package app.porcia.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.porcia.container
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.WeightEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.Locale

/**
 * Выгрузка всех данных в таблицы: дневник, взвешивания, замеры тела. Файлы открываются в Excel
 * и Google Таблицах с русскими настройками: разделитель «;», дробная часть через запятую,
 * кодировка UTF-8 с меткой BOM — иначе Excel покажет кириллицу «кракозябрами».
 * Файлы никуда не уходят сами — человек выбирает, куда их отправить.
 */
object DataExport {
    private const val SEP = ";"
    private const val BOM = "﻿"

    fun diaryCsv(entries: List<FoodEntryEntity>): String = table(
        listOf("Дата", "Приём пищи", "Продукт", "Граммы", "Ккал", "Белки, г", "Жиры, г", "Углеводы, г", "Как добавлено", "Штрихкод"),
        entries.map { e ->
            listOf(
                date(e.epochDay), e.meal.title, e.name, num(e.grams, 0), num(e.kcal, 0),
                num(e.protein), num(e.fat), num(e.carbs), source(e.source), e.barcode.orEmpty(),
            )
        },
    )

    fun weightsCsv(weights: List<WeightEntity>): String = table(
        listOf("Дата", "Вес, кг"),
        weights.map { listOf(date(it.epochDay), num(it.weightKg)) },
    )

    fun measurementsCsv(list: List<BodyMeasurementEntity>): String = table(
        listOf(
            "Дата", "Вес, кг", "Шея, см", "Талия, см", "Бёдра, см",
            "Жир, % (итог)", "Жир по обхватам, %", "Жир по ИМТ, %", "Жир по фото, %", "Комментарий",
        ),
        list.map { m ->
            listOf(
                date(m.epochDay), num(m.weightKg), opt(m.neckCm), opt(m.waistCm), opt(m.hipCm),
                num(m.finalPercent), opt(m.navyPercent), opt(m.bmiPercent), opt(m.photoPercent), m.comment.orEmpty(),
            )
        },
    )

    /** Собрать файлы и открыть «Поделиться». false — выгружать пока нечего. */
    suspend fun share(context: Context): Boolean {
        val uris = withContext(Dispatchers.IO) {
            val c = context.container
            val today = LocalDate.now()
            val dir = File(context.cacheDir, "export").apply {
                deleteRecursively()
                mkdirs()
            }
            val files = buildList {
                c.diary.allEntries().takeIf { it.isNotEmpty() }?.let { add("porcia-dnevnik-$today.csv" to diaryCsv(it)) }
                c.body.weights.first().takeIf { it.isNotEmpty() }?.let { add("porcia-ves-$today.csv" to weightsCsv(it)) }
                c.body.measurements.first().takeIf { it.isNotEmpty() }?.let { add("porcia-zamery-$today.csv" to measurementsCsv(it)) }
            }
            files.map { (name, text) ->
                val f = File(dir, name)
                f.writeText(BOM + text, Charsets.UTF_8)
                FileProvider.getUriForFile(context, "${context.packageName}.files", f)
            }
        }
        if (uris.isEmpty()) return false
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_SUBJECT, "Порция: мои данные")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) {
            send.putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
        }
        // Разрешение на чтение должно дойти через окно выбора до приложения, которое выберут.
        send.clipData = ClipData.newRawUri("", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        context.startActivity(
            Intent.createChooser(send, "Выгрузить данные").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        return true
    }

    private fun table(header: List<String>, rows: List<List<String>>): String = buildString {
        (listOf(header) + rows).forEach { row -> append(row.joinToString(SEP) { cell(it) }).append("\r\n") }
    }

    /** Ячейку с разделителем, кавычкой или переносом берём в кавычки, кавычки внутри удваиваем. */
    internal fun cell(v: String): String =
        if (v.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    private fun date(epochDay: Long) = LocalDate.ofEpochDay(epochDay).toString()

    private fun num(v: Double, digits: Int = 1): String =
        String.format(Locale.ROOT, "%.${digits}f", v).replace('.', ',')

    private fun opt(v: Double?): String = v?.let { num(it) }.orEmpty()

    private fun source(s: FoodSource) = when (s) {
        FoodSource.PHOTO -> "по фото"
        FoodSource.BARCODE -> "по штрихкоду"
        FoodSource.MANUAL -> "вручную"
    }
}
