package app.porcia.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FoodDao {
    @Query("SELECT * FROM food_entries WHERE epochDay = :day ORDER BY createdAt")
    fun entriesForDay(day: Long): Flow<List<FoodEntryEntity>>

    @Query(
        "SELECT epochDay, SUM(kcal) AS kcal FROM food_entries " +
            "WHERE epochDay BETWEEN :from AND :to GROUP BY epochDay ORDER BY epochDay",
    )
    fun dailyTotals(from: Long, to: Long): Flow<List<DayTotal>>

    @Query(
        "SELECT epochDay, SUM(kcal) AS kcal, SUM(protein) AS protein, SUM(fat) AS fat, SUM(carbs) AS carbs, " +
            "COUNT(*) AS entries FROM food_entries WHERE epochDay BETWEEN :from AND :to GROUP BY epochDay ORDER BY epochDay",
    )
    fun dailyNutrition(from: Long, to: Long): Flow<List<DayNutrition>>

    @Query("SELECT * FROM food_entries WHERE epochDay BETWEEN :from AND :to ORDER BY epochDay, createdAt")
    fun entriesBetween(from: Long, to: Long): Flow<List<FoodEntryEntity>>

    @Query("SELECT * FROM food_entries ORDER BY epochDay, createdAt")
    suspend fun all(): List<FoodEntryEntity>

    @Insert
    suspend fun insert(entry: FoodEntryEntity): Long

    @Insert
    suspend fun insertAll(entries: List<FoodEntryEntity>): List<Long>

    @Update
    suspend fun update(entry: FoodEntryEntity)

    @Delete
    suspend fun delete(entry: FoodEntryEntity)
}

@Dao
interface ProductDao {
    @Query("SELECT * FROM products WHERE id = :id")
    suspend fun byId(id: String): ProductEntity?

    @Query("SELECT * FROM products ORDER BY lastUsedAt DESC LIMIT :limit")
    fun recent(limit: Int = 30): Flow<List<ProductEntity>>

    @Query(
        "SELECT * FROM products WHERE name LIKE '%' || :q || '%' OR brand LIKE '%' || :q || '%' " +
            "ORDER BY lastUsedAt DESC LIMIT 50",
    )
    fun search(q: String): Flow<List<ProductEntity>>

    @Upsert
    suspend fun upsert(product: ProductEntity)

    @Query("UPDATE products SET lastUsedAt = :time WHERE id = :id")
    suspend fun touch(id: String, time: Long = System.currentTimeMillis())

    @Query("UPDATE products SET composition = :composition WHERE id = :id")
    suspend fun setComposition(id: String, composition: String?)
}

@Dao
interface BodyDao {
    @Query("SELECT * FROM weights ORDER BY epochDay")
    fun weights(): Flow<List<WeightEntity>>

    @Query("SELECT * FROM weights ORDER BY epochDay DESC LIMIT 1")
    fun latestWeight(): Flow<WeightEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWeight(weight: WeightEntity)

    @Delete
    suspend fun deleteWeight(weight: WeightEntity)

    @Query("SELECT * FROM body_measurements ORDER BY epochDay, createdAt")
    fun measurements(): Flow<List<BodyMeasurementEntity>>

    @Query("SELECT * FROM body_measurements ORDER BY epochDay DESC, createdAt DESC LIMIT 1")
    fun latestMeasurement(): Flow<BodyMeasurementEntity?>

    @Insert
    suspend fun insertMeasurement(m: BodyMeasurementEntity): Long

    @Delete
    suspend fun deleteMeasurement(m: BodyMeasurementEntity)
}

@Dao
interface PhotoChoiceDao {
    @Query("SELECT * FROM photo_choices WHERE label IN (:labels)")
    suspend fun forLabels(labels: List<String>): List<PhotoChoiceEntity>

    @Query("UPDATE photo_choices SET count = count + 1, updatedAt = :time WHERE label = :label AND foodId = :foodId")
    suspend fun increment(label: String, foodId: String, time: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(choice: PhotoChoiceEntity)

    /** Без UPSERT в SQL: на Android 9 SQLite 3.22 его не знает. */
    @Transaction
    suspend fun record(label: String, foodId: String, time: Long = System.currentTimeMillis()) {
        if (increment(label, foodId, time) == 0) insert(PhotoChoiceEntity(label, foodId, 1, time))
    }

    @Query("SELECT * FROM photo_choices ORDER BY count DESC, updatedAt DESC")
    suspend fun all(): List<PhotoChoiceEntity>

    @Query("DELETE FROM photo_choices WHERE label = :label AND foodId = :foodId")
    suspend fun forget(label: String, foodId: String)

    @Query("DELETE FROM photo_choices")
    suspend fun clear()
}

@Dao
interface PhotoMemoryDao {
    @Query("SELECT * FROM photo_memory ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<PhotoMemoryEntity>

    @Insert
    suspend fun insert(photo: PhotoMemoryEntity): Long

    @Query("DELETE FROM photo_memory WHERE id NOT IN (SELECT id FROM photo_memory ORDER BY createdAt DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM photo_memory")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM photo_memory")
    suspend fun count(): Int
}

/** Продукты в кладовой вместе с их карточками — для списка «Дома» и идей, что приготовить. */
data class PantryItem(
    @androidx.room.Embedded val product: ProductEntity,
    val count: Int,
    val addedAt: Long,
)

@Dao
interface PantryDao {
    @Query(
        "SELECT products.*, pantry.count AS count, pantry.addedAt AS addedAt FROM pantry " +
            "JOIN products ON products.id = pantry.productId ORDER BY pantry.addedAt DESC",
    )
    fun items(): Flow<List<PantryItem>>

    @Query("SELECT * FROM pantry WHERE productId = :id")
    suspend fun byId(id: String): PantryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: PantryEntity)

    @Query("DELETE FROM pantry WHERE productId = :id")
    suspend fun remove(id: String)

    @Query("DELETE FROM pantry")
    suspend fun clear()
}
