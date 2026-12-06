package app.porcia.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Insert
    suspend fun insert(entry: FoodEntryEntity): Long

    @Insert
    suspend fun insertAll(entries: List<FoodEntryEntity>)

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
