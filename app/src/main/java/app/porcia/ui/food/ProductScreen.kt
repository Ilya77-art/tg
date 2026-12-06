package app.porcia.ui.food

import app.porcia.ui.theme.ScreenTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

sealed interface ProductState {
    data object Loading : ProductState
    data class Ready(val product: ProductEntity) : ProductState
    /** Форма продукта: новый, не найденный по коду или редактирование. */
    data class Form(val id: String, val reason: String?) : ProductState
}

class ProductViewModel(
    private val container: AppContainer,
    private val day: LocalDate,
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
    var showErrors by mutableStateOf(false)

    init {
        load()
    }

    fun load() = viewModelScope.launch {
        lookupError = null
        state = ProductState.Loading
        when {
            barcode != null -> when (val r = container.diary.lookupBarcode(barcode)) {
                is BarcodeLookup.Found -> ready(r.product)
                BarcodeLookup.NotFound -> state = ProductState.Form(
                    barcode,
                    "Этого кода ($barcode) нет в базе. Перепишите данные с упаковки — продукт сохранится, " +
                        "и в следующий раз найдётся сразу.",
                )
                is BarcodeLookup.Failed -> {
                    lookupError = r.message
                    state = ProductState.Form(barcode, null)
                }
            }
            productId != null -> container.diary.product(productId)?.let { ready(it) }
                ?: run { state = ProductState.Form(newId(), null) }
            else -> state = ProductState.Form(newId(), null)
        }
    }

    private fun ready(p: ProductEntity) {
        grams = fmtInt(p.servingGrams ?: 100.0).replace(" ", "")
        state = ProductState.Ready(p)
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
        state = ProductState.Form(p.id, null)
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
        val p = ProductEntity(
            id = form.id,
            name = name.trim(),
            brand = brand.trim().ifEmpty { null },
            kcal100 = k,
            protein100 = parseNumber(protein) ?: 0.0,
            fat100 = parseNumber(fat) ?: 0.0,
            carbs100 = parseNumber(carbs) ?: 0.0,
            servingGrams = parseNumber(serving)?.takeIf { it > 0 },
            source = ProductSource.USER,
        )
        container.diary.saveProduct(p)
        showErrors = false
        ready(p)
    }

    /**
     * Записать в дневник и вернуться. Работает в viewModelScope: запись не оборвётся, если экран
     * закроют, а onDone (переход назад) всегда вызывается на главном потоке.
     */
    fun addToDiary(onDone: () -> Unit) = viewModelScope.launch {
        val p = (state as? ProductState.Ready)?.product ?: return@launch
        val g = parseNumber(grams)?.takeIf { it > 0 } ?: return@launch
        val f = g / 100.0
        container.diary.add(
            FoodEntryEntity(
                epochDay = day.toEpochDay(),
                meal = meal,
                name = p.name,
                grams = g,
                kcal = p.kcal100 * f,
                protein = p.protein100 * f,
                fat = p.fat100 * f,
                carbs = p.carbs100 * f,
                source = if (p.barcode != null) FoodSource.BARCODE else FoodSource.MANUAL,
                barcode = p.barcode,
            ),
        )
        container.diary.touchProduct(p.id)
        onDone()
    }

    private fun newId() = ProductEntity.CUSTOM_PREFIX + UUID.randomUUID()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProductScreen(vm: ProductViewModel, onBack: () -> Unit, onAdded: () -> Unit) {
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
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    if (vm.state is ProductState.Ready) {
                        IconButton(onClick = vm::edit) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Исправить данные продукта")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = vm.state) {
                ProductState.Loading -> Row(
                    Modifier.fillMaxWidth().padding(32.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(16.dp))
                    Text("Ищем продукт…")
                }

                is ProductState.Ready -> {
                    val p = s.product
                    SectionCard {
                        Text(p.name, style = MaterialTheme.typography.titleLarge)
                        p.brand?.let { NoteText(it) }
                        p.barcode?.let { NoteText("Штрихкод $it") }
                        Spacer(Modifier.height(12.dp))
                        Text("На 100 г", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        KeyValueRow("Калории", fmtKcal(p.kcal100))
                        KeyValueRow("Белки", "${fmt1(p.protein100)} г")
                        KeyValueRow("Жиры", "${fmt1(p.fat100)} г")
                        KeyValueRow("Углеводы", "${fmt1(p.carbs100)} г")
                        if (p.source == ProductSource.OPEN_FOOD_FACTS) {
                            NoteText("Данные Open Food Facts. Если на упаковке другие цифры — нажмите карандаш и исправьте.")
                        }
                    }
                    SectionCard(title = "Сколько съели") {
                        NumberField("Масса", vm.grams, { vm.grams = it }, suffix = "г", decimal = false)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        val g = parseNumber(vm.grams) ?: 0.0
                        val f = g / 100.0
                        Spacer(Modifier.height(8.dp))
                        Text(fmtKcal(p.kcal100 * f), style = MaterialTheme.typography.headlineMedium)
                        MacroLegendInline(p.protein100 * f, p.fat100 * f, p.carbs100 * f)
                        Spacer(Modifier.height(12.dp))
                        Text("Приём пищи", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        MealChoice(vm.meal, { vm.meal = it })
                    }
                    Button(
                        onClick = { vm.addToDiary(onAdded) },
                        enabled = (parseNumber(vm.grams) ?: 0.0) > 0,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("Добавить в дневник") }
                }

                is ProductState.Form -> {
                    vm.lookupError?.let {
                        ErrorMessage(it)
                        OutlinedButton(onClick = { vm.load() }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                            Text("Повторить поиск")
                        }
                    }
                    s.reason?.let { NoteText(it) }
                    SectionCard(title = "Данные с упаковки") {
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
                        NumberField("Калории", vm.kcal, { vm.kcal = it }, suffix = "ккал", error = vm.kcalError)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField("Белки", vm.protein, { vm.protein = it }, Modifier.weight(1f), suffix = "г")
                            NumberField("Жиры", vm.fat, { vm.fat = it }, Modifier.weight(1f), suffix = "г")
                            NumberField("Углев.", vm.carbs, { vm.carbs = it }, Modifier.weight(1f), suffix = "г")
                        }
                        NumberField(
                            "Порция (необязательно)",
                            vm.serving,
                            { vm.serving = it },
                            suffix = "г",
                            helper = "Масса упаковки или обычной порции",
                        )
                    }
                    Button(onClick = { vm.saveForm() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Сохранить продукт")
                    }
                }
            }
        }
    }
}
