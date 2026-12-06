package app.porcia.ui.photo

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.ImageTools
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.remote.AiException
import app.porcia.data.remote.FoodItem
import app.porcia.ui.components.ErrorMessage
import app.porcia.ui.components.MacroLegendInline
import app.porcia.ui.components.MealChoice
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKcal
import app.porcia.ui.parseNumber
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

@Stable
class EditableItem(val source: FoodItem) {
    var name by mutableStateOf(source.name)
    var grams by mutableStateOf(fmtInt(source.grams).replace(" ", ""))
    var included by mutableStateOf(true)

    private val factor get() = (parseNumber(grams) ?: 0.0) / source.grams.coerceAtLeast(1.0)
    val kcal get() = source.kcal * factor
    val protein get() = source.protein * factor
    val fat get() = source.fat * factor
    val carbs get() = source.carbs * factor
}

sealed interface PhotoState {
    data object Pick : PhotoState
    data class Working(val file: File?, val message: String) : PhotoState
    data class Result(val file: File, val confidence: String, val comment: String) : PhotoState
    data class Failed(val file: File?, val message: String, val needsKey: Boolean) : PhotoState
}

class PhotoViewModel(private val container: AppContainer, private val day: LocalDate, meal: Meal) : ViewModel() {
    var state by mutableStateOf<PhotoState>(PhotoState.Pick)
        private set
    var hint by mutableStateOf("")
    var meal by mutableStateOf(meal)
    val items = mutableStateListOf<EditableItem>()
    private var lastBase64: String? = null
    private var lastFile: File? = null

    fun onPhoto(context: android.content.Context, uri: Uri) = viewModelScope.launch {
        state = PhotoState.Working(null, "Готовим фото…")
        try {
            val photo = ImageTools.prepare(context, uri, "food")
            lastBase64 = photo.base64
            lastFile = photo.file
            analyze()
        } catch (e: Exception) {
            state = PhotoState.Failed(null, "Не удалось открыть фото. Попробуйте другое.", needsKey = false)
        }
    }

    fun retry() = viewModelScope.launch { analyze() }

    private suspend fun analyze() {
        val b64 = lastBase64 ?: return
        val file = lastFile
        state = PhotoState.Working(file, "Распознаём блюда — обычно это 10–30 секунд")
        try {
            val result = container.claude.analyzeFood(b64, hint)
            items.clear()
            items += result.items.filter { it.grams > 0 }.map { EditableItem(it) }
            state = PhotoState.Result(file!!, result.confidence, result.comment)
        } catch (e: AiException) {
            state = PhotoState.Failed(file, e.message.orEmpty(), needsKey = e.message.orEmpty().contains("API-ключ"))
        }
    }

    fun addItem() {
        items += EditableItem(FoodItem("", 100.0, 0.0, 0.0, 0.0, 0.0))
    }

    suspend fun save() {
        val file = (state as? PhotoState.Result)?.file
        val entries = items.filter { it.included && it.name.isNotBlank() && (parseNumber(it.grams) ?: 0.0) > 0 }.map {
            FoodEntryEntity(
                epochDay = day.toEpochDay(),
                meal = meal,
                name = it.name.trim(),
                grams = parseNumber(it.grams) ?: 0.0,
                kcal = it.kcal,
                protein = it.protein,
                fat = it.fat,
                carbs = it.carbs,
                source = FoodSource.PHOTO,
                photoPath = file?.absolutePath,
            )
        }
        container.diary.addAll(entries)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoScreen(vm: PhotoViewModel, onBack: () -> Unit, onDone: () -> Unit, onOpenProfile: () -> Unit) {
    val context = LocalContext.current
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) vm.onPhoto(context, uri)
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
        if (uri != null) vm.onPhoto(context, uri)
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Еда по фото") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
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
                PhotoState.Pick -> {
                    SectionCard {
                        Text(
                            "Сфотографируйте тарелку сверху или под небольшим углом, чтобы были видны все блюда. " +
                                "Вилка или ладонь в кадре помогут точнее оценить порцию.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(
                            value = vm.hint,
                            onValueChange = { vm.hint = it.take(200) },
                            label = { Text("Уточнение (необязательно)") },
                            supportingText = { Text("Например: «борщ со сметаной, тарелка 350 г»") },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { cameraPermission.launch(Manifest.permission.CAMERA) },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) {
                            Icon(Icons.Outlined.PhotoCamera, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Сфотографировать")
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Выбрать из галереи")
                        }
                        if (permissionDenied) {
                            Spacer(Modifier.height(12.dp))
                            ErrorMessage("Без доступа к камере можно выбрать готовое фото из галереи.")
                        }
                    }
                    NoteText(
                        "Фото отправляется в Claude (Anthropic) только для распознавания. " +
                            "Результат — оценка: проверьте граммовку перед добавлением.",
                    )
                }

                is PhotoState.Working -> {
                    s.file?.let { PhotoPreview(it) }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(s.message, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                is PhotoState.Failed -> {
                    s.file?.let { PhotoPreview(it) }
                    ErrorMessage(s.message)
                    if (s.needsKey) {
                        Button(onClick = onOpenProfile, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Text("Открыть профиль")
                        }
                    } else if (s.file != null) {
                        Button(onClick = { vm.retry() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Text("Повторить")
                        }
                    }
                    OutlinedButton(
                        onClick = { cameraPermission.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("Другое фото") }
                }

                is PhotoState.Result -> ResultContent(vm, s, onSave = {
                    scope.launch {
                        vm.save()
                        onDone()
                    }
                })
            }
        }
    }
}

@Composable
private fun PhotoPreview(file: File) {
    AsyncImage(
        model = file,
        contentDescription = "Ваше фото",
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(MaterialTheme.shapes.large),
    )
}

@Composable
private fun ResultContent(vm: PhotoViewModel, s: PhotoState.Result, onSave: () -> Unit) {
    PhotoPreview(s.file)
    val confidence = when (s.confidence) {
        "high" -> "высокая"
        "medium" -> "средняя"
        else -> "низкая"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AssistChip(onClick = {}, label = { Text("Уверенность: $confidence") })
    }
    if (s.comment.isNotBlank()) NoteText(s.comment)

    if (vm.items.isEmpty()) {
        ErrorMessage("Еда на фото не найдена. Попробуйте другой снимок или добавьте блюдо вручную.")
    }

    SectionCard(title = "Что на тарелке") {
        vm.items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(checked = item.included, onCheckedChange = { item.included = it })
                Column(Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = item.name,
                        onValueChange = { item.name = it },
                        label = { Text("Блюдо") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(140.dp)) {
                            NumberField("Масса", item.grams, { item.grams = it }, suffix = "г", decimal = false)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(fmtKcal(item.kcal), style = MaterialTheme.typography.titleSmall)
                            MacroLegendInline(item.protein, item.fat, item.carbs)
                        }
                    }
                }
            }
        }
        TextButton(onClick = vm::addItem) { Text("Добавить блюдо") }
    }

    val total = vm.items.filter { it.included }
    SectionCard {
        Text("Итого", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(fmtKcal(total.sumOf { it.kcal }), style = MaterialTheme.typography.headlineMedium)
        MacroLegendInline(total.sumOf { it.protein }, total.sumOf { it.fat }, total.sumOf { it.carbs })
        Spacer(Modifier.height(12.dp))
        Text("Приём пищи", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        MealChoice(vm.meal, { vm.meal = it })
    }
    Button(
        onClick = onSave,
        enabled = total.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) { Text("Добавить в дневник") }
}
