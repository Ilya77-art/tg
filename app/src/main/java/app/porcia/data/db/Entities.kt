package app.porcia.data.db

import androidx.room.ColumnInfo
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
    /** Витамины, минералы, жирные кислоты, кофеин на всю запись ([app.porcia.domain.food.Nutrients]); null — нет данных. */
    val micros: String? = null,
    /**
     * Насколько примерны цифры: доля ± от калорий ([app.porcia.domain.food.Spread]). 0 — этикетка или свои
     * цифры, 0,15 — блюдо по среднему рецепту, 0,25 — оценка по фото.
     */
    @ColumnInfo(defaultValue = "0") val spread: Double = 0.0,
)

enum class ProductSource { OPEN_FOOD_FACTS, USER, USDA }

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
    /** Нутриенты на 100 г ([app.porcia.domain.food.Nutrients]); null — нет данных. */
    val micros: String? = null,
    /** Состав, добавки, NOVA, Nutri-Score ([app.porcia.domain.food.ProductComposition]); null — не знаем. */
    val composition: String? = null,
    /** Насколько примерны цифры на 100 г ([app.porcia.domain.food.Spread]): 0 — с этикетки. */
    @ColumnInfo(defaultValue = "0") val spread: Double = 0.0,
    /** Свой рецепт: из чего сварено и сколько вышло ([app.porcia.domain.food.Recipe]); null — обычный продукт. */
    val recipe: String? = null,
) {
    val barcode: String? get() = id.takeUnless { it.startsWith(CUSTOM_PREFIX) }

    companion object {
        const val CUSTOM_PREFIX = "custom:"
    }
}

/** Продукт дома, в кладовой: что купили и ещё не съели. [productId] — штрихкод или «custom:…». */
@Entity(tableName = "pantry")
data class PantryEntity(
    @PrimaryKey val productId: String,
    val count: Int = 1,
    val addedAt: Long = System.currentTimeMillis(),
)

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
    /** Форма тела по фото для 3D-модели ([app.porcia.domain.body.BodyShape]); null — замер без фото. */
    val shape: String? = null,
)

/**
 * Что человек выбрал, когда модель видела на фото [label]: так распознавание учится на исправлениях.
 * [label] — первый ответ модели («z:borscht»; метки «f:…» и «i:…» остались от моделей версий до 1.9),
 * [foodId] — блюдо справочника.
 */
@Entity(tableName = "photo_choices", primaryKeys = ["label", "foodId"])
data class PhotoChoiceEntity(
    val label: String,
    val foodId: String,
    val count: Int,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * Прошлое фото еды для личной памяти распознавания ([app.porcia.domain.food.PhotoMemory]):
 * вектор снимка (float16, не само фото) и блюда, которые с него записали (id через запятую).
 */
@Entity(tableName = "photo_memory")
class PhotoMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val embedding: ByteArray,
    val foodIds: String,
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
