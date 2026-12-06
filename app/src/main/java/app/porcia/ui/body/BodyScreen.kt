package app.porcia.ui.body

import android.Manifest
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.ImageTools
import app.porcia.data.PreparedPhoto
import app.porcia.data.StoredProfile
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.remote.AiException
import app.porcia.data.remote.BodyAnalysis
import app.porcia.data.remote.BodyContext
import app.porcia.domain.BodyFatCalculator
import app.porcia.domain.BodyFatEstimate
import app.porcia.domain.BodyFatMethod
import app.porcia.domain.MethodEstimate
import app.porcia.domain.Sex
import app.porcia.domain.bmi
import app.porcia.ui.components.ErrorMessage
import app.porcia.ui.components.KeyValueRow
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmt1
import app.porcia.ui.fmtDate
import app.porcia.ui.fmtKg
import app.porcia.ui.parseNumber
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class BodyData(
    val profile: StoredProfile? = null,
    val currentWeight: Double? = null,
    val measurements: List<BodyMeasurementEntity> = emptyList(),
)

data class BodyResult(
    val estimate: BodyFatEstimate,
    val navy: Double?,
    val bmiValue: Double,
    val photo: BodyAnalysis?,
    val photoError: String?,
)

class BodyViewModel(private val container: AppContainer) : ViewModel() {
    val data: StateFlow<BodyData> = combine(
        container.profileStore.profile,
        container.body.latestWeight,
        container.body.measurements,
    ) { p, w, m -> BodyData(p, w?.weightKg, m) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BodyData())

    var weight by mutableStateOf("")
    var neck by mutableStateOf("")
    var waist by mutableStateOf("")
    var hip by mutableStateOf("")
    var photo by mutableStateOf<PreparedPhoto?>(null)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var result by mutableStateOf<BodyResult?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var prefilled = false

    fun prefill(d: BodyData) {
        if (prefilled || d.profile == null) return
        prefilled = true
        d.currentWeight?.let { weight = fmt1(it) }
        d.measurements.lastOrNull()?.let { m ->
            m.neckCm?.let { neck = fmt1(it) }
            m.waistCm?.let { waist = fmt1(it) }
            m.hipCm?.let { hip = fmt1(it) }
        }
    }

    fun onPhoto(context: Context, uri: Uri) = viewModelScope.launch {
        busy = "Готовим фото…"
        photo = runCatching { ImageTools.prepare(context, uri, "body") }.getOrNull()
        if (photo == null) error = "Не удалось открыть фото."
        busy = null
        result = null
    }

    fun removePhoto() {
        photo?.file?.delete()
        photo = null
        result = null
    }

    fun calculate() = viewModelScope.launch {
        error = null
        result = null
        val p = data.value.profile ?: return@launch
        val w = parseNumber(weight)?.takeIf { it in 30.0..300.0 }
        if (w == null) {
            error = "Укажите вес от 30 до 300 кг."
            return@launch
        }
        val n = parseNumber(neck)
        val wa = parseNumber(waist)
        val h = parseNumber(hip)
        val navy = if (n != null && wa != null) BodyFatCalculator.navy(p.sex, p.heightCm, n, wa, h) else null
        val bmiValue = BodyFatCalculator.deurenberg(p.sex, p.age, bmi(w, p.heightCm))

        var photoResult: BodyAnalysis? = null
        var photoError: String? = null
        photo?.let { ph ->
            busy = "Оцениваем фото — обычно 10–30 секунд"
            try {
                photoResult = container.claude.analyzeBody(ph.base64, BodyContext(p.sex, p.age, p.heightCm, w, wa))
            } catch (e: AiException) {
                photoError = e.message
            }
            busy = null
        }

        val parts = buildList {
            navy?.let { add(MethodEstimate(BodyFatMethod.NAVY, it)) }
            photoResult?.takeIf { it.percent in 3.0..60.0 && it.confidence != "low" }?.let {
                add(MethodEstimate(BodyFatMethod.PHOTO, it.percent))
            }
            add(MethodEstimate(BodyFatMethod.BMI, bmiValue))
        }
        val estimate = BodyFatCalculator.combine(p.sex, w, parts) ?: return@launch
        result = BodyResult(estimate, navy, bmiValue, photoResult, photoError)
    }

