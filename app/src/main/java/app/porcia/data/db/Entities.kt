package app.porcia.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class Meal(val title: String) {
    BREAKFAST("Завтрак"),
    LUNCH("Обед"),
    DINNER("Ужин"),
    SNACK("Перекус"),
}

enum class FoodSource { PHOTO, BARCODE, MANUAL }

@Entity(tableName = "food_entries", indices = [Index("epochDay")])
data class FoodEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val meal: Meal,
    val name: String,
    val grams: Double,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val source: FoodSource,
    val barcode: String? = null,
    val photoPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

enum class ProductSource { OPEN_FOOD_FACTS, USER }

/** Продукт на 100 г. [id] — штрихкод или "custom:…" для своих продуктов без кода. */
@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    val brand: String?,
    val kcal100: Double,
    val protein100: Double,
    val fat100: Double,
    val carbs100: Double,
    val servingGrams: Double?,
    val source: ProductSource,
    val lastUsedAt: Long = System.currentTimeMillis(),
) {
    val barcode: String? get() = id.takeUnless { it.startsWith(CUSTOM_PREFIX) }

    companion object {
        const val CUSTOM_PREFIX = "custom:"
    }
}

@Entity(tableName = "weights")
data class WeightEntity(
    @PrimaryKey val epochDay: Long,
    val weightKg: Double,
)

@Entity(tableName = "body_measurements", indices = [Index("epochDay")])
data class BodyMeasurementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val weightKg: Double,
    val neckCm: Double?,
    val waistCm: Double?,
    val hipCm: Double?,
    val navyPercent: Double?,
    val bmiPercent: Double?,
    val photoPercent: Double?,
    val finalPercent: Double,
    val photoPath: String?,
    val comment: String?,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Сумма за день — для графика калорий. */
data class DayTotal(val epochDay: Long, val kcal: Double)

/** Суммы за день по калориям и БЖУ — для советов и реального расхода. */
data class DayNutrition(
    val epochDay: Long,
    val kcal: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val entries: Int,
)
