package app.porcia.ui.body

import app.porcia.domain.advice.AdviceAction
import app.porcia.domain.advice.AdvicePlace
import app.porcia.ui.components.NudgeCard
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Straighten
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.AnimatedNumber
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.appear
import app.porcia.ui.theme.ScreenTitle
import androidx.compose.ui.window.DialogProperties

import androidx.compose.ui.window.Dialog

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.porcia.data.ImageTools
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.domain.BodyFatCalculator
import app.porcia.domain.Sex
import app.porcia.domain.body.PhotoBodyEstimate
import app.porcia.ui.components.ErrorMessage
import app.porcia.ui.components.KeyValueRow
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.NumberField
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmt1
import app.porcia.ui.fmtDate
import app.porcia.ui.fmtInt
import app.porcia.ui.fmtKg
import app.porcia.ui.fmtShortDate
import app.porcia.domain.body.BodyShape
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BodyScreen(vm: BodyViewModel, onAction: (AdviceAction) -> Unit = {}) {
    val data by vm.data.collectAsStateWithLifecycle()
    val insights by vm.insights.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pending by rememberSaveable { mutableStateOf(BodySlot.FRONT) }

    LaunchedEffect(data) { vm.prefill(data) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        cameraUri?.takeIf { ok }?.let { vm.onPhoto(context, pending, it) }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val uri = ImageTools.newCameraUri(context)
            cameraUri = uri
            takePicture.launch(uri)
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.onPhoto(context, pending, it) }
    }

    val profile = data.profile ?: return
    val female = profile.sex == Sex.FEMALE

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Состав тела", style = ScreenTitle) }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            data.measurements.lastOrNull()?.let { LatestCard(it, profile.sex, Modifier.appear(0)) }
            val saved = data.measurements.mapNotNull { m -> BodyShape.decode(m.shape)?.let { m to it } }
            saved.lastOrNull()?.let { (m, latest) ->
                val before = saved.getOrNull(saved.size - 2)
                BodyModelCard(
                    title = "3D-модель · ${fmtShortDate(LocalDate.ofEpochDay(m.epochDay))}",
                    shape = latest,
                    previous = before?.second,
                    previousLabel = before?.first?.let { fmtShortDate(LocalDate.ofEpochDay(it.epochDay)) },
                    modifier = Modifier.appear(1),
                )
            }

            insights?.let { i ->
                // Процент жира уже на карточке замера выше — здесь ИМТ и талия.
                IndicatorsCard(i.report.indicators.filter { it.name != "Процент жира" }, Modifier.appear(2))
                i.report.at(AdvicePlace.BODY).forEachIndexed { n, a ->
                    // Замер делается здесь же, ниже, — кнопка «Сделать замер» не нужна.
                    NudgeCard(
                        a,
                        Modifier.appear(3 + n),
                        onAction = onAction.takeIf { a.action != AdviceAction.MEASURE },
                    )
                }
            }

            SectionCard(Modifier.appear(3), title = "Новый замер", icon = PlateIcons.Scale, hue = LocalHues.current.berry) {
                NumberField("Вес сегодня", vm.weight, { vm.weight = it }, suffix = "кг")
                NoteText("Дальше — фото, сантиметровая лента или и то и другое. Чем больше данных, тем точнее оценка.")
            }

            PhotoCard(
                vm = vm,
                heightCm = profile.heightCm,
                onCamera = { slot ->
                    pending = slot
                    cameraPermission.launch(Manifest.permission.CAMERA)
                },
                onGallery = { slot ->
                    pending = slot
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )

            vm.shape?.let { current ->
                val last = saved.lastOrNull()
                BodyModelCard(
                    title = "3D-модель по этим фото",
                    shape = current,
                    previous = last?.second,
                    previousLabel = last?.first?.let { fmtShortDate(LocalDate.ofEpochDay(it.epochDay)) },
                )
            }

            TapeCard(vm, female)

            Button(onClick = vm::calculate, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Рассчитать % жира")
            }
            vm.error?.let { ErrorMessage(it) }

            vm.result?.let { r ->
                ResultCard(r, profile.sex)
                Button(
                    onClick = {
                        scope.launch {
                            vm.save()
                            snackbar.showSnackbar("Замер сохранён. Норма калорий пересчитана с учётом % жира.")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Сохранить замер") }
            }

            if (data.measurements.isNotEmpty()) History(data.measurements, onDelete = vm::delete)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun LatestCard(last: BodyMeasurementEntity, sex: Sex, modifier: Modifier = Modifier) {
    val cat = BodyFatCalculator.category(sex, last.finalPercent)
    SectionCard(modifier) {
        Text(
            "Последний замер · ${fmtDate(LocalDate.ofEpochDay(last.epochDay))}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.Bottom) {
            AnimatedNumber(last.finalPercent, { "${fmt1(it)} %" }, style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.width(12.dp))
            Text(
                cat.title.lowercase() + " уровень",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        FatScale(sex, last.finalPercent)
        Spacer(Modifier.height(12.dp))
        NoteText(cat.description)
        Spacer(Modifier.height(4.dp))
        val fat = last.weightKg * last.finalPercent / 100
        KeyValueRow("Жировая масса", fmtKg(fat))
        KeyValueRow("Безжировая масса", fmtKg(last.weightKg - fat))
    }
}

/**
 * Шкала категорий ACE: пять отрезков, текущий выделен основным цветом, треугольник — где вы сейчас.
 * Под шкалой — границы категорий в процентах.
 */
@Composable
private fun FatScale(sex: Sex, percent: Double) {
    val bounds = if (sex == Sex.MALE) listOf(2.0, 6.0, 14.0, 18.0, 25.0, 40.0) else listOf(10.0, 14.0, 21.0, 25.0, 32.0, 47.0)
    val names = listOf("минимальный", "спортивный", "подтянутый", "средний", "повышенный")
    // Каждая категория — свой оттенок; текущая залита полностью, остальные — бледно.
    val h = LocalHues.current
    val zoneColors = listOf(h.berry.accent, h.mint.accent, h.sage.accent, h.saffron.accent, h.clay.accent)
    val marker = MaterialTheme.colorScheme.onSurface
    val reduced = LocalReducedMotion.current
    val gap = MaterialTheme.colorScheme.surfaceContainerLow
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val v = percent.coerceIn(bounds.first(), bounds.last())
    val current = (0 until 5).firstOrNull { v < bounds[it + 1] } ?: 4
    // Метка «въезжает» на своё место по шкале.
    val slide = remember { Animatable(if (reduced) v.toFloat() else bounds.first().toFloat()) }
    LaunchedEffect(v) {
        if (reduced) slide.snapTo(v.toFloat()) else slide.animateTo(v.toFloat(), spring(dampingRatio = 0.8f, stiffness = 90f))
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .semantics { contentDescription = "Шкала: ${fmt1(percent)} %, категория «${names[current]}»" },
    ) {
        val span = bounds.last() - bounds.first()
        fun x(p: Double) = ((p - bounds.first()) / span * size.width).toFloat()
        val barTop = 10.dp.toPx()
        val barH = 8.dp.toPx()
        for (i in 0 until 5) {
            val x0 = x(bounds[i])
            val x1 = x(bounds[i + 1])
            drawRoundRect(
                color = if (i == current) zoneColors[i] else zoneColors[i].copy(alpha = 0.28f),
                topLeft = Offset(x0, barTop),
                size = Size(x1 - x0, barH),
                cornerRadius = CornerRadius(barH / 2),
            )
            if (i > 0) {
                drawRect(gap, Offset(x0 - 1.dp.toPx(), barTop), Size(2.dp.toPx(), barH))
                val label = measurer.measure(fmtInt(bounds[i]), labelStyle)
                drawText(label, topLeft = Offset(x0 - label.size.width / 2f, barTop + barH + 3.dp.toPx()))
            }
        }
        val mx = x(slide.value.toDouble())
        val t = 6.dp.toPx()
        drawPath(
            Path().apply {
                moveTo(mx - t, 0f)
                lineTo(mx + t, 0f)
                lineTo(mx, barTop - 2.dp.toPx())
                close()
            },
            marker,
        )
    }
}

@Composable
private fun PhotoCard(
    vm: BodyViewModel,
    heightCm: Double,
    onCamera: (BodySlot) -> Unit,
    onGallery: (BodySlot) -> Unit,
) {
    var guide by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<File?>(null) }
    SectionCard(title = "По фото", icon = PlateIcons.Camera, hue = LocalHues.current.clay) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BodySlot.entries.forEach { slot ->
                PhotoSlot(
                    slot,
                    vm.slot(slot),
                    onCamera = { onCamera(slot) },
                    onGallery = { onGallery(slot) },
                    onClear = { vm.clear(slot) },
                    onOpen = { viewing = it },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        BodySlot.entries.forEach { slot ->
            (vm.slot(slot) as? SlotState.Problem)?.let {
                Spacer(Modifier.height(8.dp))
                ErrorMessage("${slot.title}: ${it.message}")
            }
        }

        val estimate = vm.photoEstimate
        if (vm.front is SlotState.Measured) {
            Spacer(Modifier.height(8.dp))
            if (estimate == null) {
                ErrorMessage("Обхваты по фото вышли неправдоподобными. Проверьте рост в профиле и переснимите.")
            } else {
                PhotoNumbers(estimate)
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { guide = !guide }
                .semantics { stateDescription = if (guide) "раскрыто" else "свёрнуто" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Как сфотографироваться", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Icon(if (guide) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        AnimatedVisibility(guide) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GuideLine("Вертикальный кадр в полный рост — от макушки до пяток. Телефон на уровне пояса, в 2–3 м.")
                GuideLine("Облегающая одежда или бельё, ровный однотонный фон, хороший свет.")
                GuideLine("Анфас: стопы на ширине плеч, руки отведены от корпуса на 20–30 см.")
                GuideLine("Боком: руки вытянуты вперёд или подняты, чтобы не закрывали живот и спину.")
                GuideLine("Масштаб считается по росту из профиля — ${fmtInt(heightCm)} см. Если он неточный, замер тоже будет неточным.")
            }
        }
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                Icons.Outlined.PhoneAndroid,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp).padding(top = 2.dp),
            )
            Spacer(Modifier.width(6.dp))
            NoteText("Замер считается на телефоне. Фото никуда не отправляется и хранится только в приложении.")
        }
    }
    viewing?.let { FullPhoto(it) { viewing = null } }
}

@Composable
private fun GuideLine(text: String) {
    Row {
        Text("•", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(14.dp))
        NoteText(text)
    }
}

@Composable
private fun PhotoNumbers(e: PhotoBodyEstimate) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${fmt1(e.percent)} %", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.width(8.dp))
                Text(
                    "жира по фото, ±${fmt1(e.errorPercent)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                e.neckCm?.let { Measure("Шея", it) }
                Measure("Талия", e.waistCm)
                e.hipCm?.let { Measure("Бёдра", it) }
            }
            if (!e.usedSide) {
                Spacer(Modifier.height(6.dp))
                NoteText("Глубина тела взята по типичным пропорциям. Снимок боком сделает оценку точнее.")
            }
        }
    }
}

@Composable
private fun Measure(name: String, cm: Double) {
    Column {
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("≈ ${fmtInt(cm)} см", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun PhotoSlot(
    slot: BodySlot,
    state: SlotState,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onClear: () -> Unit,
    onOpen: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier = modifier.aspectRatio(3f / 4f),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box {
            when (state) {
                SlotState.Empty -> Column(
                    Modifier.fillMaxSize().padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    SlotFigure(slot)
                    Spacer(Modifier.height(8.dp))
                    Text(slot.title, style = MaterialTheme.typography.titleSmall)
                    Text(slot.hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton(onClick = onCamera) {
                            Icon(Icons.Outlined.PhotoCamera, contentDescription = "${slot.title}: снять камерой")
                        }
                        FilledTonalIconButton(onClick = onGallery) {
                            Icon(Icons.Outlined.PhotoLibrary, contentDescription = "${slot.title}: выбрать из галереи")
                        }
                    }
                }

                is SlotState.Working -> {
                    state.file?.let { SlotImage(it, "${slot.title}: фото") }
                    Box(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.35f))
                            .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "${slot.title}: измеряем" },
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
                    }
                }

                is SlotState.Measured -> {
                    SlotImage(
                        state.overlay,
                        "${slot.title}: фото с линиями замеров",
                        Modifier.clickable(onClickLabel = "Открыть крупно") { onOpen(state.overlay) },
                    )
                    StatusPill(ok = true, text = "Измерено", modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                    ClearButton(slot, onClear, Modifier.align(Alignment.TopEnd))
                }

                is SlotState.Problem -> {
                    state.file?.let { SlotImage(it, "${slot.title}: фото") }
                    StatusPill(ok = false, text = "Не подошло", modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                    ClearButton(slot, onClear, Modifier.align(Alignment.TopEnd))
                }
            }
        }
    }
}

/** Контур человека — подсказка, как встать для этого снимка. */
@Composable
private fun SlotFigure(slot: BodySlot) {
    val color = MaterialTheme.colorScheme.outline
    Canvas(Modifier.size(width = 40.dp, height = 64.dp)) {
        val w = size.width
        val h = size.height
        val head = h * 0.08f
        drawCircle(color, head, Offset(w / 2, head + 1))
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        val body = Path()
        if (slot == BodySlot.FRONT) {
            body.moveTo(w / 2, head * 2 + 2); body.lineTo(w / 2, h * 0.6f) // корпус
            body.moveTo(w / 2, h * 0.27f); body.lineTo(w * 0.08f, h * 0.55f) // руки в стороны
            body.moveTo(w / 2, h * 0.27f); body.lineTo(w * 0.92f, h * 0.55f)
            body.moveTo(w / 2, h * 0.6f); body.lineTo(w * 0.3f, h) // ноги
            body.moveTo(w / 2, h * 0.6f); body.lineTo(w * 0.7f, h)
        } else {
            body.moveTo(w / 2, head * 2 + 2); body.lineTo(w / 2, h * 0.6f)
            body.moveTo(w / 2, h * 0.27f); body.lineTo(w * 0.95f, h * 0.3f) // руки вперёд
            body.moveTo(w / 2, h * 0.6f); body.lineTo(w / 2, h)
        }
        drawPath(body, color, style = stroke)
    }
}

@Composable
private fun SlotImage(file: File, description: String, modifier: Modifier = Modifier) {
    AsyncImage(
        model = file,
        contentDescription = description,
        contentScale = ContentScale.Crop,
        modifier = modifier.fillMaxSize(),
    )
}

/** Разметка замера во весь экран — проверить, где телефон нашёл шею, талию и бёдра. */
@Composable
private fun FullPhoto(file: File, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClickLabel = "Закрыть", onClick = onClose)) {
            AsyncImage(
                model = file,
                contentDescription = "Фото с линиями замеров",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = "Закрыть", tint = Color.White)
            }
        }
    }
}

