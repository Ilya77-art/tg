package app.porcia.ui.food

import kotlinx.coroutines.flow.first
import app.porcia.ui.theme.heavyFling
import app.porcia.ui.sheet.sheetShared
import app.porcia.ui.sheet.SheetNavIcon
import app.porcia.ui.sheet.sheetBarColors
import app.porcia.ui.sheet.sheetBarInsets
import app.porcia.ui.components.GramField
import app.porcia.domain.food.portion
import app.porcia.ui.components.SkeletonCard
import androidx.compose.material.icons.outlined.Inventory2
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.ScreenTitle
import android.Manifest
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import app.porcia.data.ImageTools
import app.porcia.data.PhotoException
import app.porcia.domain.food.LabelField
import app.porcia.domain.food.LabelParser
import app.porcia.domain.food.LabelReading
import app.porcia.domain.food.Allergens
import app.porcia.domain.food.IngredientsFound
import app.porcia.domain.food.IngredientsText
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import androidx.annotation.VisibleForTesting
import app.porcia.domain.food.Nutrient
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.plural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.getValue
import app.porcia.container
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import app.porcia.ui.theme.LocalPlateColors
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.food.Nutrients
import app.porcia.domain.food.Additive
import app.porcia.domain.food.AdditiveBook
import app.porcia.domain.food.HarmInput
import app.porcia.domain.food.HarmScore
import app.porcia.domain.food.HarmScoring
import app.porcia.domain.food.ProductComposition
import app.porcia.domain.food.Recipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import app.porcia.data.remote.BarcodeLookup
import app.porcia.ui.components.ErrorMessage
import app.porcia.ui.components.KeyValueRow
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.MealChoice
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

/** Оценка вредности продукта: считается после загрузки карточки, состав может подгружаться из сети. */
sealed interface ProductAnalysis {
    data object Loading : ProductAnalysis
    data class Ready(
        val composition: ProductComposition?,
        val harm: HarmScore,
        val book: AdditiveBook,
        /** Состав должен быть в Open Food Facts, но сеть не ответила. */
        val offline: Boolean,
    ) : ProductAnalysis
}

sealed interface ProductState {
    data object Loading : ProductState
    data class Ready(val product: ProductEntity) : ProductState
    /** Форма продукта: новый, не найденный по коду или редактирование. */
    data class Form(val id: String, val reason: String?) : ProductState
}