    suspend fun save() {
        val r = result ?: return
        val w = parseNumber(weight) ?: return
        container.body.addMeasurement(
            BodyMeasurementEntity(
                epochDay = LocalDate.now().toEpochDay(),
                weightKg = w,
                neckCm = parseNumber(neck),
                waistCm = parseNumber(waist),
                hipCm = parseNumber(hip),
                navyPercent = r.navy,
                bmiPercent = r.bmiValue,
                photoPercent = r.photo?.percent?.takeIf { it > 0 },
                finalPercent = r.estimate.percent,
                photoPath = photo?.file?.absolutePath,
                comment = r.photo?.comment,
            ),
        )
        photo = null
        result = null
    }

    fun delete(m: BodyMeasurementEntity) = viewModelScope.launch { container.body.deleteMeasurement(m) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BodyScreen(vm: BodyViewModel) {
    val data by vm.data.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var saveRequested by remember { mutableStateOf(false) }

    LaunchedEffect(data) { vm.prefill(data) }
    LaunchedEffect(saveRequested) {
        if (saveRequested) {
            vm.save()
            saveRequested = false
            snackbar.showSnackbar("Замер сохранён. Норма калорий пересчитана с учётом % жира.")
        }
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        cameraUri?.takeIf { ok }?.let { vm.onPhoto(context, it) }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val uri = ImageTools.newCameraUri(context)
            cameraUri = uri
            takePicture.launch(uri)
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.onPhoto(context, it) }
    }

    val profile = data.profile ?: return
    val female = profile.sex == Sex.FEMALE

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Состав тела") }) },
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
            data.measurements.lastOrNull()?.let { last ->
                val cat = BodyFatCalculator.category(profile.sex, last.finalPercent)
                SectionCard {
                    Text(
                        "Последний замер · ${fmtDate(LocalDate.ofEpochDay(last.epochDay))}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("${fmt1(last.finalPercent)} %", style = MaterialTheme.typography.displayMedium)
                    Text("${cat.title} уровень (${cat.range})", style = MaterialTheme.typography.titleSmall)
                    NoteText(cat.description)
                    Spacer(Modifier.height(8.dp))
                    val fat = last.weightKg * last.finalPercent / 100
                    KeyValueRow("Жировая масса", fmtKg(fat))
                    KeyValueRow("Безжировая масса", fmtKg(last.weightKg - fat))
                }
            }

            SectionCard(title = "Новый замер") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Вес", vm.weight, { vm.weight = it }, suffix = "кг")
                    NumberField("Шея", vm.neck, { vm.neck = it }, suffix = "см", helper = "Сразу под кадыком")
                    NumberField(
                        "Талия",
                        vm.waist,
                        { vm.waist = it },
                        suffix = "см",
                        helper = if (female) "В самом узком месте, на выдохе" else "На уровне пупка, на выдохе",
                    )
                    if (female) {
                        NumberField("Бёдра", vm.hip, { vm.hip = it }, suffix = "см", helper = "По самой выступающей точке ягодиц")
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { showGuide = !showGuide }
                        .semantics { stateDescription = if (showGuide) "раскрыто" else "свёрнуто" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Как измерять правильно", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Icon(if (showGuide) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                }
                AnimatedVisibility(showGuide) {
                    NoteText(
                        "Мягкой сантиметровой лентой, утром натощак, стоя расслабленно. Лента прилегает плотно, " +
                            "но не врезается в кожу. Измерьте 2 раза и возьмите среднее. " +
                            "Без замеров тоже можно — тогда оценка будет только по ИМТ и фото, она грубее.",
                    )
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text("Фото (необязательно)", style = MaterialTheme.typography.labelLarge)
                NoteText(
                    "В белье или спортивной одежде, в полный рост, анфас, при ровном свете. " +
                        "Фото отправляется в Claude (Anthropic) только для оценки и хранится на телефоне.",
                )
                Spacer(Modifier.height(8.dp))
                val ph = vm.photo
                if (ph == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { cameraPermission.launch(Manifest.permission.CAMERA) },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Icon(Icons.Outlined.PhotoCamera, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Камера")
                        }
                        OutlinedButton(
                            onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Галерея")
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = ph.file,
                            contentDescription = "Фото для оценки",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(96.dp).clip(MaterialTheme.shapes.medium),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text("Фото добавлено", modifier = Modifier.weight(1f))
                        IconButton(onClick = vm::removePhoto) {
                            Icon(Icons.Outlined.Close, contentDescription = "Убрать фото")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { vm.calculate() },
                    enabled = vm.busy == null,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Рассчитать % жира") }
            }

            vm.busy?.let {
                Row(
                    Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(it)
                }
            }
            vm.error?.let { ErrorMessage(it) }

            vm.result?.let { r ->
                ResultCard(r, profile.sex)
                Button(onClick = { saveRequested = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Сохранить замер")
                }
            }

            if (data.measurements.isNotEmpty()) {
                SectionCard(title = "История") {
                    data.measurements.reversed().forEachIndexed { i, m ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${fmt1(m.finalPercent)} %", style = MaterialTheme.typography.titleSmall)
                                NoteText(
                                    listOfNotNull(
                                        fmtDate(LocalDate.ofEpochDay(m.epochDay)),
                                        fmtKg(m.weightKg),
                                        m.waistCm?.let { "талия ${fmt1(it)} см" },
                                    ).joinToString(" · "),
                                )
                            }
                            IconButton(onClick = { vm.delete(m) }) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = "Удалить замер от ${fmtDate(LocalDate.ofEpochDay(m.epochDay))}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultCard(r: BodyResult, sex: Sex) {
    val e = r.estimate
    SectionCard(title = "Результат") {
        Text("${fmt1(e.percent)} %", style = MaterialTheme.typography.displayMedium)
        Text("Вероятный диапазон: ${fmt1(e.low)}–${fmt1(e.high)} %", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        Text("${e.category.title} уровень (${e.category.range})", style = MaterialTheme.typography.titleSmall)
        NoteText(e.category.description)
        Spacer(Modifier.height(8.dp))
        KeyValueRow("Жировая масса", fmtKg(e.fatMassKg))
        KeyValueRow("Безжировая масса", fmtKg(e.leanMassKg))

        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text("Из чего сложилась оценка", style = MaterialTheme.typography.labelLarge)
        e.parts.forEach { part ->
            KeyValueRow(part.method.title, "${fmt1(part.percent)} %", hint = part.method.description)
        }
        if (r.navy == null) {
            NoteText("Добавьте обхваты шеи и талии${if (sex == Sex.FEMALE) " и бёдер" else ""} — это самый точный из доступных методов.")
        }
        r.photo?.let { ph ->
            Spacer(Modifier.height(4.dp))
            if (ph.confidence == "low") {
                NoteText("Фото не учтено: по нему трудно оценить. ${ph.comment}")
            } else {
                NoteText("По фото: ${ph.visibleSigns} ${ph.comment}".trim())
            }
        }
        r.photoError?.let {
            Spacer(Modifier.height(4.dp))
            ErrorMessage("Фото не оценено: $it")
        }
        Spacer(Modifier.height(8.dp))
        NoteText("Это оценка для отслеживания динамики, а не медицинское измерение. Сравнивайте замеры, сделанные в одинаковых условиях.")
    }
}
