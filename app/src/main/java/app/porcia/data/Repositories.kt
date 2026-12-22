package app.porcia.data

import androidx.annotation.VisibleForTesting
import app.porcia.data.barcode.OfflineBarcodes
import app.porcia.data.barcode.OfflineProduct
import app.porcia.domain.food.NameEstimator
import app.porcia.data.db.BodyDao
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.db.DayTotal
import app.porcia.data.db.FoodDao
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.PhotoChoiceDao
import app.porcia.data.db.PhotoMemoryDao
import app.porcia.data.db.PhotoMemoryEntity
import app.porcia.data.db.ProductDao
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.data.db.WeightEntity
import app.porcia.data.remote.BarcodeLookup
import app.porcia.data.remote.OpenFoodFactsClient
import app.porcia.data.remote.ProductSearch
import app.porcia.domain.DayIntake
import app.porcia.domain.food.FoodRanking
import app.porcia.domain.food.Nutrient
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.PhotoMemory
import app.porcia.domain.food.ProductComposition
import app.porcia.domain.food.RememberedPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Записанная еда: [ids] — номера новых строк дневника, [seq] растёт с каждой записью. */
/** Чему научилось распознавание: модель видела [seenId], человек записал [chosenId] — [count] раз. */
data class LearnedCorrection(val seenId: String, val chosenId: String, val count: Int)

data class LoggedFood(val seq: Long, val entries: List<FoodEntryEntity>, val ids: Set<Long>, val at: Long)

