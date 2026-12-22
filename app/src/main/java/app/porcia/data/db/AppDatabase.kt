package app.porcia.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FoodEntryEntity::class,
        ProductEntity::class,
        WeightEntity::class,
        BodyMeasurementEntity::class,
        PhotoChoiceEntity::class,
        PhotoMemoryEntity::class,
        PantryEntity::class,
        PlannedFood::class,
        GroceryNote::class,
    ],
    version = 6,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun foodDao(): FoodDao
    abstract fun productDao(): ProductDao
    abstract fun bodyDao(): BodyDao
    abstract fun photoChoiceDao(): PhotoChoiceDao
    abstract fun photoMemoryDao(): PhotoMemoryDao
    abstract fun weekDao(): WeekDao
    abstract fun pantryDao(): PantryDao

    companion object {
        /** 1.5: витамины и минералы у записей и продуктов, форма тела у замеров, выборы по фото. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE food_entries ADD COLUMN micros TEXT")
                db.execSQL("ALTER TABLE products ADD COLUMN micros TEXT")
                db.execSQL("ALTER TABLE body_measurements ADD COLUMN shape TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `photo_choices` (`label` TEXT NOT NULL, `foodId` TEXT NOT NULL, " +
                        "`count` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`label`, `foodId`))",
                )
            }
        }

        /** 1.9: память распознавания — векторы прошлых фото еды. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `photo_memory` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`embedding` BLOB NOT NULL, `foodIds` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
            }
        }

        /** 2.0: состав продукта, добавки, NOVA и Nutri-Score — для оценки вредности. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE products ADD COLUMN composition TEXT")
            }
        }

        /** 2.7: «примерно» у записей и продуктов, свои рецепты, кладовая. Старые фото-записи — оценки. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE food_entries ADD COLUMN spread REAL NOT NULL DEFAULT 0")
                db.execSQL("UPDATE food_entries SET spread = 0.25 WHERE source = 'PHOTO'")
                db.execSQL("ALTER TABLE products ADD COLUMN spread REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE products ADD COLUMN recipe TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pantry` (`productId` TEXT NOT NULL, `count` INTEGER NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL, PRIMARY KEY(`productId`))",
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS planned_foods (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, epochDay INTEGER NOT NULL,
                    meal TEXT NOT NULL, productId TEXT NOT NULL, name TEXT NOT NULL, grams REAL NOT NULL,
                    kcal100 REAL NOT NULL, protein100 REAL NOT NULL, fat100 REAL NOT NULL, carbs100 REAL NOT NULL,
                    micros TEXT, recipe TEXT, spread REAL NOT NULL)""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_planned_foods_epochDay ON planned_foods(epochDay)")
                db.execSQL("""CREATE TABLE IF NOT EXISTS grocery_notes (
                    week INTEGER NOT NULL, itemKey TEXT NOT NULL, label TEXT, done INTEGER NOT NULL,
                    PRIMARY KEY(week, itemKey))""")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "porcia.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build()
    }
}
