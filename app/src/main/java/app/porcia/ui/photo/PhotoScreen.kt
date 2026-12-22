package app.porcia.ui.photo

import app.porcia.ui.components.PlateIcons
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Straighten
import app.porcia.ui.theme.heavyFling
import app.porcia.ui.sheet.CameraMode
import app.porcia.ui.sheet.SheetNavIcon
import app.porcia.ui.sheet.sheetBarColors
import app.porcia.ui.sheet.sheetBarInsets
import app.porcia.ui.components.GramField
import androidx.compose.foundation.layout.Box
import app.porcia.ui.components.ScanSweep
import app.porcia.ui.theme.ScreenTitle
import app.porcia.ui.theme.PorciaMotion
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues

import android.Manifest
import android.graphics.Bitmap
import app.porcia.data.vision.NanoDownload
import app.porcia.data.vision.NanoException
import app.porcia.data.vision.NanoStatus
import app.porcia.domain.food.Spread
import app.porcia.domain.food.NanoPick
import kotlinx.coroutines.Job
import app.porcia.domain.food.MenuText
import app.porcia.domain.food.ReceiptText
import app.porcia.domain.food.PrintedFood
import app.porcia.data.vision.BarcodeReader
import app.porcia.ui.food.asIngredient
import app.porcia.ui.food.productOf
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeout
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.ImageTools
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.vision.FoodRecognition
import app.porcia.data.vision.ModelMissingException
import app.porcia.data.vision.ModelState
import app.porcia.data.vision.VisionException
import app.porcia.domain.food.CatalogFood
import app.porcia.domain.food.FoodCandidate
import app.porcia.domain.food.roundPortion
import app.porcia.ui.components.ErrorMessage
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.MealChoice
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.fmt1
import app.porcia.ui.fmtApprox
import app.porcia.ui.theme.appear
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ответ Nano на фото обычно приходит за секунды; дольше минуты — что-то не так. */
private const val NANO_TIMEOUT = 60_000L

/** Блюдо на тарелке: запись справочника и масса, которую можно поправить. */
@Stable
class PlateItem(val food: CatalogFood, grams: Double = food.portionGrams) {
    var grams by mutableStateOf(app.porcia.ui.food.fieldText(grams))
    val g: Double get() = parseNumber(grams) ?: 0.0
    val kcal get() = food.kcal(g)
    val protein get() = food.protein(g)
    val fat get() = food.fat(g)
    val carbs get() = food.carbs(g)
}

sealed interface PhotoState {
    data object Pick : PhotoState
    data class Working(val file: File?) : PhotoState
    /** [looking] — идёт второй проход: ищем, что ещё есть на тарелке. */
    data class Result(val file: File, val recognition: FoodRecognition, val millis: Long, val looking: Boolean = false) : PhotoState
    data class Failed(val file: File?, val message: String) : PhotoState

    /** Фото есть, а модели распознавания ещё нет: качаем и распознаём, как только она будет. */
    data class NeedsModel(val file: File) : PhotoState

    /** Меню кафе: блюда с оценкой КБЖУ на порцию. */
    data class Menu(val file: File, val dishes: List<MenuText.Estimate>) : PhotoState

    /** Кассовый чек: покупки для кладовой; [qr] — дата и сумма из QR, если он попал в кадр. */
    data class Receipt(val file: File, val qr: ReceiptText.Qr?, val rows: List<ReceiptRow>) : PhotoState

    /** Покупки из чека легли в кладовую. */
    data class Stored(val count: Int) : PhotoState
}

/** Длинная сторона снимка для чтения текста: мелкий шрифт чека должен остаться читаемым. */
private const val TEXT_SIDE = 2400
private const val PRINTED_FOLDER = "printed"
private const val PRINTED_KEEP_MS = 24L * 60 * 60 * 1000

/** Покупка из чека: что напечатано, что нашли в справочнике, брать ли и сколько штук. */
class ReceiptRow(val item: ReceiptText.Item, food: CatalogFood?) {
    var food by mutableStateOf(food)
    var picked by mutableStateOf(food != null)
    var count by mutableIntStateOf(item.count.coerceIn(1, 99))
}

/** Второе мнение Gemini Nano о том же снимке. */
sealed interface NanoUi {
    /** Фото нет — спрашивать не о чем. */
    data object Hidden : NanoUi
    data object Checking : NanoUi
    /** Можно спросить; [needsDownload] — модель сначала скачает система. */
    data class Offer(val needsDownload: Boolean) : NanoUi
    data class Downloading(val bytes: Long, val total: Long?) : NanoUi
    data object Thinking : NanoUi
    /** [caption] — модель описала фото словами (по-английски), блюда найдены по описанию. */
    data class Answer(val picks: List<NanoPick>, val millis: Long, val notFood: Boolean, val caption: String? = null) : NanoUi
    data class Failed(val message: String) : NanoUi
    data class Unavailable(val reason: String) : NanoUi
}