class DiaryRepository(
    private val foodDao: FoodDao,
    private val productDao: ProductDao,
    off: OpenFoodFactsClient,
    private val photoChoices: PhotoChoiceDao? = null,
    private val photoMemory: PhotoMemoryDao? = null,
    /** Офлайн-база штрихкодов (выгрузка Open Food Facts); null — только интернет. */
    private val offline: OfflineBarcodes? = null,
    /** Примерное КБЖУ по названию — для продуктов, у которых в базе только название. */
    private val estimator: (suspend () -> NameEstimator)? = null,
) {
    /** Клиент Open Food Facts; в тестах подменяется заготовленными ответами. */
    @VisibleForTesting
    internal var off: OpenFoodFactsClient = off

    fun entries(day: LocalDate): Flow<List<FoodEntryEntity>> = foodDao.entriesForDay(day.toEpochDay())

    fun dailyTotals(from: LocalDate, to: LocalDate): Flow<List<DayTotal>> =
        foodDao.dailyTotals(from.toEpochDay(), to.toEpochDay())

    fun dailyNutrition(from: LocalDate, to: LocalDate): Flow<List<DayIntake>> =
        foodDao.dailyNutrition(from.toEpochDay(), to.toEpochDay()).map { days ->
            days.map { DayIntake(LocalDate.ofEpochDay(it.epochDay), it.kcal, it.protein, it.fat, it.carbs, it.entries) }
        }

    fun entriesBetween(from: LocalDate, to: LocalDate): Flow<List<FoodEntryEntity>> =
        foodDao.entriesBetween(from.toEpochDay(), to.toEpochDay())

    /** Похожие прошлые фото: векторы снимков и блюда, которые с них записали. */
    suspend fun photoMemory(): List<RememberedPhoto> =
        photoMemory?.recent(PhotoMemory.KEEP).orEmpty().map {
            RememberedPhoto(PhotoMemory.decode(it.embedding), it.foodIds.split(',').filter { id -> id.isNotBlank() })
        }

    /** Запомнить фото (только вектор снимка) и что с него записали — для следующих похожих фото. */
    suspend fun rememberPhoto(embedding: FloatArray, foodIds: List<String>) {
        val dao = photoMemory ?: return
        if (foodIds.isEmpty()) return
        dao.insert(PhotoMemoryEntity(embedding = PhotoMemory.encode(embedding), foodIds = foodIds.distinct().joinToString(",")))
        dao.trim(PhotoMemory.KEEP)
    }

    /** Что человек раньше выбирал, когда модель видела эти метки: метка → (блюдо → сколько раз). */
    suspend fun photoChoices(labels: List<String>): Map<String, Map<String, Int>> {
        if (labels.isEmpty()) return emptyMap()
        return photoChoices?.forLabels(labels).orEmpty()
            .groupBy { it.label }
            .mapValues { (_, list) -> list.associate { it.foodId to it.count } }
    }

    /** Запоминаем выбор по фото: в следующий раз то же блюдо поднимется выше. */
    suspend fun rememberPhotoChoice(labels: List<String>, foodIds: List<String>) {
        val dao = photoChoices ?: return
        labels.forEach { label -> foodIds.forEach { id -> dao.record(label, id) } }
    }

    /**
     * Исправления распознавания: модель первой назвала [seenId], а записали [chosenId].
     * Совпадения (модель угадала) не показываем — это не исправление.
     */
    suspend fun photoCorrections(): List<LearnedCorrection> =
        photoChoices?.all().orEmpty()
            .filter { it.label.startsWith("z:") && it.label.removePrefix("z:") != it.foodId }
            .map { LearnedCorrection(it.label.removePrefix("z:"), it.foodId, it.count) }

    suspend fun forgetCorrection(c: LearnedCorrection) {
        photoChoices?.forget(FoodRanking.choiceKey(c.seenId), c.chosenId)
    }

    /** Сколько снимков помнит личная память распознавания. */
    suspend fun rememberedPhotos(): Int = photoMemory?.count() ?: 0

    /** Забыть всё, чему распознавание научилось: исправления и прошлые снимки. */
    suspend fun forgetPhotoLearning() {
        photoChoices?.clear()
        photoMemory?.clear()
    }

    /** Добавить без подсказки — например, вернуть удалённую запись. */
    suspend fun add(entry: FoodEntryEntity) {
        foodDao.insert(entry)
    }

    suspend fun addAll(entries: List<FoodEntryEntity>) {
        foodDao.insertAll(entries)
    }

    private val logged = MutableStateFlow<LoggedFood?>(null)

    /** Последнее, что записали как съеденное, — повод для подсказки в дневнике. */
    val lastLogged: StateFlow<LoggedFood?> = logged.asStateFlow()

    /** Записать съеденное: одно блюдо или несколько с одного фото. После этого дневник может подсказать. */
    suspend fun log(entries: List<FoodEntryEntity>): Set<Long> {
        if (entries.isEmpty()) return emptySet()
        val ids = foodDao.insertAll(entries).toSet()
        afterLog(entries, ids)
        return ids
    }

    internal fun afterLog(entries: List<FoodEntryEntity>, ids: Set<Long>) {
        logged.value = LoggedFood((logged.value?.seq ?: 0) + 1, entries, ids, System.currentTimeMillis())
    }

    suspend fun log(entry: FoodEntryEntity) = log(listOf(entry))

    suspend fun update(entry: FoodEntryEntity) = foodDao.update(entry)

    /** Весь дневник — для выгрузки. */
    suspend fun allEntries(): List<FoodEntryEntity> = foodDao.all()

    /** Фото не удаляем: запись можно вернуть кнопкой «Вернуть». */
    suspend fun delete(entry: FoodEntryEntity) = foodDao.delete(entry)

    /** Сначала своя база (вдруг продукт уже сканировали или исправляли), потом Open Food Facts. */
    /**
     * Продукт по штрихкоду: свои и уже сканированные → офлайн-база → Open Food Facts в интернете.
     * Если нигде нет калорийности, но есть название — [BarcodeLookup.Partial] с примерным КБЖУ
     * похожих продуктов: человек сверит его с этикеткой вместо того, чтобы вбивать всё с нуля.
     */
    suspend fun lookupBarcode(code: String): BarcodeLookup {
        productDao.byId(code)?.let { return BarcodeLookup.Found(it) }
        val local = offline?.let { base -> withContext(Dispatchers.IO) { runCatching { base.lookup(code) }.getOrNull() } }
        if (local != null && local.hasNutrition) {
            val p = local.toEntity(code)
            productDao.upsert(p)
            return BarcodeLookup.Found(p)
        }
        // В выгрузке нет цифр — вдруг их уже добавили на сайте.
        val remote = off.lookup(code)
        if (remote is BarcodeLookup.Found) {
            productDao.upsert(remote.product)
            return remote
        }
        val partial = remote as? BarcodeLookup.Partial
            ?: local?.takeIf { it.name.isNotBlank() }?.let { BarcodeLookup.Partial(code, it.name, it.brand, it.servingGrams, composition = ProductComposition.decode(it.composition)) }
            ?: return remote
        val guess = estimator?.let { e -> withContext(Dispatchers.Default) { e().estimate(partial.name) } }
        return partial.copy(estimate = guess)
    }

    suspend fun saveProduct(product: ProductEntity) = productDao.upsert(product)

    /** Последние запросы к Open Food Facts: тот же запрос не тратит лимит базы (10 поисков в минуту). */
    private val onlineCache = object : LinkedHashMap<String, List<ProductEntity>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ProductEntity>>?) = size > 30
    }

    suspend fun searchOnline(query: String): ProductSearch {
        val key = query.trim().lowercase()
        synchronized(onlineCache) { onlineCache[key] }?.let { return ProductSearch.Found(it) }
        val result = off.search(key)
        if (result is ProductSearch.Found) synchronized(onlineCache) { onlineCache[key] = result.products }
        return result
    }

    /** Продукт из поиска в интернете. Если он уже есть у нас (сканировали или правили) — оставляем свой. */
    suspend fun keepProduct(product: ProductEntity): String {
        if (productDao.byId(product.id) == null) productDao.upsert(product)
        return product.id
    }

    suspend fun product(id: String): ProductEntity? = productDao.byId(id)

    /**
     * Состав продукта. У продуктов, сохранённых до версии 2.0, и у найденных поиском его ещё нет —
     * подгружаем карточку по штрихкоду один раз. Пустой состав запоминаем как «{}», чтобы не спрашивать снова.
     * null — нет связи или это свой продукт без штрихкода.
     */
    suspend fun composition(product: ProductEntity, refresh: Boolean = false): ProductComposition? {
        if (!refresh) ProductComposition.decode(product.composition)?.let { return it }
        val code = product.barcode?.takeIf { it.all(Char::isDigit) } ?: return null
        if (product.source != ProductSource.OPEN_FOOD_FACTS && !refresh) return null
        if (!refresh) {
            val label = withContext(Dispatchers.IO) { ProductComposition.decode(offline?.label(code)) }
            if (label != null) return label
        }
        return when (val remote = off.lookup(code)) {
            is BarcodeLookup.Found -> {
                val c = ProductComposition.decode(remote.product.composition) ?: ProductComposition()
                if (productDao.byId(product.id) != null) productDao.setComposition(product.id, c.encode())
                c
            }
            is BarcodeLookup.Partial -> (remote.composition ?: ProductComposition()).also {
                if (productDao.byId(product.id) != null) productDao.setComposition(product.id, it.encode())
            }
            BarcodeLookup.NotFound -> ProductComposition().also {
                if (productDao.byId(product.id) != null) productDao.setComposition(product.id, it.encode())
            }
            is BarcodeLookup.Failed -> null
        }
    }

    suspend fun setComposition(id: String, composition: ProductComposition?) =
        productDao.setComposition(id, composition?.takeUnless { it.isEmpty }?.encode())

    suspend fun touchProduct(id: String) = productDao.touch(id)

    fun recentProducts(): Flow<List<ProductEntity>> = productDao.recent()

    fun searchProducts(query: String): Flow<List<ProductEntity>> = productDao.search(query)
}

