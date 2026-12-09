package app.porcia.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import app.porcia.data.db.AppDatabase
import app.porcia.data.db.PantryEntity
import app.porcia.data.db.PhotoMemoryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Обновление с 1.4: база версии 1 переходит на 2, 3, 4 и 5 без потери дневника, продуктов и замеров. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {

    private val name = "migration-test.db"

    @Test
    fun migrate1To5KeepsData() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase(name)
        createVersion1(ctx)

        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            val entries = db.foodDao().entriesBetween(20000, 20000).first()
            assertEquals(1, entries.size)
            assertEquals("Борщ", entries[0].name)
            assertNull(entries[0].micros)
            // 2.7: старая запись по фото — оценка, «≈» на ней появится сама
            assertEquals(0.25, entries[0].spread, 1e-9)
            val product = db.productDao().byId("4600000000001")!!
            assertEquals("Кефир 1%", product.name)
            assertNull(product.micros)
            assertNull(product.composition)
            assertEquals(0.0, product.spread, 1e-9)
            assertNull(product.recipe)
            // 2.0: состав продукта сохраняется
            db.productDao().setComposition("4600000000001", "{\"nova\":1}")
            assertEquals("{\"nova\":1}", db.productDao().byId("4600000000001")!!.composition)
            val m = db.bodyDao().measurements().first()
            assertEquals(1, m.size)
            assertNull(m[0].shape)

            // новая таблица выборов по фото работает: повторный выбор увеличивает счётчик
            val choices = db.photoChoiceDao()
            choices.record("f:Borscht", "borscht")
            choices.record("f:Borscht", "borscht")
            choices.record("f:Borscht", "shchi")
            val saved = choices.forLabels(listOf("f:Borscht")).associate { it.foodId to it.count }
            assertEquals(mapOf("borscht" to 2, "shchi" to 1), saved)

            // 1.9: память фото — хранит последние снимки, старые вытесняются
            val memory = db.photoMemoryDao()
            repeat(4) { i ->
                memory.insert(PhotoMemoryEntity(embedding = byteArrayOf(i.toByte(), 0), foodIds = "borscht", createdAt = i.toLong()))
            }
            memory.trim(keep = 2)
            assertEquals(listOf(3, 2), memory.recent(10).map { it.embedding[0].toInt() })

            // 2.7: кладовая — продукт с карточкой, повторный скан увеличивает счётчик
            val pantry = db.pantryDao()
            pantry.put(PantryEntity("4600000000001", count = 1, addedAt = 5))
            pantry.put(PantryEntity("4600000000001", count = 2, addedAt = 6))
            val items = pantry.items().first()
            assertEquals(1, items.size)
            assertEquals("Кефир 1%", items[0].product.name)
            assertEquals(2, items[0].count)
        }
        db.close()
        ctx.deleteDatabase(name)
    }

    /** База ровно в том виде, в каком её создавала версия 1.4 (схема из app/schemas/…/1.json). */
    private fun createVersion1(ctx: Context) {
        val schema = Json.parseToJsonElement(File("schemas/app.porcia.data.db.AppDatabase/1.json").readText())
            .jsonObject.getValue("database").jsonObject
        val statements = schema.getValue("entities").jsonArray.flatMap { e ->
            val table = e.jsonObject.getValue("tableName").jsonPrimitive.content
            val indices = e.jsonObject["indices"]?.jsonArray.orEmpty().map { it.jsonObject.getValue("createSql").jsonPrimitive.content }
            (listOf(e.jsonObject.getValue("createSql").jsonPrimitive.content) + indices).map { it.replace("\${TABLE_NAME}", table) }
        } + schema.getValue("setupQueries").jsonArray.map { it.jsonPrimitive.content }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ctx)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) = statements.forEach { db.execSQL(it) }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        helper.writableDatabase.apply {
            execSQL(
                "INSERT INTO food_entries (epochDay, meal, name, grams, kcal, protein, fat, carbs, source, barcode, photoPath, createdAt) " +
                    "VALUES (20000, 'LUNCH', 'Борщ', 350, 245, 9.8, 12.6, 22.4, 'PHOTO', NULL, NULL, 1)",
            )
            execSQL(
                "INSERT INTO products (id, name, brand, kcal100, protein100, fat100, carbs100, servingGrams, source, lastUsedAt) " +
                    "VALUES ('4600000000001', 'Кефир 1%', NULL, 40, 3, 1, 4, 250, 'OPEN_FOOD_FACTS', 1)",
            )
            execSQL(
                "INSERT INTO body_measurements (epochDay, weightKg, neckCm, waistCm, hipCm, navyPercent, bmiPercent, photoPercent, " +
                    "finalPercent, photoPath, comment, createdAt) VALUES (20000, 70, 33, 80, 100, 30, 31, NULL, 30.5, NULL, NULL, 1)",
            )
        }
        helper.close()
    }
}
