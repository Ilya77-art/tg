package app.porcia.data

import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.db.WeightEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DataExportTest {
    private val day = LocalDate.of(2026, 12, 6).toEpochDay()

    @Test
    fun diaryUsesSemicolonsAndDecimalComma() {
        val csv = DataExport.diaryCsv(
            listOf(
                FoodEntryEntity(
                    epochDay = day, meal = Meal.BREAKFAST, name = "Овсянка", grams = 250.0, kcal = 212.4,
                    protein = 7.46, fat = 4.0, carbs = 36.25, source = FoodSource.PHOTO,
                ),
            ),
        )
        val lines = csv.trimEnd().split("\r\n")
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("Дата;Приём пищи;Продукт;Граммы;Ккал"))
        assertEquals("2026-12-06;Завтрак;Овсянка;250;212;7,5;4,0;36,3;по фото;", lines[1])
    }

    @Test
    fun cellsWithSeparatorsAreQuoted() {
        assertEquals("\"Суп; домашний\"", DataExport.cell("Суп; домашний"))
        assertEquals("\"Сырок \"\"Б.Ю.\"\"\"", DataExport.cell("Сырок \"Б.Ю.\""))
        assertEquals("Гречка", DataExport.cell("Гречка"))
    }

    @Test
    fun weightsAndMeasurements() {
        assertEquals("Дата;Вес, кг\r\n2026-12-06;82,4\r\n", DataExport.weightsCsv(listOf(WeightEntity(day, 82.4))))
        val m = DataExport.measurementsCsv(
            listOf(
                BodyMeasurementEntity(
                    epochDay = day, weightKg = 82.4, neckCm = 39.0, waistCm = 91.5, hipCm = null,
                    navyPercent = 22.1, bmiPercent = 24.0, photoPercent = null, finalPercent = 22.6,
                    photoPath = null, comment = "утром",
                ),
            ),
        )
        assertEquals("2026-12-06;82,4;39,0;91,5;;22,6;22,1;24,0;;утром", m.trimEnd().split("\r\n")[1])
    }
}