class ProductViewModel(
    private val container: AppContainer,
    internal val day: LocalDate,
    meal: Meal,
    private val productId: String?,
    private val barcode: String?,
) : ViewModel() {
    var state by mutableStateOf<ProductState>(ProductState.Loading)
        private set
    var meal by mutableStateOf(meal)
    var grams by mutableStateOf("100")
    var lookupError by mutableStateOf<String?>(null)
        private set

    // Поля формы продукта
    var name by mutableStateOf("")
    var brand by mutableStateOf("")
    var kcal by mutableStateOf("")
    var protein by mutableStateOf("")
    var fat by mutableStateOf("")
    var carbs by mutableStateOf("")
    var serving by mutableStateOf("")
    var sugar by mutableStateOf("")
    var fiber by mutableStateOf("")
    var satFat by mutableStateOf("")
    var salt by mutableStateOf("")
    var showErrors by mutableStateOf(false)

    /** Значения с этикетки, которые стоит проверить: поле → причина. Правка поля снимает отметку. */
    var doubts by mutableStateOf<Map<LabelField, String>>(emptyMap())
        private set

    /** Разброс примерных цифр, подставленных по названию ([Spread]); пока калории не правили и не сняли с этикетки. */
    private var guessSpread: Double? = null
    var labelScan by mutableStateOf<LabelScan>(LabelScan.Idle)
        private set

    /** Снимок состава: в форме и на карточке продукта, у которого состава нет. */
    var ingredientsScan by mutableStateOf<IngredientsScan>(IngredientsScan.Idle)
        private set

    /** Оценка вредности по форме — пока состав вводят или читают с фото. */
    var preview by mutableStateOf<HarmScore?>(null)
        private set

    var analysis by mutableStateOf<ProductAnalysis>(ProductAnalysis.Loading)
        private set

    /** Открытая карточка добавки. */
    var openAdditive by mutableStateOf<Additive?>(null)

    /** Текст состава в форме. */
    var ingredients by mutableStateOf("")

    /** Продукт и состав до правки: оценку Open Food Facts оставляем, если цифры не меняли. */
    private var baseProduct: ProductEntity? = null
    private var baseComposition: ProductComposition? = null

    /** Нутриенты продукта до правки (витамины из Open Food Facts не теряем при исправлении БЖУ). */
    private var baseMicros: Nutrients = Nutrients.EMPTY

    /** Поиск похожего продукта по названию — для кода, которого нет в базах. */
    var finderQuery by mutableStateOf("")
    var finder by mutableStateOf<SimilarState>(SimilarState.Idle)
        private set
    var picked by mutableStateOf<SimilarFood?>(null)
        private set
    private var finderJob: Job? = null

    /** Код не нашёлся или нашлось только название: показываем поиск похожего. */
    val showFinder: Boolean get() = barcode != null && state is ProductState.Form && productId == null

    /** Мерка руки под рост из профиля: порция «ладонью», когда весов нет. */
    var handScale by mutableStateOf(1.0)
        private set

    var dayReport by mutableStateOf<app.porcia.domain.food.NutrientReport?>(null)
        private set
    var focus by mutableStateOf<Nutrient?>(null)
        private set
    fun focusOn(value: Nutrient?) {
        focus = value
        viewModelScope.launch { container.profileStore.focus(value?.key) }
    }

    init {
        viewModelScope.launch {
            focus = container.profileStore.focusNutrient.first()?.let { Nutrient.forKey(it) }
            val profile = container.userProfile.first()?.takeIf { it.age >= 18 } ?: return@launch
            val energy = app.porcia.domain.NutritionCalculator.plan(profile).tdee.toDouble()
            val norms = app.porcia.domain.food.NutrientNorms.forPerson(profile.sex,profile.age,energy)
            container.diary.entries(day).collectLatest { entries ->
                dayReport = withContext(Dispatchers.Default) {
                    app.porcia.domain.food.NutrientAnalysis.report(entries.map {
                        app.porcia.domain.food.NutrientIntake(it.epochDay,it.kcal,it.micros)
                    },norms)
                }
            }
        }
        load()
        watchPreview()
        viewModelScope.launch {
            handScale = app.porcia.domain.food.HandPortions.scale(container.profileStore.profile.first()?.heightCm)
        }
    }

    /** Пересчитываем оценку, когда в форме меняется состав или цифры (с паузой, чтобы не на каждую букву). */
    @OptIn(FlowPreview::class)
    private fun watchPreview() = viewModelScope.launch {
        snapshotFlow {
            if (state is ProductState.Form && ingredients.isNotBlank()) {
                listOf(name, ingredients, kcal, protein, fat, carbs, sugar, fiber, satFat, salt)
            } else {
                null
            }
        }.debounce(300).collectLatest { form ->
            preview = if (form == null) null else runCatching { formHarm() }.getOrNull()
        }
    }

    private suspend fun formHarm(): HarmScore {
        val book = container.additiveBook()
        val c = formComposition()
        return withContext(Dispatchers.Default) {
            HarmScoring.score(
                HarmInput(
                    name.trim().ifEmpty { "Продукт" },
                    parseNumber(kcal) ?: 0.0,
                    parseNumber(protein) ?: 0.0,
                    parseNumber(fat) ?: 0.0,
                    parseNumber(carbs) ?: 0.0,
                    formMicros(),
                    c,
                ),
                book,
            )
        }
    }

    /** Состав из формы: текст не меняли — всё из Open Food Facts; меняли — разбираем текст заново. */
    private fun formComposition(): ProductComposition {
        val text = ingredients.trim().replace(Regex("\\s+"), " ")
        val base = baseComposition
        return if (base != null && text == base.ingredients.orEmpty()) base else typedComposition(text, base)
    }

    private fun formMicros(): Nutrients = baseMicros.replaced(
        Nutrient.SUGARS to parseNumber(sugar),
        Nutrient.FIBER to parseNumber(fiber),
        Nutrient.SAT_FAT to parseNumber(satFat),
        Nutrient.SODIUM to parseNumber(salt)?.let { it * 1000 / LabelParser.SALT_PER_SODIUM },
    )

    fun load() = viewModelScope.launch {
        lookupError = null
        state = ProductState.Loading
        when {
            barcode != null -> when (val r = container.diary.lookupBarcode(barcode)) {
                is BarcodeLookup.Found -> ready(r.product)
                is BarcodeLookup.Partial -> partial(r)
                BarcodeLookup.NotFound -> state = ProductState.Form(
                    barcode,
                    if (isStoreCode(barcode)) {
                        "Это внутренний код магазина — так магазины метят весовые товары и свою выпечку, таких кодов " +
                            "нет ни в одной базе. Найдите продукт поиском или перепишите цифры с этикетки."
                    } else {
                        "Кода $barcode нет ни в офлайн-базе, ни в Open Food Facts. Найдите продукт по названию, " +
                            "сфотографируйте таблицу на упаковке или перепишите цифры — продукт сохранится под этим кодом " +
                            "и в следующий раз найдётся сразу."
                    },
                )
                is BarcodeLookup.Failed -> {
                    lookupError = r.message
                    state = ProductState.Form(barcode, "Пока нет связи, можно найти похожий продукт в справочнике приложения.")
                }
            }
            productId != null && productId.startsWith("label:") -> {
                val code = productId.removePrefix("label:")
                val saved = container.diary.product(code)
                val label = withContext(Dispatchers.IO) { container.barcodes.lookup(code) }
                when {
                    saved != null -> ready(saved)
                    label != null -> partial(BarcodeLookup.Partial(code, label.name, label.brand, label.servingGrams,
                        composition = ProductComposition.decode(label.composition)))
                    else -> state = ProductState.Form(code, "Заполните данные с упаковки")
                }
            }
            productId != null -> container.diary.product(productId)?.let { ready(it) }
                ?: run { state = ProductState.Form(newId(), null) }
            else -> state = ProductState.Form(newId(), null)
        }
    }

    /**
     * В базе только название: заполняем форму им и примерным КБЖУ похожих продуктов. Примерные цифры
     * отмечены как сомнительные — человек сверит их с этикеткой или сфотографирует таблицу.
     */
    private fun partial(r: BarcodeLookup.Partial) {
        name = r.name
        // В карточках бывает бренд, повторяющий название («халва»), — такой не нужен.
        brand = r.brand?.takeUnless { b ->
            val w = b.trim().lowercase()
            w == r.name.trim().lowercase() || w == r.name.trim().lowercase().substringBefore(' ')
        }.orEmpty()
        serving = r.servingGrams?.let { fmt1(it) }.orEmpty()
        baseComposition = r.composition
        ingredients = r.composition?.ingredients.orEmpty()
        val g = r.estimate
        if (g != null) {
            guessSpread = g.spread
            kcal = fmt1(g.kcal)
            protein = fmt1(g.protein)
            fat = fmt1(g.fat)
            carbs = fmt1(g.carbs)
            doubts = mapOf(
                LabelField.ENERGY to "Примерно: медиана ${fmtInt(g.products.toDouble())} продуктов «${g.basis}»",
                LabelField.PROTEIN to "Примерно",
                LabelField.FAT to "Примерно",
                LabelField.CARBS to "Примерно",
            )
        }
        // Название есть — сразу ищем такие же продукты с цифрами: у них КБЖУ точнее медианы.
        finderQuery = NameQuery.of(r.name)
        findSimilar()
        state = ProductState.Form(
            r.barcode,
            if (g != null) {
                "В базе есть только название этого продукта, без КБЖУ. Подставили типичные цифры похожих продуктов " +
                    "(«${g.basis}») — сверьте их с этикеткой или сфотографируйте таблицу."
            } else {
                "В базе есть только название этого продукта, без КБЖУ. Сфотографируйте таблицу на упаковке или " +
                    "перепишите цифры — в следующий раз продукт найдётся сразу."
            },
        )
    }

    fun findSimilar() {
        val q = finderQuery.trim()
        if (q.length < 2) return
        finderJob?.cancel()
        finderJob = viewModelScope.launch {
            searchSimilar(container, q, (state as? ProductState.Form)?.id ?: barcode) { finder = it }
        }
    }

    /**
     * Подставить КБЖУ похожего продукта. Название берём, только если его ещё нет; состав не переносим —
     * у другого продукта он свой. Подставленные цифры отмечены, чтобы их сверили с упаковкой.
     */
    fun useSimilar(item: SimilarFood) {
        picked = item
        if (name.isBlank()) name = item.name
        kcal = fmt1(item.kcal)
        protein = fmt1(item.protein)
        fat = fmt1(item.fat)
        carbs = fmt1(item.carbs)
        val m = Nutrients.decode(item.micros)
        val from = "Взято у «${item.name}»"
        val marks = mutableMapOf(
            LabelField.ENERGY to "$from — сверьте с упаковкой",
            LabelField.PROTEIN to from,
            LabelField.FAT to from,
            LabelField.CARBS to from,
        )
        m[Nutrient.SUGARS]?.let { sugar = fieldText(it); marks[LabelField.SUGAR] = from }
        m[Nutrient.FIBER]?.let { fiber = fieldText(it); marks[LabelField.FIBER] = from }
        m[Nutrient.SAT_FAT]?.let { satFat = fieldText(it); marks[LabelField.SAT_FAT] = from }
        m[Nutrient.SODIUM]?.let { salt = fieldText(it * LabelParser.SALT_PER_SODIUM / 1000); marks[LabelField.SALT] = from }
        doubts = doubts + marks
        showErrors = false
    }

    private fun ready(p: ProductEntity) {
        grams = fmtInt(p.servingGrams ?: 100.0).replace(" ", "")
        state = ProductState.Ready(p)
        analyze(p)
    }

    /** Состав (из базы или Open Food Facts) и оценка вредности. */
    private fun analyze(p: ProductEntity, refresh: Boolean = false) = viewModelScope.launch {
        analysis = ProductAnalysis.Loading
        val book = container.additiveBook()
        val c = container.diary.composition(p, refresh)?.takeUnless { it.isEmpty }
        val offline = c == null && p.composition == null && p.source == ProductSource.OPEN_FOOD_FACTS &&
            p.barcode?.all(Char::isDigit) == true
        val harm = withContext(Dispatchers.Default) {
            HarmScoring.score(HarmInput(p.name, p.kcal100, p.protein100, p.fat100, p.carbs100, Nutrients.decode(p.micros), c), book)
        }
        analysis = ProductAnalysis.Ready(c, harm, book, offline)
    }

    fun retryComposition() {
        (state as? ProductState.Ready)?.product?.let { analyze(it, refresh = true) }
    }

    fun edit() {
        val p = (state as? ProductState.Ready)?.product ?: return
        name = p.name
        brand = p.brand.orEmpty()
        kcal = fmt1(p.kcal100)
        protein = fmt1(p.protein100)
        fat = fmt1(p.fat100)
        carbs = fmt1(p.carbs100)
        serving = p.servingGrams?.let { fmt1(it) }.orEmpty()
        val m = Nutrients.decode(p.micros)
        baseMicros = m
        baseProduct = p
        baseComposition = (analysis as? ProductAnalysis.Ready)?.composition ?: ProductComposition.decode(p.composition)
        ingredients = baseComposition?.ingredients.orEmpty()
        sugar = m[Nutrient.SUGARS]?.let(::fieldText).orEmpty()
        fiber = m[Nutrient.FIBER]?.let(::fieldText).orEmpty()
        satFat = m[Nutrient.SAT_FAT]?.let(::fieldText).orEmpty()
        salt = m[Nutrient.SODIUM]?.let { fieldText(it * LabelParser.SALT_PER_SODIUM / 1000) }.orEmpty()
        doubts = emptyMap()
        labelScan = LabelScan.Idle
        state = ProductState.Form(p.id, null)
    }

    /** Подставить прочитанное с этикетки в форму и отметить сомнительное. */
    @VisibleForTesting
    internal fun applyLabel(r: LabelReading): LabelScan.Done {
        r.values.forEach { (f, v) -> setField(f, fieldText(v.value)) }
        if (LabelField.ENERGY in r.values) guessSpread = null
        doubts = r.values.filterValues { it.doubtful }.mapValues { it.value.doubt.orEmpty() }
        if (serving.isBlank()) r.servingGrams?.let { serving = fieldText(it) }
        return LabelScan.Done(r.values.size, doubts.size, r.notes).also { labelScan = it }
    }

    fun field(f: LabelField): String = when (f) {
        LabelField.ENERGY -> kcal
        LabelField.PROTEIN -> protein
        LabelField.FAT -> fat
        LabelField.CARBS -> carbs
        LabelField.SUGAR -> sugar
        LabelField.FIBER -> fiber
        LabelField.SAT_FAT -> satFat
        LabelField.SALT -> salt
    }

    fun setField(f: LabelField, v: String) {
        when (f) {
            LabelField.ENERGY -> kcal = v
            LabelField.PROTEIN -> protein = v
            LabelField.FAT -> fat = v
            LabelField.CARBS -> carbs = v
            LabelField.SUGAR -> sugar = v
            LabelField.FIBER -> fiber = v
            LabelField.SAT_FAT -> satFat = v
            LabelField.SALT -> salt = v
        }
        if (f in doubts) doubts = doubts - f
    }

    /**
     * Фото таблицы «Пищевая ценность»: цифры подставляются в форму, сомнительные — отмечаются.
     * Если на снимке виден и состав (слово «Состав»), он попадает в поле состава, когда оно пустое.
     */
    fun readLabel(context: Context, uri: Uri) = viewModelScope.launch {
        labelScan = LabelScan.Reading
        labelScan = try {
            val bitmap = ImageTools.decode(context.applicationContext, uri, LABEL_SIDE)
            val scan = container.labelReader.read(bitmap)
            val r = scan.label
            val withIngredients = scan.ingredients?.takeIf { ingredients.isBlank() }?.also {
                ingredients = typedText(it)
                ingredientsScan = IngredientsScan.Done(it)
            }
            if (!r.usable) {
                LabelScan.Failed(
                    "Не получилось прочитать таблицу. Снимите её ближе и ровно, при хорошем свете и без бликов — " +
                        "или введите цифры вручную." +
                        if (withIngredients != null) " Состав со снимка прочитали — он ниже." else "",
                )
            } else {
                applyLabel(r).let { done ->
                    if (withIngredients != null) done.copy(notes = done.notes + "Состав тоже прочитали — проверьте его ниже.") else done
                }.also { labelScan = it }
            }
        } catch (e: PhotoException) {
            LabelScan.Failed(e.message ?: "Не удалось открыть фото.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LabelScan.Failed("Не удалось распознать текст на фото. Попробуйте ещё раз.")
        } catch (e: OutOfMemoryError) {
            LabelScan.Failed(NO_MEMORY)
        } catch (e: LinkageError) {
            // Сбой нативной библиотеки распознавания: сообщаем, а не закрываем приложение.
            LabelScan.Failed(NO_READER)
        }
    }

    /**
     * Фото состава: читаем русский текст на телефоне и разбираем, как состав из базы. В форме — в поле
     * «Состав»; на карточке продукта — сохраняем в продукт и пересчитываем оценку.
     */
    fun readIngredients(context: Context, uri: Uri) = viewModelScope.launch {
        ingredientsScan = IngredientsScan.Reading
        ingredientsScan = try {
            val bitmap = ImageTools.decode(context.applicationContext, uri, LABEL_SIDE)
            val found = container.labelReader.readIngredients(bitmap).ingredients
            if (found == null) {
                IngredientsScan.Failed(
                    "Не нашли состав на фото. Снимите список ингредиентов ближе и ровно, при хорошем свете и без бликов — " +
                        "или перепишите его вручную.",
                )
            } else {
                applyIngredients(found)
                IngredientsScan.Done(found)
            }
        } catch (e: PhotoException) {
            IngredientsScan.Failed(e.message ?: "Не удалось открыть фото.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            IngredientsScan.Failed("Не удалось распознать текст на фото. Попробуйте ещё раз.")
        } catch (e: OutOfMemoryError) {
            IngredientsScan.Failed(NO_MEMORY)
        } catch (e: LinkageError) {
            IngredientsScan.Failed(NO_READER)
        }
    }

    @VisibleForTesting
    internal fun showIngredientsResult(found: IngredientsFound) {
        ingredientsScan = IngredientsScan.Done(found)
    }

    @VisibleForTesting
    internal suspend fun applyIngredients(found: IngredientsFound) {
        when (val s = state) {
            is ProductState.Form -> ingredients = typedText(found)
            is ProductState.Ready -> {
                val p = s.product
                val old = (analysis as? ProductAnalysis.Ready)?.composition ?: ProductComposition.decode(p.composition)
                val read = found.composition()
                val c = (old ?: ProductComposition()).copy(
                    ingredients = read.ingredients,
                    allergens = ((old?.allergens ?: emptyList()) + read.allergens).distinct(),
                    traces = ((old?.traces ?: emptyList()) + read.traces).distinct(),
                )
                container.diary.keepProduct(p)
                container.diary.setComposition(p.id, c)
                val updated = p.copy(composition = c.encode())
                state = ProductState.Ready(updated)
                analyze(updated)
            }
            ProductState.Loading -> Unit
        }
    }

    val nameError get() = if (showErrors && name.isBlank()) "Введите название" else null
    val kcalError get() = if (showErrors && parseNumber(kcal)?.takeIf { it in 0.0..950.0 } == null) "От 0 до 950 ккал" else null

    fun saveForm() = viewModelScope.launch {
        val form = state as? ProductState.Form ?: return@launch
        val k = parseNumber(kcal)?.takeIf { it in 0.0..950.0 }
        if (name.isBlank() || k == null) {
            showErrors = true
            return@launch
        }
        val p0 = ProductEntity(
            id = form.id,
            name = name.trim(),
            brand = brand.trim().ifEmpty { null },
            kcal100 = k,
            protein100 = parseNumber(protein) ?: 0.0,
            fat100 = parseNumber(fat) ?: 0.0,
            carbs100 = parseNumber(carbs) ?: 0.0,
            servingGrams = parseNumber(serving)?.takeIf { it > 0 },
            source = ProductSource.USER,
            micros = formMicros().encode(),
            // Цифры остались примерными (медиана похожих) — запись из них тоже будет «≈».
            spread = guessSpread.takeIf { LabelField.ENERGY in doubts } ?: 0.0,
        )
        val p = p0.copy(composition = editedComposition(p0)?.encode())
        container.diary.saveProduct(p)
        showErrors = false
        doubts = emptyMap()
        labelScan = LabelScan.Idle
        ready(p)
    }

    /**
     * Состав после правки. Текст не меняли — оставляем всё из Open Food Facts; меняли цифры — свою букву
     * Nutri-Score пересчитаем сами; меняли текст — добавки и NOVA ищем заново по новому тексту.
     */
    private fun editedComposition(p: ProductEntity): ProductComposition? {
        val old = baseProduct
        val sameNumbers = old != null && old.kcal100 == p.kcal100 && old.protein100 == p.protein100 &&
            old.fat100 == p.fat100 && old.carbs100 == p.carbs100 && old.micros == p.micros
        val c = formComposition()
        val result = if (sameNumbers) c else c.copy(nutriScore = null, nutriScoreValue = null)
        return result.takeUnless { it.isEmpty }
    }

    /**
     * Записать в дневник и вернуться. Работает в viewModelScope: запись не оборвётся, если экран
     * закроют, а onDone (переход назад) всегда вызывается на главном потоке.
     */
    fun addToDiary(onDone: () -> Unit) = viewModelScope.launch {
        val p = (state as? ProductState.Ready)?.product ?: return@launch
        val g = parseNumber(grams)?.takeIf { it in 0.1..10000.0 } ?: return@launch
        container.diary.log(p.portion(day.toEpochDay(), meal, g))
        container.diary.touchProduct(p.id)
        onDone()
    }

    private fun newId() = ProductEntity.CUSTOM_PREFIX + UUID.randomUUID()

    private companion object {
        /** Мелкий шрифт таблицы: берём фото крупнее, чем для еды. */
        const val LABEL_SIDE = 2400
        private const val NO_MEMORY = "Телефону не хватило памяти на это фото. Закройте другие приложения и попробуйте ещё раз."
        private const val NO_READER = "Распознавание текста не запустилось на этом телефоне. Введите данные вручную."
    }
}

sealed interface LabelScan {
    data object Idle : LabelScan
    data object Reading : LabelScan
    data class Done(val filled: Int, val doubtful: Int, val notes: List<String>) : LabelScan
    data class Failed(val message: String) : LabelScan
}

/** Состав для поля формы: текст и «Может содержать: …», если на снимке были следы аллергенов. */
internal fun typedText(found: IngredientsFound): String =
    found.ingredients + (found.traces?.let { " Может содержать $it." } ?: "")

/**
 * Состав из текста формы: аллергены и следы ищем по тексту. Добавки, NOVA и метки Open Food Facts
 * относятся к старому тексту — при новом тексте их находит оценка заново.
 */
internal fun typedComposition(text: String, base: ProductComposition?): ProductComposition {
    val found = IngredientsText.typed(text)
    val ingredientsText = found?.ingredients ?: text
    return (base ?: ProductComposition()).copy(
        ingredients = text.ifEmpty { null },
        additives = emptyList(),
        nova = null,
        novaMarkers = emptyList(),
        ingredientTags = emptyList(),
        analysis = emptyList(),
        allergens = ((base?.allergens ?: emptyList()) + Allergens.find(ingredientsText)).distinct(),
        traces = ((base?.traces ?: emptyList()) + (found?.traces?.let(Allergens::find) ?: emptyList())).distinct(),
    )
}

sealed interface IngredientsScan {
    data object Idle : IngredientsScan
    data object Reading : IngredientsScan
    data class Done(val found: IngredientsFound) : IngredientsScan
    data class Failed(val message: String) : IngredientsScan
}

/** Число для поля формы: без пробелов-разделителей, до двух знаков после запятой. */
internal fun fieldText(v: Double): String {
    val r = Math.round(v * 100) / 100.0
    val s = if (r == Math.rint(r)) r.toLong().toString() else r.toString()
    return s.replace('.', ',')
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProductScreen(
    vm: ProductViewModel,
    onBack: () -> Unit,
    onAdded: () -> Unit,
    onAdditives: (() -> Unit)? = null,
    onEditRecipe: ((String) -> Unit)? = null,
    onCompare: ((String) -> Unit)? = null,
    /** Ключ строки поиска, из которой открыли карточку: её картинка и название перелетают в шапку. */
    share: String? = null,
) {
    val context = LocalContext.current
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }
    // Что снимаем: таблицу пищевой ценности или состав — от этого зависит, как читать снимок.
    var shotOfIngredients by rememberSaveable { mutableStateOf(false) }
    fun readShot(uri: Uri) = if (shotOfIngredients) vm.readIngredients(context, uri) else vm.readLabel(context, uri)
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) readShot(uri)
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val uri = ImageTools.newCameraUri(context)
            cameraUri = uri
            takePicture.launch(uri)
        } else {
            permissionDenied = true
        }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) readShot(uri)
    }
    val shoot = { ingredients: Boolean ->
        shotOfIngredients = ingredients
        permissionDenied = false
        cameraPermission.launch(Manifest.permission.CAMERA)
    }
    val pick = { ingredients: Boolean ->
        shotOfIngredients = ingredients
        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (vm.state) {
                            is ProductState.Form -> "Продукт"
                            else -> "Добавить продукт"
                        },
                        style = ScreenTitle,
                    )
                },
                navigationIcon = { SheetNavIcon(onBack) },
                windowInsets = sheetBarInsets(),
                colors = sheetBarColors(),
                actions = {
                    (vm.state as? ProductState.Ready)?.product?.let { p ->
                        if (onCompare != null) {
                            IconButton(onClick = { onCompare(p.id) }) {
                                Icon(PlateIcons.Compare, contentDescription = "Сравнить с другим продуктом")
                            }
                        }
                        // Блюдо по рецепту правят в редакторе рецепта: цифры на 100 г считаются из ингредиентов.
                        val recipe = p.recipe != null && onEditRecipe != null
                        IconButton(onClick = { if (recipe) onEditRecipe?.invoke(p.id) else vm.edit() }) {
                            Icon(PlateIcons.Pencil, contentDescription = if (recipe) "Изменить рецепт" else "Исправить данные продукта")
                        }
                    }
                },
            )
        },
        bottomBar = {
            (vm.state as? ProductState.Ready)?.let { s -> AddBar(vm, s.product, onAdded) }
        },
    ) { padding ->
        val bar = vm.state is ProductState.Ready
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (bar) Modifier else Modifier.imePadding())
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = vm.state) {
                ProductState.Loading -> {
                    SkeletonCard(label = "Ищем продукт")
                    Text(
                        "Ищем продукт…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                is ProductState.Ready -> {
                    val p = s.product
                    val recipe = remember(p.recipe) { Recipe.decode(p.recipe)?.takeUnless { it.isEmpty } }
                    SectionCard {
                        Text(
                            p.name,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = if (share != null) Modifier.sheetShared("name-$share", text = true) else Modifier,
                        )
                        p.brand?.let { NoteText(it) }
                        Spacer(Modifier.height(12.dp))
                        Text("Ваша порция", style = MaterialTheme.typography.labelLarge)
                        GramField(vm.grams, { vm.grams = it }, Modifier.fillMaxWidth(), start = p.servingGrams ?: 100.0, foodName = p.name, serving = p.servingGrams)
                        val g = parseNumber(vm.grams) ?: 0.0
                        val f = g / 100.0
                        Spacer(Modifier.height(8.dp))
                        Text(fmtKcal(p.kcal100 * f), style = MaterialTheme.typography.headlineMedium)
                        MacroLegendInline(p.protein100 * f, p.fat100 * f, p.carbs100 * f)
                        Spacer(Modifier.height(12.dp))
                        if (recipe != null) {
                            PortionChips(recipe, vm.grams) { vm.grams = it }
                        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val presets = listOfNotNull(p.servingGrams) + listOf(50.0, 100.0, 150.0, 200.0)
                            presets.distinct().forEach { g ->
                                val text = fmtInt(g).replace(" ", "")
                                FilterChip(
                                    selected = vm.grams == text,
                                    onClick = { vm.grams = text },
                                    label = { Text(if (g == p.servingGrams) "Порция $text г" else "$text г") },
                                )
                            }
                        }
                        if (recipe == null) HandChips(p, vm.handScale, vm.grams) { vm.grams = it }
                        Text("Приём пищи", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        MealChoice(vm.meal, { vm.meal = it })
                        var planning by rememberSaveable(p.id) { mutableStateOf(false) }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { planning = true }, enabled = g in 0.1..10000.0, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Запланировать на другие дни")
                        }
                        if (planning) {
                            val portion = app.porcia.data.db.PlannedFood.from(p, vm.day.toEpochDay(), vm.meal)
                            app.porcia.ui.diary.PortionSheet(
                                portion.copy(grams = g.takeIf { it in 0.1..10000.0 } ?: portion.grams),
                                dismiss = { planning = false },
                            ) {
                                planning = false
                                android.widget.Toast.makeText(context, "Добавлено в меню недели", android.widget.Toast.LENGTH_SHORT).show()
                                onBack()
                            }
                        }
                    }
                    PortionInsightsCard(p.id, parseNumber(vm.grams), remember(p.micros) { Nutrients.decode(p.micros) },
                        vm.dayReport, vm.focus, vm::focusOn)
                    SectionCard {
                        val code = p.barcode
                        // Пришли из строки поиска — картинка и название перелетают оттуда сюда.
                        val photo = if (share != null) Modifier.sheetShared("photo-$share") else Modifier
                        if (code != null) ProductPhoto(code, photo) else DishPhoto(p, photo)
                        p.barcode?.let { NoteText("Штрихкод $it") }
                        Spacer(Modifier.height(12.dp))
                        Text("На 100 г", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        KeyValueRow("Калории", fmtKcal(p.kcal100))
                        KeyValueRow("Белки", "${fmt1(p.protein100)} г")
                        KeyValueRow("Жиры", "${fmt1(p.fat100)} г")
                        KeyValueRow("Углеводы", "${fmt1(p.carbs100)} г")
                        val m = Nutrients.decode(p.micros)
                        m[Nutrient.SUGARS]?.let { KeyValueRow("в т. ч. сахара", "${fieldText(it)} г") }
                        m[Nutrient.FIBER]?.let { KeyValueRow("Клетчатка", "${fieldText(it)} г") }
                        m[Nutrient.SAT_FAT]?.let { KeyValueRow("Насыщенные жиры", "${fieldText(it)} г") }
                        m[Nutrient.SODIUM]?.let { KeyValueRow("Соль", "${fieldText(it * LabelParser.SALT_PER_SODIUM / 1000)} г") }
                        if (recipe != null) {
                            if (p.id.startsWith("custom:catalog:region_")) NoteText("Пример домашнего рецепта. Вода учтена в выходе блюда. Уточните ингредиенты и вес после готовки.")
                            NoteText("Рецепт · ${recipe.portionCount} ${plural(recipe.portionCount, "порция", "порции", "порций")} по ${fmtInt(recipe.portionGrams)} г")
                        }
                        if (p.source == ProductSource.USDA) {
                            NoteText("USDA FoodData Central · данные производителя. Сверьте с упаковкой.")
                        }
                        if (p.source == ProductSource.OPEN_FOOD_FACTS) {
                            NoteText("Данные внесли покупатели. Их можно сверить с упаковкой и исправить.")
                        }
                    }
                    // Оценка вредности — для покупного; у домашнего блюда нет ни состава с упаковки, ни добавок.
                    if (recipe == null) {
                        when (val a = vm.analysis) {
                            ProductAnalysis.Loading -> SkeletonCard(label = "Оцениваем состав")
                            is ProductAnalysis.Ready -> HarmSummaryCard(a.harm)
                        }
                    }
                    if (recipe != null) RecipeIngredientsCard(recipe, onEdit = onEditRecipe?.let { { it(p.id) } })
                    (vm.analysis as? ProductAnalysis.Ready)?.takeIf { recipe == null && it.composition?.ingredients.isNullOrBlank() && !it.offline }?.let {
                        SectionCard(title = "Состав не указан", icon = PlateIcons.Leaf, hue = LocalHues.current.sage) {
                            NoteText(
                                "Если есть упаковка, сфотографируйте список ингредиентов. " +
                                    "Текст можно проверить перед сохранением.",
                            )
                            Spacer(Modifier.height(12.dp))
                            IngredientsShot(
                                scan = vm.ingredientsScan,
                                permissionDenied = permissionDenied && shotOfIngredients,
                                onCamera = { shoot(true) },
                                onGallery = { pick(true) },
                            )
                        }
                    }
                    (vm.analysis as? ProductAnalysis.Ready)?.takeIf { recipe == null }?.let { a ->
                        HarmBreakdownCard(a.harm, onAdditive = { vm.openAdditive = it }, offline = a.offline, onRetry = vm::retryComposition)
                        CompositionCard(a.composition, a.book, onAdditive = { vm.openAdditive = it }, onEdit = vm::edit)
                        AdditivesCard(a.harm.additives, onAdditive = { vm.openAdditive = it })
                        if (onAdditives != null) OutlinedButton(onClick = onAdditives, modifier = Modifier.fillMaxWidth()) {
                            Text("Справочник Е-добавок")
                        }
                        NoteText(
                            "Состав, добавки и группа NOVA — из Open Food Facts (ODbL) или с упаковки; оценки добавок — EFSA, МАИР, ВОЗ.",
                            Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }

                is ProductState.Form -> {
                    vm.lookupError?.let {
                        ErrorMessage(it)
                        OutlinedButton(onClick = { vm.load() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                            Text("Повторить поиск")
                        }
                    }
                    s.reason?.let { NoteText(it) }
                    if (vm.showFinder) {
                        FinderCard(
                            query = vm.finderQuery,
                            onQuery = { vm.finderQuery = it },
                            state = vm.finder,
                            picked = vm.picked,
                            onSearch = vm::findSimilar,
                            onPick = vm::useSimilar,
                            barcode = s.id.takeIf { id -> id.all(Char::isDigit) },
                        )
                    }
                    LabelCard(
                        scan = vm.labelScan,
                        permissionDenied = permissionDenied && !shotOfIngredients,
                        onCamera = { shoot(false) },
                        onGallery = { pick(false) },
                    )
                    SectionCard(title = "Данные с упаковки", icon = Icons.Outlined.Inventory2, hue = LocalHues.current.saffron) {
                        OutlinedTextField(
                            value = vm.name,
                            onValueChange = { vm.name = it.take(120) },
                            label = { Text("Название") },
                            isError = vm.nameError != null,
                            supportingText = vm.nameError?.let { { Text(it) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = vm.brand,
                            onValueChange = { vm.brand = it.take(60) },
                            label = { Text("Производитель (необязательно)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("На 100 г", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(8.dp))
                        LabelNumber(vm, LabelField.ENERGY, "Калории", "ккал", error = vm.kcalError)
                        LabelNumber(vm, LabelField.PROTEIN, "Белки", "г")
                        LabelNumber(vm, LabelField.FAT, "Жиры", "г")
                        LabelNumber(vm, LabelField.CARBS, "Углеводы", "г")
                        Spacer(Modifier.height(4.dp))
                        Text("Если есть на упаковке", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LabelNumber(vm, LabelField.SUGAR, "Сахара", "г", Modifier.weight(1f))
                            LabelNumber(vm, LabelField.FIBER, "Клетчатка", "г", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LabelNumber(vm, LabelField.SAT_FAT, "Насыщ. жиры", "г", Modifier.weight(1f))
                            LabelNumber(vm, LabelField.SALT, "Соль", "г", Modifier.weight(1f))
                        }
                        NumberField(
                            "Порция (необязательно)",
                            vm.serving,
                            { vm.serving = it },
                            suffix = "г",
                            helper = "Масса упаковки или обычной порции",
                        )
                    }
                    SectionCard(title = "Состав", icon = PlateIcons.Leaf, hue = LocalHues.current.sage) {
                        NoteText("Снимите состав на упаковке — прочитаем его, найдём добавки и аллергены, оценим степень обработки.")
                        Spacer(Modifier.height(12.dp))
                        IngredientsShot(
                            scan = vm.ingredientsScan,
                            permissionDenied = permissionDenied && shotOfIngredients,
                            onCamera = { shoot(true) },
                            onGallery = { pick(true) },
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = vm.ingredients,
                            onValueChange = { vm.ingredients = it.take(3000) },
                            label = { Text("Состав (необязательно)") },
                            placeholder = { Text("Например: молоко, сахар, загуститель E407…") },
                            minLines = 3,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    vm.preview?.let { harm ->
                        HarmSummaryCard(harm)
                        NoteText(
                            "Оценка по тому, что сейчас в форме: исправите состав или цифры — пересчитаем.",
                            Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    Button(onClick = { vm.saveForm() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Сохранить продукт")
                    }
                }
            }
        }
    }
    vm.openAdditive?.let { a -> AdditiveSheet(a, onDismiss = { vm.openAdditive = null }, onOpenBook = onAdditives) }
}

/** Поле формы, связанное с этикеткой: сомнительное значение выделено, правка снимает выделение. */
@Composable
private fun LabelNumber(
    vm: ProductViewModel,
    field: LabelField,
    label: String,
    suffix: String,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    NumberField(
        label,
        vm.field(field),
        { vm.setField(field, it) },
        modifier,
        suffix = suffix,
        error = error,
        warning = vm.doubts[field],
    )
}

/** Фото таблицы «Пищевая ценность» вместо ручного ввода. */
@Composable
private fun LabelCard(scan: LabelScan, permissionDenied: Boolean, onCamera: () -> Unit, onGallery: () -> Unit) {
    SectionCard(title = "Сфотографировать этикетку", icon = PlateIcons.Camera, hue = LocalHues.current.clay) {
        NoteText("Снимите таблицу «Пищевая ценность» — калории, белки, жиры и углеводы подставятся сами, а сомнительные цифры мы выделим.")
        Spacer(Modifier.height(12.dp))
        val busy = scan is LabelScan.Reading
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onCamera, enabled = !busy, modifier = Modifier.weight(1f).height(48.dp)) {
                Icon(PlateIcons.Camera, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Снять")
            }
            OutlinedButton(onClick = onGallery, enabled = !busy, modifier = Modifier.weight(1f).height(48.dp)) {
                Text("Из галереи")
            }
        }
        if (permissionDenied) {
            NoteText("Без доступа к камере можно выбрать фото этикетки из галереи.", Modifier.padding(top = 8.dp))
        }
        when (scan) {
            LabelScan.Idle -> Unit
            LabelScan.Reading -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Читаем этикетку…", style = MaterialTheme.typography.bodyMedium)
            }
            is LabelScan.Done -> {
                val filled = "Подставили ${scan.filled} ${plural(scan.filled, "значение", "значения", "значений")}."
                val doubt = if (scan.doubtful > 0) {
                    " ${scan.doubtful} ${plural(scan.doubtful, "выделено", "выделены", "выделены")} цветом — сверьте с упаковкой."
                } else {
                    " Сверьте с упаковкой перед сохранением."
                }
                Text(filled + doubt, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                scan.notes.forEach { NoteText(it, Modifier.padding(top = 4.dp)) }
            }
            is LabelScan.Failed -> ErrorMessage(scan.message, Modifier.padding(top = 12.dp))
        }
    }
}

/** Кнопки «Снять состав» / «Из галереи» и ход чтения. */
@Composable
private fun IngredientsShot(scan: IngredientsScan, permissionDenied: Boolean, onCamera: () -> Unit, onGallery: () -> Unit) {
    val busy = scan is IngredientsScan.Reading
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onCamera, enabled = !busy, modifier = Modifier.weight(1f).height(48.dp)) {
            Icon(PlateIcons.Camera, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Снять")
        }
        OutlinedButton(onClick = onGallery, enabled = !busy, modifier = Modifier.weight(1f).height(48.dp)) {
            Text("Из галереи")
        }
    }
    if (permissionDenied) {
        NoteText("Без доступа к камере можно выбрать фото состава из галереи.", Modifier.padding(top = 8.dp))
    }
    when (scan) {
        IngredientsScan.Idle -> Unit
        IngredientsScan.Reading -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text("Читаем состав — несколько секунд…", style = MaterialTheme.typography.bodyMedium)
        }
        is IngredientsScan.Done -> {
            val c = scan.found.composition()
            val allergens = (c.allergens + c.traces).distinct().map(ProductComposition::allergenTitle)
            Text(
                "Прочитали состав" + if (allergens.isNotEmpty()) ", аллергены: ${allergens.joinToString(", ").lowercase()}." else ".",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
            NoteText(
                if (scan.found.headerFound) {
                    "Мелкий шрифт иногда читается с ошибкой — сверьте текст с упаковкой."
                } else {
                    "Слова «Состав» на снимке не нашли — взяли весь текст. Сверьте его с упаковкой."
                },
                Modifier.padding(top = 4.dp),
            )
        }
        is IngredientsScan.Failed -> ErrorMessage(scan.message, Modifier.padding(top = 12.dp))
    }
}

/**
 * Главное действие закреплено внизу: оценка вредности и состав сдвигают кнопку за край экрана,
 * а добавить продукт нужно в любой момент. Поднимается над клавиатурой, пока вводят массу.
 */
@Composable
private fun AddBar(vm: ProductViewModel, p: ProductEntity, onAdded: () -> Unit) {
    val grams = parseNumber(vm.grams) ?: 0.0
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding().navigationBarsPadding()) {
            HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            Button(
                onClick = { vm.addToDiary(onAdded) },
                enabled = grams in 0.1..10000.0,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).height(52.dp),
            ) {
                Text(if (grams > 0) "Добавить в дневник · ${fmtKcal(p.kcal100 * grams / 100.0)}" else "Добавить в дневник")
            }
        }
    }
}

/**
 * Внутренние коды магазинов: EAN-13 с префиксом 20–29 (весовой товар, своя выпечка). GS1 отдаёт эти
 * префиксы под коды внутри магазина, поэтому их нет ни в одной общей базе.
 */
/**
 * Фото упаковки из Open Food Facts: скачивается один раз по штрихкоду и хранится на телефоне.
 * Нет фото или нет интернета — карточка просто без картинки.
 */
@Composable
private fun ProductPhoto(barcode: String, modifier: Modifier = Modifier) {
    val pictures = androidx.compose.ui.platform.LocalContext.current.container.pictures
    val file by androidx.compose.runtime.produceState(pictures.cachedProduct(barcode), barcode) {
        if (value == null) value = pictures.product(barcode)
    }
    val f = file ?: return
    coil3.compose.AsyncImage(
        model = f,
        contentDescription = "Фото упаковки",
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        modifier = modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(androidx.compose.ui.graphics.Color.White)
            .padding(8.dp),
    )
    Spacer(Modifier.height(12.dp))
}

internal fun isStoreCode(code: String): Boolean = code.length == 13 && code[0] == '2' && code.all { it in '0'..'9' }

/**
 * Без весов — меркой руки: «Ладонь ≈ 110 г», «Кулак ≈ 190 г». Граммы — по типу продукта и
 * росту из профиля (рука растёт вместе с человеком). Под чипами — как мерить выбранной меркой.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HandChips(p: ProductEntity, scale: Double, grams: String, onGrams: (String) -> Unit) {
    val hands = remember(p.id, p.name, scale) {
        app.porcia.domain.food.HandPortions.suggest(p.name, p.kcal100, p.protein100, p.fat100, p.carbs100, scale)
    }
    if (hands.isEmpty()) return
    Spacer(Modifier.height(10.dp))
    Text("Без весов", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    var chosen by remember(p.id) { mutableStateOf<app.porcia.domain.food.HandPortions.Hand?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        hands.forEach { (hand, g) ->
            val text = fmtInt(g).replace(" ", "").replace("\u00A0", "")
            FilterChip(
                selected = grams == text && chosen == hand,
                onClick = {
                    chosen = hand
                    onGrams(text)
                },
                label = { Text("${hand.title} ≈ $text г") },
            )
        }
    }
    chosen?.takeIf { c -> hands.any { it.first == c && fmtInt(it.second).replace(" ", "").replace("\u00A0", "") == grams } }?.let {
        NoteText("${it.title}: ${it.hint}. Это оценка — весы точнее.")
    }
}

/** Порции блюда по рецепту: ½, 1, 1½, 2 — с граммами, чтобы было видно, сколько это на весах. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortionChips(recipe: Recipe, grams: String, onGrams: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0.5 to "½ порции", 1.0 to "1 порция", 1.5 to "1½ порции", 2.0 to "2 порции").forEach { (k, label) ->
            val g = (recipe.portionGrams * k).let(Math::round).toDouble()
            if (g <= 0) return@forEach
            val text = fmtInt(g).replace(" ", "").replace("\u00A0", "")
            FilterChip(
                selected = grams == text,
                onClick = { onGrams(text) },
                label = { Text("$label · $text г") },
            )
        }
    }
}

/** Из чего блюдо: ингредиенты с граммами и калориями, вес до и после готовки. */
@Composable
private fun RecipeIngredientsCard(recipe: Recipe, onEdit: (() -> Unit)?) {
    SectionCard(title = "Из чего", icon = PlateIcons.Pot, hue = LocalHues.current.clay) {
        recipe.ingredients.forEach { i ->
            KeyValueRow("${i.name} · ${fmtInt(i.grams)} г", fmtKcal(i.kcal))
        }
        HorizontalDivider(color = LocalPlateColors.current.rowDivider, modifier = Modifier.padding(vertical = 4.dp))
        KeyValueRow("Сырые продукты", "${fmtInt(recipe.rawGrams)} г")
        recipe.cookedGrams?.let { KeyValueRow("Готовое блюдо", "${fmtInt(it)} г") }
        cookNote(recipe)?.let { NoteText(it) }
        if (onEdit != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onEdit, modifier = Modifier.height(48.dp)) { Text("Изменить рецепт") }
        }
    }
}