class PhotoViewModel(private val container: AppContainer, private val day: LocalDate, meal: Meal) : ViewModel() {
    var state by mutableStateOf<PhotoState>(PhotoState.Pick)
        private set
    /** Что снимаем: тарелку, меню кафе или чек. */
    var mode by mutableStateOf(CameraMode.FOOD)
    var meal by mutableStateOf(meal)
    val items = mutableStateListOf<PlateItem>()
    var nano by mutableStateOf<NanoUi>(NanoUi.Hidden)
        private set
    private var photo: Bitmap? = null
    private var nanoJob: Job? = null

    /** Модель распознавания: готова, качается или ещё не скачана. */
    var model by mutableStateOf<ModelState>(ModelState.Ready)
        private set

    var modelChecked by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            container.foodModelState.collect { m ->
                val was = model
                if (m is ModelState.Ready && (!modelChecked || was !is ModelState.Ready)) {
                    container.foodRecognizer.warmUp()
                }
                model = m
                modelChecked = true
                // Модель докачалась, пока фото ждало: распознаём его сразу.
                val waiting = state as? PhotoState.NeedsModel
                if (m is ModelState.Ready && was !is ModelState.Ready && waiting != null) photo?.let { recognize(waiting.file, it) }
            }
        }
    }

    fun downloadModel(wifiOnly: Boolean) = container.downloadFoodModel(wifiOnly)

    fun cancelModel() = container.cancelFoodModel()

    fun onPhoto(context: Context, uri: Uri) = viewModelScope.launch {
        state = PhotoState.Working(null)
        if (mode != CameraMode.FOOD) {
            readPrinted(context, uri, mode)
            return@launch
        }
        val photo = try {
            ImageTools.prepare(context, uri, "food")
        } catch (e: Exception) {
            state = PhotoState.Failed(null, ImageTools.describe(e))
            return@launch
        }
        this@PhotoViewModel.photo = photo.bitmap
        recognize(photo.file, photo.bitmap)
    }

    /**
     * Меню или чек: читаем весь текст снимка на телефоне (ML Kit находит строки, модель русского текста
     * их читает) и сопоставляем строки со справочником. Для текста берём снимок крупнее, чем для еды.
     */
    private suspend fun readPrinted(context: Context, uri: Uri, what: CameraMode) {
        val app = context.applicationContext
        val (file, bitmap) = try {
            // Меню и чек в дневник не попадают: держим их отдельно от фото еды и стираем через сутки.
            withContext(Dispatchers.IO) { ImageTools.forgetOlder(app, PRINTED_FOLDER, PRINTED_KEEP_MS) }
            ImageTools.prepare(app, uri, PRINTED_FOLDER).file to ImageTools.decode(app, uri, TEXT_SIDE)
        } catch (e: Exception) {
            state = PhotoState.Failed(null, ImageTools.describe(e))
            return
        }
        state = PhotoState.Working(file)
        try {
            val catalog = container.fullCatalog()
            state = when (what) {
                CameraMode.MENU -> {
                    val lines = container.labelReader.readLines(bitmap)
                    val dishes = withContext(Dispatchers.Default) { MenuText.estimate(MenuText.dishes(lines), catalog) }
                    if (dishes.isEmpty()) {
                        PhotoState.Failed(file, "Блюд на снимке не нашли. Снимите страницу меню ближе и ровнее, при хорошем свете.")
                    } else {
                        PhotoState.Menu(file, dishes)
                    }
                }
                else -> {
                    val qr = BarcodeReader.readRaw(bitmap).firstNotNullOfOrNull { ReceiptText.parseQr(it) }
                    val lines = container.labelReader.readLines(bitmap, maxLines = 140)
                    val rows = withContext(Dispatchers.Default) {
                        ReceiptText.items(lines).map { ReceiptRow(it, PrintedFood.match(it.name, catalog, raw = true)) }
                    }
                    if (rows.isEmpty()) {
                        PhotoState.Failed(
                            file,
                            if (qr != null) {
                                "QR-код прочитали, а строки покупок — нет. Снимите чек целиком, ровно и без бликов."
                            } else {
                                "Покупок на снимке не нашли. Снимите чек целиком, ровно и без бликов."
                            },
                        )
                    } else {
                        PhotoState.Receipt(file, qr, rows)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state = PhotoState.Failed(file, "Не получилось прочитать текст на снимке. Попробуйте снять ещё раз.")
        }
    }

    /** Блюдо из меню на тарелку — с выходом из меню; уже лежит — убрать. */
    fun toggleDish(e: MenuText.Estimate) {
        val food = e.food ?: return
        val at = items.indexOfFirst { it.food.id == food.id }
        if (at >= 0) items.removeAt(at) else items += PlateItem(food, e.grams.takeIf { it > 0 } ?: food.portionGrams)
    }

    /** Отмеченные покупки — в кладовую: блюдо справочника сначала становится своим продуктом. */
    fun storeReceipt() = viewModelScope.launch {
        val rows = (state as? PhotoState.Receipt)?.rows ?: return@launch
        var stored = 0
        for (r in rows) {
            val food = r.food ?: continue
            if (!r.picked) continue
            val p = container.productOf(food.asIngredient()) ?: continue
            if (container.diary.product(p.id) == null) container.diary.saveProduct(p)
            container.pantry.add(p.id, r.count)
            stored++
        }
        state = PhotoState.Stored(stored)
    }

    @VisibleForTesting
    internal fun showPrinted(next: PhotoState) {
        state = next
    }

    private suspend fun recognize(file: File, bitmap: Bitmap) {
        state = PhotoState.Working(file)
        try {
            val start = System.currentTimeMillis()
            val recognition = container.foodRecognizer.recognize(bitmap)
            show(file, recognition, System.currentTimeMillis() - start, looking = !recognition.notFood, bitmap = bitmap)
        } catch (e: ModelMissingException) {
            state = PhotoState.NeedsModel(file)
            checkNano()
            return
        } catch (e: VisionException) {
            state = PhotoState.Failed(file, e.message.orEmpty() + " Добавьте блюдо через поиск или спросите Gemini Nano.")
            checkNano()
            return
        }
        // Второй проход по частям кадра — ответ уже на экране, «ещё на тарелке» появится следом.
        val shown = state as? PhotoState.Result ?: return
        val reviewed = try {
            container.foodRecognizer.review(bitmap, shown.recognition)
        } catch (e: VisionException) {
            shown.recognition
        }
        val now = state
        if (now is PhotoState.Result && now.file == shown.file) {
            state = now.copy(recognition = reviewed, looking = false)
        }
    }

    @VisibleForTesting
    internal fun needsModel(file: File, bitmap: Bitmap) {
        photo = bitmap
        state = PhotoState.NeedsModel(file)
        checkNano()
    }

    @VisibleForTesting
    internal fun show(file: File, recognition: FoodRecognition, millis: Long, looking: Boolean = false, bitmap: Bitmap? = photo) {
        items.clear()
        if (recognition.confident) items += PlateItem(recognition.candidates.first().food)
        state = PhotoState.Result(file, recognition, millis, looking)
        photo = bitmap
        checkNano()
    }

    /** Есть ли на телефоне Gemini Nano: от этого зависит, предлагать ли второе мнение. */
    private fun checkNano() {
        nanoJob?.cancel()
        if (photo == null) {
            nano = NanoUi.Hidden
            return
        }
        nano = NanoUi.Checking
        nanoJob = viewModelScope.launch {
            when (val s = container.foodAssistant.status()) {
                NanoStatus.Available -> nano = NanoUi.Offer(needsDownload = false)
                NanoStatus.Downloadable -> nano = NanoUi.Offer(needsDownload = true)
                // Система уже качает модель (например, для другого приложения) — покажем ход.
                NanoStatus.Downloading -> if (download()) nano = NanoUi.Offer(needsDownload = false)
                is NanoStatus.Unavailable -> nano = NanoUi.Unavailable(s.reason)
            }
        }
    }

    /**
     * Спросить Gemini Nano о том же снимке. Её ответ сопоставляется со справочником; при равных
     * совпадениях выигрывает блюдо, которое и основная модель считала вероятным.
     */
    fun askNano() {
        val bitmap = photo ?: return
        nanoJob?.cancel()
        nanoJob = viewModelScope.launch {
            nano = NanoUi.Thinking
            // Состояние могло измениться: модель докачалась, понадобился модуль описания фото, AICore обновился.
            when (val s = container.foodAssistant.status()) {
                NanoStatus.Downloadable, NanoStatus.Downloading -> if (!download()) return@launch
                is NanoStatus.Unavailable -> {
                    nano = NanoUi.Unavailable(s.reason)
                    return@launch
                }
                NanoStatus.Available -> Unit
            }
            nano = NanoUi.Thinking
            val start = System.currentTimeMillis()
            nano = try {
                val answer = withTimeout(NANO_TIMEOUT) { container.foodAssistant.lookAt(bitmap) }
                val recognition = (state as? PhotoState.Result)?.recognition
                val prior = recognition?.let { r -> (r.candidates + r.extras).associate { it.food.id to it.probability } }.orEmpty()
                val picks = withContext(Dispatchers.Default) {
                    val matcher = container.nanoMatcher()
                    answer.caption?.let { matcher.fromCaption(it, prior) } ?: matcher.match(answer, prior)
                }
                NanoUi.Answer(
                    picks,
                    System.currentTimeMillis() - start,
                    notFood = answer.notFood || picks.isEmpty(),
                    caption = answer.caption,
                )
            } catch (e: TimeoutCancellationException) {
                NanoUi.Failed("Gemini Nano думает слишком долго. Попробуйте ещё раз.")
            } catch (e: NanoException) {
                NanoUi.Failed(e.message.orEmpty())
            }
        }
    }

    /** Скачать модель через AICore, показывая ход. true — модель готова. */
    private suspend fun download(): Boolean {
        nano = NanoUi.Downloading(0, null)
        val end = container.foodAssistant.download()
            .onEach { if (it is NanoDownload.Progress) nano = NanoUi.Downloading(it.bytes, it.total) }
            .firstOrNull { it !is NanoDownload.Progress }
        return when (end) {
            is NanoDownload.Failed -> {
                nano = NanoUi.Failed(end.message)
                false
            }
            NanoDownload.Done -> true
            // Поток закончился без итога — спросим систему напрямую.
            else -> (container.foodAssistant.status() == NanoStatus.Available).also { ready ->
                if (!ready) nano = NanoUi.Failed("Модель Gemini Nano не скачалась. Попробуйте позже.")
            }
        }
    }

    fun isOnPlate(pick: NanoPick) = pick.food?.let { f -> items.any { it.food.id == f.id } } == true

    /** Положить блюдо из ответа Nano на тарелку с её оценкой граммов (или убрать). */
    fun toggle(pick: NanoPick) {
        val food = pick.food ?: return
        val existing = items.firstOrNull { it.food.id == food.id }
        if (existing != null) items.remove(existing) else items += PlateItem(food, pick.grams)
    }

    /** Заменить тарелку ответом Nano целиком. */
    fun takeAll(picks: List<NanoPick>) {
        items.clear()
        picks.filter { it.food != null }.forEach { items += PlateItem(it.food!!, it.grams) }
    }

    fun isOnPlate(food: CatalogFood) = items.any { it.food.id == food.id }

    fun toggle(food: CatalogFood) {
        val existing = items.firstOrNull { it.food.id == food.id }
        if (existing != null) items.remove(existing) else items += PlateItem(food)
    }

    fun add(food: CatalogFood) {
        if (!isOnPlate(food)) items += PlateItem(food)
    }

    /** Что нашлось в обведённом месте снимка. */
    var lasso by mutableStateOf<LassoState>(LassoState.Idle)
        private set
    private var lassoJob: Job? = null

    /** Обведённые блюда: вектор кусочка снимка и что это оказалось — запомним при записи. */
    private val learned = mutableListOf<Pair<FloatArray, String>>()

    /** Разглядеть только обведённое: кусок снимка [box] (в долях кадра) с небольшим запасом по краям. */
    fun lookAt(file: File, box: androidx.compose.ui.geometry.Rect) {
        lassoJob?.cancel()
        lasso = LassoState.Looking
        lassoJob = viewModelScope.launch {
            lasso = try {
                val crop = withContext(Dispatchers.Default) {
                    val src = photo ?: android.graphics.BitmapFactory.decodeFile(file.path) ?: error("снимок не читается")
                    val padX = box.width * 0.08f
                    val padY = box.height * 0.08f
                    val l = ((box.left - padX).coerceAtLeast(0f) * src.width).toInt()
                    val t = ((box.top - padY).coerceAtLeast(0f) * src.height).toInt()
                    val r = ((box.right + padX).coerceAtMost(1f) * src.width).toInt().coerceAtLeast(l + 8).coerceAtMost(src.width)
                    val b = ((box.bottom + padY).coerceAtMost(1f) * src.height).toInt().coerceAtLeast(t + 8).coerceAtMost(src.height)
                    Bitmap.createBitmap(src, l, t, r - l, b - t)
                }
                val found = container.foodRecognizer.recognize(crop)
                LassoState.Found(if (found.notFood) emptyList() else found.candidates, found.embedding)
            } catch (e: ModelMissingException) {
                LassoState.Failed("Модель распознавания ещё не скачана. Найдите блюдо в справочнике.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                LassoState.Failed("Не получилось разглядеть: ${e.message ?: "ошибка"}. Найдите блюдо в справочнике.")
            }
        }
    }

    fun resetLasso() {
        lassoJob?.cancel()
        lasso = LassoState.Idle
    }

    /** Блюдо из обведённого места — на тарелку; его вид запомним, чтобы в следующий раз узнать сразу. */
    fun addFromLasso(food: CatalogFood, embedding: FloatArray?) {
        add(food)
        embedding?.let { learned += it to food.id }
        lasso = LassoState.Idle
    }

    /** Граммы по мерке на снимке. */
    fun setGrams(item: PlateItem, grams: Double) {
        item.grams = fmtInt(grams).replace(" ", "").replace("\u00A0", "")
    }

    fun remove(item: PlateItem) {
        items.remove(item)
    }

    suspend fun search(query: String): List<CatalogFood> =
        withContext(Dispatchers.Default) { container.fullCatalog().search(query) }

    /** Проверить Gemini Nano ещё раз (после обновления AICore или включения в настройках). */
    fun recheckNano() = checkNano()

    fun reset() {
        nanoJob?.cancel()
        items.clear()
        photo = null
        nano = NanoUi.Hidden
        state = PhotoState.Pick
    }

    suspend fun save() {
        if (items.isEmpty() || items.any { it.g !in 0.1..10000.0 }) return
        val file = when (val st = state) {
            is PhotoState.Result -> st.file
            is PhotoState.Failed -> st.file
            is PhotoState.NeedsModel -> st.file
            // Снимок меню — не фото еды: в дневник его не кладём.
            else -> null
        }
        val entries = items.filter { it.g > 0 }.map {
            FoodEntryEntity(
                epochDay = day.toEpochDay(),
                meal = meal,
                name = it.food.name,
                grams = it.g,
                kcal = it.kcal,
                protein = it.protein,
                fat = it.fat,
                carbs = it.carbs,
                source = FoodSource.PHOTO,
                photoPath = file?.absolutePath,
                micros = it.food.nutrients100().scaled(it.g / 100).encode(),
                spread = Spread.photo(it.food),
            )
        }
        container.diary.log(entries)
        // Учим распознавание: что человек оставил на тарелке при этом ответе модели и этом снимке.
        val recognition = (state as? PhotoState.Result)?.recognition ?: return
        val ids = items.filter { it.g > 0 }.map { it.food.id }
        // Если выбрано несколько блюд, нельзя считать каждое из них исправлением главного.
        if (ids.size == 1) recognition.choiceKey?.let { container.diary.rememberPhotoChoice(listOf(it), ids) }
        recognition.embedding?.let { container.diary.rememberPhoto(it, ids) }
        // Обведённое вручную — отдельная память: так соус или хлеб с краю узнаются и в целом кадре.
        learned.filter { it.second in ids }.forEach { (e, id) -> container.diary.rememberPhoto(e, listOf(id)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoScreen(vm: PhotoViewModel, onBack: () -> Unit, onDone: () -> Unit, onManual: () -> Unit = onBack) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // null — поиск закрыт; иначе — с чего начать (ответ Gemini Nano, которого нет в справочнике).
    var searching by remember { mutableStateOf<String?>(null) }
    // Покупка из чека, для которой выбирают продукт поиском.
    var picking by remember { mutableStateOf<ReceiptRow?>(null) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.onPhoto(context, uri)
    }
    val gallery = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    // До запроса доступа к камере можно уйти в обычный поиск с тем же днём и приёмом пищи.
    var continueToCamera by rememberSaveable { mutableStateOf(false) }
    if (vm.state == PhotoState.Pick) {
        if (vm.mode == CameraMode.FOOD && !continueToCamera && (!vm.modelChecked || vm.model !is ModelState.Ready)) {
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Еда по фото") },
                    navigationIcon = { SheetNavIcon(onBack) },
                    windowInsets = sheetBarInsets(),
                    colors = sheetBarColors(),
                )
            }) { padding ->
                Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    if (vm.modelChecked) {
                        FoodModelCard(vm.model, onDownload = vm::downloadModel, onCancel = vm::cancelModel)
                    } else {
                        Text("Проверяем, загружена ли модель…")
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) {
                        Text("Найти продукт вручную")
                    }
                    androidx.compose.material3.TextButton(
                        onClick = { continueToCamera = true }, modifier = Modifier.fillMaxWidth(),
                    ) { Text("Открыть камеру без ожидания") }
                }
            }
            return
        }
        CameraCapture(
            mode = vm.mode,
            onMode = { vm.mode = it },
            onClose = onBack,
            onShot = { vm.onPhoto(context, it) },
            onGallery = gallery,
            notice = if (vm.model !is ModelState.Ready && vm.mode == CameraMode.FOOD) {
                { FoodModelCard(vm.model, onDownload = vm::downloadModel, onCancel = vm::cancelModel) }
            } else {
                null
            },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (vm.mode) {
                            CameraMode.FOOD -> "Еда по фото"
                            CameraMode.MENU -> "Меню кафе"
                            CameraMode.RECEIPT -> "Чек в кладовую"
                        },
                        style = ScreenTitle,
                    )
                },
                navigationIcon = { SheetNavIcon(onBack) },
                windowInsets = sheetBarInsets(),
                colors = sheetBarColors(),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = vm.state) {
                PhotoState.Pick -> Unit

                is PhotoState.NeedsModel -> {
                    PhotoPreview(s.file)
                    FoodModelCard(
                        vm.model,
                        onDownload = vm::downloadModel,
                        onCancel = vm::cancelModel,
                        title = "Распознаем, как скачается модель",
                    )
                    NoThanks(vm, onSearch = { searching = it }, onSave = { scope.launch { vm.save(); onDone() } })
                }

                is PhotoState.Working -> {
                    // Пока телефон разбирает фото — по нему идёт «сканирование», а не крутилка в стороне.
                    s.file?.let {
                        Box {
                            PhotoPreview(it)
                            ScanSweep(Modifier.matchParentSize().clip(MaterialTheme.shapes.large))
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.file == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        if (s.file == null) Spacer(Modifier.width(16.dp))
                        Text(
                            when {
                                s.file == null -> "Готовим фото…"
                                vm.mode == CameraMode.MENU -> "Читаем меню на телефоне…"
                                vm.mode == CameraMode.RECEIPT -> "Читаем чек на телефоне…"
                                else -> "Распознаём на телефоне…"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }

                is PhotoState.Failed -> {
                    s.file?.let { PhotoPreview(it) }
                    ErrorMessage(s.message)
                    if (vm.mode == CameraMode.FOOD) {
                        NoThanks(vm, onSearch = { searching = it }, onSave = { scope.launch { vm.save(); onDone() } })
                    } else {
                        Button(onClick = vm::reset, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Снять ещё раз") }
                    }
                }

                is PhotoState.Menu -> MenuResult(
                    vm,
                    s,
                    onSearch = { searching = it },
                    onRetake = vm::reset,
                    onSave = {
                        scope.launch {
                            vm.save()
                            onDone()
                        }
                    },
                )

                is PhotoState.Receipt -> ReceiptResult(
                    s,
                    onPick = { row -> picking = row },
                    onRetake = vm::reset,
                    onStore = vm::storeReceipt,
                )

                is PhotoState.Stored -> StoredResult(s, onAnother = vm::reset, onDone = onDone)

                is PhotoState.Result -> ResultContent(
                    vm,
                    s,
                    onSearch = { searching = it },
                    onRetake = vm::reset,
                    onSave = {
                        scope.launch {
                            vm.save()
                            onDone()
                        }
                    },
                )
            }
        }
    }

    picking?.let { row ->
        CatalogSearchSheet(
            search = vm::search,
            isAdded = { it.id == row.food?.id },
            onPick = { food ->
                row.food = food
                row.picked = true
                picking = null
            },
            onDismiss = { picking = null },
            initial = row.item.name,
        )
    }

    searching?.let { initial ->
        CatalogSearchSheet(
            search = vm::search,
            isAdded = vm::isOnPlate,
            onPick = { food ->
                if (vm.state !is PhotoState.Result && vm.state !is PhotoState.Failed && vm.state !is PhotoState.NeedsModel && vm.state !is PhotoState.Menu) vm.reset()
                vm.add(food)
                searching = null
            },
            onDismiss = { searching = null },
            initial = initial,
        )
    }
}

/** Когда распознать не вышло (или модели пока нет): найти блюдо самому, другое фото, Gemini Nano, тарелка. */
@Composable
private fun NoThanks(vm: PhotoViewModel, onSearch: (String) -> Unit, onSave: () -> Unit) {
    if (vm.items.isEmpty()) {
        Button(onClick = { onSearch("") }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(PlateIcons.Search, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Найти блюдо")
        }
    } else {
        OutlinedButton(onClick = { onSearch("") }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(PlateIcons.Search, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Найти ещё блюдо")
        }
    }
    OutlinedButton(onClick = vm::reset, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Text("Другое фото")
    }
    NanoCard(
        vm.nano,
        isOnPlate = vm::isOnPlate,
        onAsk = vm::askNano,
        onToggle = vm::toggle,
        onTakeAll = vm::takeAll,
        onSearch = onSearch,
        plateEmpty = vm.items.isEmpty(),
        onRecheck = vm::recheckNano,
    )
    vm.items.forEach { item -> PlateItemCard(item, onRemove = { vm.remove(item) }) }
    if (vm.items.isNotEmpty()) PlateTotal(vm, onSave = onSave)
}

@Composable
private fun OnDeviceNote(extra: String? = null) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            Icons.Outlined.PhoneAndroid,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp).padding(top = 2.dp),
        )
        Spacer(Modifier.width(6.dp))
        NoteText(
            listOfNotNull(
                "Распознавание работает на телефоне, без интернета: фото никуда не отправляется.",
                extra,
            ).joinToString(" "),
        )
    }
}

@Composable
internal fun PhotoPreview(file: File, modifier: Modifier = Modifier) {
    AsyncImage(
        model = file,
        contentDescription = "Ваше фото",
        contentScale = ContentScale.Crop,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10f)
            .clip(MaterialTheme.shapes.large),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultContent(
    vm: PhotoViewModel,
    s: PhotoState.Result,
    onSearch: (String) -> Unit,
    onRetake: () -> Unit,
    onSave: () -> Unit,
) {
    val recognition = s.recognition
    val candidates = if (recognition.notFood) emptyList() else recognition.candidates
    // По снимку проходит волна света, и по одной выходят подписи: что на тарелке (с калориями) или что узнали.
    val labels = if (vm.items.isNotEmpty()) {
        vm.items.map { RevealLabel(it.food.id, "${it.food.name} · ${fmtApprox(it.kcal, Spread.photo(it.food))} ккал") }
    } else {
        candidates.take(3).map { RevealLabel(it.food.id, it.food.name) }
    }
    Box {
        PhotoPreview(s.file)
        PhotoReveal(s.file.path, labels)
    }
    // Поправить снимок рукой: обвести то, что не заметили, и измерить порцию по вилке или карте.
    var markup by remember { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.FilledTonalButton(
            onClick = { markup = "lasso" },
            modifier = Modifier.heightIn(min = 44.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
        ) {
            Icon(Icons.Outlined.Gesture, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Обвести пропущенное")
        }
        if (vm.items.isNotEmpty()) {
            androidx.compose.material3.FilledTonalButton(
                onClick = { markup = "measure" },
                modifier = Modifier.heightIn(min = 44.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                Icon(Icons.Outlined.Straighten, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Мерка: карта или вилка")
            }
        }
    }
    when (markup) {
        "lasso" -> LassoDialog(vm, s.file, onDismiss = { markup = null }, onSearch = {
            markup = null
            onSearch("")
        })
        "measure" -> MeasureDialog(s.file, vm.items.toList(), onDismiss = { markup = null }, onGrams = vm::setGrams)
    }

    SectionCard(Modifier.appear(1)) {
        Text(
            when {
                recognition.notFood -> "Еды на фото не видно"
                candidates.isEmpty() -> "Еду не узнали"
                recognition.confident -> "Похоже на"
                else -> "Не уверены — может быть"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        NoteText(
            when {
                recognition.notFood -> "Снимите тарелку крупнее или найдите блюдо в справочнике."
                candidates.isEmpty() -> "Найдите блюдо в справочнике или снимите крупнее."
                recognition.checkedParts -> "Сначала показаны блюда, которые видны в нескольких частях фото. Выберите подходящие."
                candidates.any { it.personal } ->
                    "Отметьте всё, что есть на тарелке. Учтены ваши прошлые фото и исправления."
                else -> "Отметьте всё, что есть на тарелке. Процент — насколько ответ выделяется среди других блюд."
            },
        )
        if (candidates.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                candidates.forEach { c -> CandidateChip(c, selected = vm.isOnPlate(c.food), showScore = !recognition.checkedParts) { vm.toggle(c.food) } }
            }
        }
        ExtrasRow(vm, recognition.extras, looking = s.looking)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onSearch("") }, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(PlateIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Найти блюдо")
            }
            OutlinedButton(onClick = onRetake, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(PlateIcons.Camera, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Переснять")
            }
        }
    }

    NanoCard(
        vm.nano,
        isOnPlate = vm::isOnPlate,
        onAsk = vm::askNano,
        onToggle = vm::toggle,
        onTakeAll = vm::takeAll,
        onSearch = onSearch,
        plateEmpty = vm.items.isEmpty(),
        onRecheck = vm::recheckNano,
    )

    vm.items.forEach { item -> PlateItemCard(item, onRemove = { vm.remove(item) }) }

    if (vm.items.isNotEmpty()) PlateTotal(vm, onSave)
    OnDeviceNote("Распознано за ${fmt1(s.millis / 1000.0)} с. Массу порции модель не видит — проверьте граммы.")
}

/** Итог тарелки, приём пищи и кнопка записи. */
@Composable
internal fun PlateTotal(vm: PhotoViewModel, onSave: () -> Unit) {
    run {
        val total = vm.items
        SectionCard {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("Итого", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val parts = total.map { it.kcal to Spread.photo(it.food) }
                    Text("${fmtApprox(total.sumOf { it.kcal }, Spread.ofSum(parts))} ккал", style = MaterialTheme.typography.headlineMedium)
                    // По фото не видно ни масла в сковороде, ни точной порции — честнее показать вилку.
                    Spread.range(parts)?.let { r ->
                        Text(
                            "вероятно ${fmtInt(r.first)}–${fmtInt(r.last)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                MacroLegendInline(total.sumOf { it.protein }, total.sumOf { it.fat }, total.sumOf { it.carbs })
            }
            Spacer(Modifier.height(12.dp))
            MealChoice(vm.meal, { vm.meal = it })
        }
        Button(
            onClick = onSave,
            enabled = total.isNotEmpty() && total.all { it.g > 0 },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Добавить в дневник") }
    }
}

/** «Ещё на снимке»: блюда, найденные в частях кадра. Пока ищем — тихая строка, а не крутилка. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtrasRow(vm: PhotoViewModel, extras: List<FoodCandidate>, looking: Boolean) {
    val phase = when {
        looking -> ExtrasPhase.Looking
        extras.isNotEmpty() -> ExtrasPhase.Found
        else -> ExtrasPhase.None
    }
    AnimatedContent(
        targetState = phase,
        transitionSpec = {
            (fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60)) togetherWith fadeOut(tween(PorciaMotion.SHORT)))
                .using(SizeTransform(clip = false))
        },
        label = "extras",
    ) { p ->
        Column {
            when (p) {
                ExtrasPhase.Looking -> {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        NoteText("Смотрим, что ещё на тарелке…")
                    }
                }
                ExtrasPhase.Found -> {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Ещё на снимке",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        extras.forEach { c -> CandidateChip(c, selected = vm.isOnPlate(c.food), showScore = false) { vm.toggle(c.food) } }
                    }
                }
                ExtrasPhase.None -> Unit
            }
        }
    }
}

private enum class ExtrasPhase { Looking, Found, None }

@Composable
private fun CandidateChip(c: FoodCandidate, selected: Boolean, showScore: Boolean = true, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.height(40.dp),
        leadingIcon = when {
            selected -> {
                { Icon(PlateIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
            }
            // Подсказка «ещё на снимке» без процента: плюс показывает, что её можно положить на тарелку.
            !showScore -> {
                { Icon(PlateIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp)) }
            }
            else -> null
        },
        label = {
            Text(c.food.name)
            if (showScore) {
                Spacer(Modifier.width(6.dp))
                Text(
                    "${(c.score * 100).roundToInt().coerceAtLeast(1)}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

private val multipliers = listOf(0.5, 1.0, 1.5, 2.0)

@Composable
private fun PlateItemCard(item: PlateItem, onRemove: () -> Unit) {
    val food = item.food
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(food.name, style = MaterialTheme.typography.titleMedium)
                NoteText(
                    if (food.isGeneric) {
                        "Средние значения для такого блюда · ${fmtKcal(food.kcal100)} на 100 г"
                    } else {
                        "Порция ${fmtInt(food.portionGrams)} г · ${fmtKcal(food.kcal100)} на 100 г"
                    },
                )
            }
            IconButton(onClick = onRemove) {
                Icon(PlateIcons.Close, contentDescription = "Убрать «${food.name}»")
            }
        }
        Spacer(Modifier.height(8.dp))
        val selected = multipliers.firstOrNull { abs(roundPortion(food.portionGrams * it) - item.g) < 0.5 }
        SegmentedChoice(
            options = multipliers,
            selected = selected ?: -1.0,
            label = { m -> if (m == 1.0) "Порция" else "×" + fmt1(m) },
            onSelect = { m -> item.grams = fmtInt(roundPortion(food.portionGrams * m)).replace(" ", "") },
        )
        Spacer(Modifier.height(8.dp))
        // Граммы во всю ширину, итог — строкой ниже: на узком экране макросы не ломаются в столбик.
        GramField(item.grams, { item.grams = it }, Modifier.fillMaxWidth(), start = food.portionGrams, foodName = food.name, serving = food.portionGrams)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${fmtApprox(item.kcal, Spread.photo(food))} ккал", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            MacroLegendInline(item.protein, item.fat, item.carbs)
        }
    }
}
