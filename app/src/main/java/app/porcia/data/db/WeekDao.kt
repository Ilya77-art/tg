package app.porcia.data.db

import androidx.room.*
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.groceries
import app.porcia.domain.food.monday
import kotlinx.coroutines.flow.Flow

/** Значения на 100 г фиксируем при составлении меню. Изменения в рецепте не изменяют план задним числом. */
@Entity(tableName = "planned_foods", indices = [Index("epochDay")])
data class PlannedFood(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long, val meal: Meal, val productId: String,
    val name: String, val grams: Double,
    val kcal100: Double, val protein100: Double, val fat100: Double, val carbs100: Double,
    val micros: String?, val recipe: String?, val spread: Double,
) {
    fun energy() = grams * kcal100 / 100
    fun asEntry(): FoodEntryEntity {
        val scale = grams / 100
        return FoodEntryEntity(
            epochDay = epochDay, meal = meal, name = name, grams = grams,
            kcal = energy(), protein = protein100 * scale, fat = fat100 * scale, carbs = carbs100 * scale,
            source = FoodSource.MANUAL, barcode = productId.takeUnless { it.startsWith(ProductEntity.CUSTOM_PREFIX) },
            micros = Nutrients.decode(micros).scaled(scale).encode(), spread = spread,
        )
    }

    companion object {
        fun from(p: ProductEntity, day: Long, meal: Meal) = PlannedFood(
            0, day, meal, p.id, p.name, p.servingGrams?.takeIf { it > 0 } ?: 100.0,
            p.kcal100, p.protein100, p.fat100, p.carbs100, p.micros, p.recipe, p.spread,
        )
    }
}

/** Для позиций меню храним отметку о покупке, для произвольных покупок ещё и текст. */
@Entity(tableName = "grocery_notes", primaryKeys = ["week", "itemKey"])
data class GroceryNote(val week: Long, val itemKey: String, val label: String?, val done: Boolean)

@Dao
abstract class WeekDao {
    @Query("SELECT * FROM planned_foods WHERE epochDay BETWEEN :start AND :start + 6 ORDER BY epochDay, id")
    abstract fun menu(start: Long): Flow<List<PlannedFood>>

    @Query("SELECT * FROM grocery_notes WHERE week = :start ORDER BY rowid")
    abstract fun notes(start: Long): Flow<List<GroceryNote>>

    @Query("SELECT * FROM products WHERE recipe IS NOT NULL ORDER BY lastUsedAt DESC")
    abstract fun recipes(): Flow<List<ProductEntity>>

    @Query("SELECT * FROM planned_foods WHERE id = :id")
    abstract suspend fun byId(id: Long): PlannedFood?

    @Query("SELECT * FROM planned_foods WHERE epochDay BETWEEN :start AND :start + 6")
    protected abstract suspend fun snapshot(start: Long): List<PlannedFood>

    @Insert protected abstract suspend fun insert(rows: List<PlannedFood>): List<Long>
    @Update protected abstract suspend fun edit(row: PlannedFood)
    @Insert protected abstract suspend fun log(entry: FoodEntryEntity): Long
    @Delete protected abstract suspend fun remove(row: PlannedFood)

    @Upsert abstract suspend fun put(note: GroceryNote)
    @Delete abstract suspend fun forget(note: GroceryNote)

    @Query("DELETE FROM grocery_notes WHERE week = :week AND label IS NULL AND itemKey IN (:keys)")
    protected abstract suspend fun clearChecks(week: Long, keys: List<String>)

    // При увеличении количества перепроверяем только затронутые покупки. При уменьшении галочка остаётся.
    private suspend fun change(start: Long, write: suspend () -> Unit) {
        val before = groceries(snapshot(start)).associate { it.key to it.grams }
        write()
        val after = groceries(snapshot(start)).associate { it.key to it.grams }
        val reset = (before.keys + after.keys).filter {
            it !in after || (after[it] ?: 0.0) > (before[it] ?: 0.0) + 0.00001
        }
        reset.chunked(500).forEach { clearChecks(start, it) }
    }

    /** Новое блюдо можно разложить сразу на несколько дней. Правка касается одной порции. */
    @Transaction
    open suspend fun save(row: PlannedFood, days: List<Long>): List<Long> {
        val start = monday(row.epochDay)
        require(row.grams in 0.1..10000.0 && row.epochDay in days && days.all { monday(it) == start })
        var ids = emptyList<Long>()
        if (row.id != 0L) {
            require(days.size == 1)
            val old = byId(row.id) ?: return ids
            require(old.epochDay == row.epochDay)
            change(start) { edit(row) }
            return listOf(row.id)
        }
        change(start) { ids = insert(days.distinct().map { row.copy(epochDay = it) }) }
        return ids
    }

    @Transaction
    open suspend fun discard(id: Long) {
        val row = byId(id) ?: return
        change(monday(row.epochDay)) { remove(row) }
    }

    /** Повторный тап не создаёт вторую запись. Вставка и удаление проходят в одной транзакции. */
    @Transaction
    open suspend fun confirm(id: Long, today: Long): Long? {
        val row = byId(id)?.takeIf { it.epochDay <= today } ?: return null
        val logged = log(row.asEntry())
        change(monday(row.epochDay)) { remove(row) }
        return logged
    }
}
