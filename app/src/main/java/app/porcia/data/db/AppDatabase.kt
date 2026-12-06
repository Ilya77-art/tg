package app.porcia.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FoodEntryEntity::class,
        ProductEntity::class,
        WeightEntity::class,
        BodyMeasurementEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun foodDao(): FoodDao
    abstract fun productDao(): ProductDao
    abstract fun bodyDao(): BodyDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "porcia.db").build()
    }
}
