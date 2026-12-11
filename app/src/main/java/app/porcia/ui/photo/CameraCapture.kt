package app.porcia.ui.photo

import app.porcia.ui.components.PlateIcons
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.porcia.ui.sheet.CameraMode
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.pressScale
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private const val TAG = "CameraCapture"

/** Подсказка над видоискателем для каждого режима. */
internal fun CameraMode.hint(): String = when (this) {
    CameraMode.FOOD -> "Блюдо крупно, сверху, при дневном свете"
    CameraMode.MENU -> "Страницу меню целиком и ровно"
    CameraMode.RECEIPT -> "Чек целиком, с QR-кодом внизу"
}

/**
 * Камера сразу открыта: видоискатель на весь лист, большая кнопка спуска по центру внизу,
 * галерея — маленькой кнопкой у левого края. Над спуском — режимы «Еда · Меню · Чек».
 * Касание по кадру наводит резкость в этой точке.
 */
@Composable
internal fun CameraCapture(
    mode: CameraMode,
    onMode: (CameraMode) -> Unit,
    onClose: () -> Unit,
    onShot: (Uri) -> Unit,
    onGallery: () -> Unit,
    modifier: Modifier = Modifier,
    modes: List<CameraMode> = CameraMode.entries,
    /** Плашка под верхними кнопками: например, что модель распознавания ещё качается. */
    notice: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) { if (!granted && !asked) runCatching { permission.launch(Manifest.permission.CAMERA) } }

    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var torch by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<Offset?>(null) }
    val flash = remember { Animatable(0f) }
    val focusRing = remember { Animatable(0f) }

    fun shoot() {
        val c = capture ?: return
        if (busy) return
        busy = true
        failure = null
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        // Короткая белая вспышка на кадре — «щёлк» виден, даже если звук выключен.
        scope.launch {
            flash.snapTo(if (reduced) 0f else 0.85f)
            flash.animateTo(0f, tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedDecelerate))
        }
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        // Прежние снимки уже переложены в дневник — в кэше они не нужны.
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000 }?.forEach { it.delete() }
        val file = File(dir, "shot_${System.currentTimeMillis()}.jpg")
        runCatching {
            c.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        busy = false
                        onShot(Uri.fromFile(file))
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.e(TAG, "Снимок не получился", exception)
                        busy = false
                        failure = "Снимок не получился. Попробуйте ещё раз или выберите фото из галереи."
                    }
                },
            )
        }.onFailure {
            busy = false
            failure = "Снимок не получился. Попробуйте ещё раз или выберите фото из галереи."
        }
    }

    Box(modifier.fillMaxSize().background(Viewfinder)) {
        if (granted) {
            CaptureSurface(
                torch = torch,
                onReady = { cam, cap ->
                    camera = cam
                    capture = cap
                },
                onFailure = { failure = "Камера не запустилась: $it. Можно выбрать фото из галереи." },
                onTap = { point, metering ->
                    val cam = camera ?: return@CaptureSurface
                    runCatching { cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(metering).build()) }
                    focus = point
                    scope.launch {
                        focusRing.snapTo(1f)
                        focusRing.animateTo(0f, tween(PorciaMotion.XLONG, delayMillis = 300))
                    }
                },
            )
        }
        // Мягкая тень сверху и снизу: белые кнопки читаются на любом кадре.
        Box(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(260.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))),
        )
        focus?.let { p ->
            Box(
                Modifier
                    .offset { IntOffset((p.x - 36.dp.toPx()).roundToInt(), (p.y - 36.dp.toPx()).roundToInt()) }
                    .size(72.dp)
                    .graphicsLayer {
                        alpha = focusRing.value
                        val s = 1.25f - 0.25f * focusRing.value.coerceAtMost(1f)
                        scaleX = s
                        scaleY = s
                    }
                    .border(1.5.dp, Color.White, CircleShape),
            )
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = flash.value }.background(Color.White))

        // Верх: закрыть, подсказка, фонарик.
        Column(Modifier.fillMaxWidth().padding(top = 14.dp, start = 12.dp, end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundButton(onClose, "Закрыть") { Icon(PlateIcons.Close, null, tint = Color.White) }
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = { fadeIn(tween(PorciaMotion.MEDIUM)) togetherWith fadeOut(tween(PorciaMotion.QUICK)) },
                    modifier = Modifier.weight(1f),
                    label = "camera-hint",
                ) { m ->
                    Text(
                        m.hint(),
                        color = Color.White.copy(alpha = 0.92f),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
                if (granted && camera?.cameraInfo?.hasFlashUnit() != false) {
                    RoundButton({ torch = !torch }, if (torch) "Выключить фонарик" else "Включить фонарик") {
                        Icon(if (torch) Icons.Outlined.FlashlightOff else Icons.Outlined.FlashlightOn, null, tint = Color.White)
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            }
            notice?.let {
                Spacer(Modifier.height(10.dp))
                it()
            }
        }

        // Нет доступа к камере или она не запустилась — объясняем, галерея остаётся под рукой.
        val problem = when {
            !granted && asked -> "Нет доступа к камере. Разрешите его — или выберите готовое фото из галереи."
            else -> failure
        }
        if (problem != null) {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 32.dp).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(problem, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                if (!granted) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) {
                        Text("Разрешить камеру", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Низ: режимы, затем галерея у края — спуск по центру.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (modes.size > 1) {
                ModeRow(modes, mode, onMode)
                Spacer(Modifier.height(18.dp))
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                GalleryButton(onGallery, Modifier.align(Alignment.CenterStart))
                Shutter(enabled = capture != null && !busy, onClick = ::shoot)
            }
        }
    }
}

/** Тёмный «видоискатель», пока камера запускается (и на телефонах, где её нет). */
private val Viewfinder = Brush.verticalGradient(listOf(Color(0xFF1B1915), Color(0xFF2A2620), Color(0xFF15130F)))

@Composable
private fun RoundButton(onClick: () -> Unit, label: String, icon: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(48.dp)
            .pressScale(source, 0.9f)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** Режимы съёмки: выбранный — на светлой капсуле. */
@Composable
private fun ModeRow(modes: List<CameraMode>, mode: CameraMode, onMode: (CameraMode) -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        modes.forEach { m ->
            val on = m == mode
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (on) Color.White.copy(alpha = 0.95f) else Color.Transparent)
                    .clickable(role = Role.Tab) { onMode(m) }
                    .semantics { selected = on }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    m.title,
                    color = if (on) Color(0xFF1B1915) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

/** Кнопка спуска: белое кольцо и диск внутри, при нажатии диск туго проседает. */
@Composable
private fun Shutter(enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(80.dp)
            .border(4.dp, Color.White, CircleShape)
            .clip(CircleShape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Сфотографировать" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .pressScale(source, 0.86f)
                .graphicsLayer { alpha = if (enabled) 1f else 0.55f }
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
private fun GalleryButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(52.dp)
            .pressScale(source, 0.9f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Выбрать из галереи" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = Color.White, modifier = Modifier.width(24.dp))
    }
}

/**
 * Превью и съёмка CameraX. Всё, что может не получиться на конкретном телефоне, превращается
 * в [onFailure], а не в падение. Уходит с экрана — камера отпускается.
 */
@Composable
private fun CaptureSurface(
    torch: Boolean,
    onReady: (Camera, ImageCapture) -> Unit,
    onFailure: (String) -> Unit,
    onTap: (Offset, androidx.camera.core.MeteringPoint) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val ready by rememberUpdatedState(onReady)
    val failed by rememberUpdatedState(onFailure)

    DisposableEffect(lifecycleOwner) {
        val closed = AtomicBoolean(false)
        var provider: ProcessCameraProvider? = null
        runCatching {
            val future = ProcessCameraProvider.getInstance(context.applicationContext)
            future.addListener({
                if (closed.get()) return@addListener
                try {
                    val p = future.get()
                    provider = p
                    if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
                    if (!p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                        failed("задняя камера недоступна")
                        return@addListener
                    }
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()
                    p.unbindAll()
                    val c = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                    camera = c
                    ready(c, capture)
                } catch (e: Throwable) {
                    Log.e(TAG, "Камера не запустилась", e)
                    if (!closed.get()) failed(e.message ?: e.javaClass.simpleName)
                }
            }, ContextCompat.getMainExecutor(context))
        }.onFailure { e ->
            Log.e(TAG, "Камера не запустилась", e)
            failed(e.message ?: e.javaClass.simpleName)
        }
        onDispose {
            closed.set(true)
            runCatching { provider?.unbindAll() }
        }
    }

    LaunchedEffect(camera, torch) {
        val c = camera ?: return@LaunchedEffect
        runCatching { if (c.cameraInfo.hasFlashUnit()) c.cameraControl.enableTorch(torch) }
    }

    AndroidView(
        factory = { previewView },
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    runCatching { previewView.meteringPointFactory.createPoint(p.x, p.y) }.getOrNull()?.let { onTap(p, it) }
                }
            },
    )
}