class BodyRepository(private val dao: BodyDao) {
    val weights: Flow<List<WeightEntity>> = dao.weights()
    val latestWeight: Flow<WeightEntity?> = dao.latestWeight()
    val measurements: Flow<List<BodyMeasurementEntity>> = dao.measurements()
    val latestMeasurement: Flow<BodyMeasurementEntity?> = dao.latestMeasurement()

    suspend fun setWeight(date: LocalDate, kg: Double) = dao.upsertWeight(WeightEntity(date.toEpochDay(), kg))

    suspend fun deleteWeight(w: WeightEntity) = dao.deleteWeight(w)

    suspend fun addMeasurement(m: BodyMeasurementEntity) {
        dao.insertMeasurement(m)
        dao.upsertWeight(WeightEntity(m.epochDay, m.weightKg))
    }

    suspend fun deleteMeasurement(m: BodyMeasurementEntity) {
        dao.deleteMeasurement(m)
        m.photoPath?.let { File(it).delete() }
    }
}

/** Карточка из офлайн-базы. Состав подгрузится из Open Food Facts при открытии, если будет сеть. */
internal fun OfflineProduct.toEntity(code: String) = ProductEntity(
    id = code,
    name = name.ifBlank { "Продукт $code" },
    brand = brand,
    kcal100 = kcal ?: 0.0,
    protein100 = protein ?: 0.0,
    fat100 = fat ?: 0.0,
    carbs100 = carbs ?: 0.0,
    servingGrams = servingGrams,
    composition = composition,
    source = if (usda) ProductSource.USDA else ProductSource.OPEN_FOOD_FACTS,
    micros = Nutrients.of(
        Nutrient.SUGARS to sugars,
        Nutrient.FIBER to fiber,
        Nutrient.SAT_FAT to satFat,
        Nutrient.SODIUM to salt?.let { it * 1000 / 2.5 },
    ).encode(),
)

/** Кладовая: что купили и ещё не съели. Продукты лежат в общей таблице, здесь — только сколько штук. */
class PantryRepository(private val dao: app.porcia.data.db.PantryDao) {
    fun items(): Flow<List<app.porcia.data.db.PantryItem>> = dao.items()

    /** Положить ещё одну штуку; уже лежит — счётчик растёт, а сам продукт поднимается наверх. */
    suspend fun add(productId: String, count: Int = 1) {
        val now = System.currentTimeMillis()
        val was = dao.byId(productId)?.count ?: 0
        dao.put(app.porcia.data.db.PantryEntity(productId, (was + count).coerceAtMost(MAX), now))
    }

    /** Поставить точное число; ноль — убрать. Порядок в списке не меняем. */
    suspend fun setCount(productId: String, count: Int) {
        val was = dao.byId(productId) ?: return
        if (count <= 0) dao.remove(productId) else dao.put(was.copy(count = count.coerceAtMost(MAX)))
    }

    suspend fun remove(productId: String) = dao.remove(productId)

    suspend fun restore(item: app.porcia.data.db.PantryEntity) = dao.put(item)

    suspend fun entry(productId: String) = dao.byId(productId)

    suspend fun clear() = dao.clear()

    private companion object {
        const val MAX = 99
    }
}