@Composable
private fun StatusPill(ok: Boolean, text: String, modifier: Modifier = Modifier) {
    val bg = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    val fg = if (ok) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError
    Row(
        modifier.clip(CircleShape).background(bg).padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (ok) Icons.Outlined.Check else Icons.Outlined.WarningAmber, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@Composable
private fun ClearButton(slot: BodySlot, onClear: () -> Unit, modifier: Modifier) {
    IconButton(onClick = onClear, modifier = modifier) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, contentDescription = "${slot.title}: убрать фото", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun TapeCard(vm: BodyViewModel, female: Boolean) {
    var guide by remember { mutableStateOf(false) }
    SectionCard(title = "Сантиметровой лентой", icon = Icons.Outlined.Straighten, hue = LocalHues.current.saffron) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Шея", vm.neck, { vm.neck = it }, Modifier.weight(1f), suffix = "см")
                NumberField("Талия", vm.waist, { vm.waist = it }, Modifier.weight(1f), suffix = "см")
                if (female) NumberField("Бёдра", vm.hip, { vm.hip = it }, Modifier.weight(1f), suffix = "см")
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { guide = !guide }
                .semantics { stateDescription = if (guide) "раскрыто" else "свёрнуто" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Как измерять", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Icon(if (guide) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        AnimatedVisibility(guide) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GuideLine("Шея — сразу под кадыком, лента чуть наклонена вниз спереди.")
                GuideLine(if (female) "Талия — в самом узком месте, на выдохе." else "Талия — на уровне пупка, на выдохе.")
                if (female) GuideLine("Бёдра — по самой выступающей точке ягодиц.")
                GuideLine("Утром натощак, лента прилегает плотно, но не врезается. Измерьте дважды и возьмите среднее.")
            }
        }
    }
}

@Composable
private fun ResultCard(r: BodyResult, sex: Sex) {
    val e = r.estimate
    SectionCard(title = "Результат", icon = PlateIcons.Body, hue = LocalHues.current.sage) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${fmt1(e.percent)} %", style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.width(12.dp))
            Text(
                "${fmt1(e.low)}–${fmt1(e.high)} %",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        FatScale(sex, e.percent)
        Spacer(Modifier.height(12.dp))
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
        if (r.navy == null && r.photo == null) {
            NoteText(
                "Сейчас оценка только по ИМТ — она грубая. Добавьте фото или обхваты шеи и талии" +
                    "${if (sex == Sex.FEMALE) " и бёдер" else ""}.",
            )
        }
        Spacer(Modifier.height(8.dp))
        NoteText("Это оценка для отслеживания динамики, а не медицинское измерение. Сравнивайте замеры, сделанные в одинаковых условиях.")
    }
}

@Composable
private fun History(measurements: List<BodyMeasurementEntity>, onDelete: (BodyMeasurementEntity) -> Unit) {
    SectionCard(title = "История", icon = Icons.Outlined.History, hue = LocalHues.current.plum) {
        measurements.reversed().forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                val photo = m.photoPath?.let(::File)?.takeIf { it.exists() }
                if (photo != null) {
                    AsyncImage(
                        model = photo,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 36.dp, height = 48.dp).clip(MaterialTheme.shapes.small),
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("${fmt1(m.finalPercent)} %", style = MaterialTheme.typography.titleSmall)
                    NoteText(
                        listOfNotNull(
                            fmtDate(LocalDate.ofEpochDay(m.epochDay)),
                            fmtKg(m.weightKg),
                            m.waistCm?.let { "талия ${fmt1(it)} см" },
                        ).joinToString(" · "),
                    )
                    m.comment?.let { NoteText(it) }
                }
                IconButton(onClick = { onDelete(m) }) {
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
