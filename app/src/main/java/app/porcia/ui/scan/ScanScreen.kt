package app.porcia.ui.scan

import app.porcia.ui.components.PlateIcons
import app.porcia.ui.sheet.SheetNavIcon
import app.porcia.ui.sheet.sheetBarColors
import app.porcia.ui.sheet.sheetBarInsets
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.porcia.data.ImageTools
import app.porcia.data.vision.BarcodeReader
import app.porcia.domain.food.ProductCodes
import app.porcia.ui.theme.LocalReducedMotion
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import app.porcia.data.vision.isProductBarcode
import app.porcia.ui.components.ErrorMessage
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.ScanSweep
import app.porcia.ui.theme.ScreenTitle
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.PorciaMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Почему живой сканер не заработал: [detail] — техническая причина, её можно переслать разработчику. */
private data class ScanFailure(val camera: Boolean, val detail: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    onBack: () -> Unit,
    onCode: (String) -> Unit,
    title: String = "Штрихкод",
    /**
     * Покупки подряд: камера не закрывается, каждый код уходит в [onCode] с коротким откликом. Тот же код
     * повторно — не раньше чем через [REPEAT_MS]: чтобы одна пачка не посчиталась пять раз, пока в кадре.
     */
    continuous: Boolean = false,
    hint: String? = null,
    /** Панель над подсказкой: в режиме покупок — что уже отсканировали. */
    panel: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var asked by remember { mutableStateOf(false) }
    var photoAfterPermission by remember { mutableStateOf(false) }

    var torch by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<ScanFailure?>(null) }
    // Камеру иногда ещё держит система (только что закрытая камера, звонок): один повтор без вопросов.
    var attempt by remember { mutableIntStateOf(0) }
    var autoRetried by remember { mutableStateOf(false) }
    var retryPending by remember { mutableStateOf(false) }
    val handled = remember { AtomicBoolean(false) }

    var photoBusy by remember { mutableStateOf(false) }
    var photoError by remember { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val seen = remember { HashMap<String, Long>() }
    val beep = remember { Animatable(0f) }
    val deliver: (String) -> Unit = { code -> if (continuous || handled.compareAndSet(false, true)) onCode(code) }
    // Код с камеры: короткий отклик, кадр замирает, рамка перетекает в карточку продукта.
    val haptics = LocalHapticFeedback.current
    val reduced = LocalReducedMotion.current
    var hit by remember { mutableStateOf<ScanHit?>(null) }
    var layer by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var previewAt by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var guideAt by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val lock: (String, android.graphics.Bitmap?, android.graphics.RectF?) -> Unit = { code, frame, box ->
        val now = android.os.SystemClock.elapsedRealtime()
        if (continuous) {
            if (now - (seen[code] ?: Long.MIN_VALUE / 2) >= REPEAT_MS) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                scope.launch {
                    beep.snapTo(1f)
                    beep.animateTo(0f, tween(if (reduced) 0 else PorciaMotion.LONG, easing = PorciaMotion.EmphasizedDecelerate))
                }
                onCode(code)
            }
            // Код всё ещё в кадре — продлеваем паузу, чтобы не засчитать его снова, пока камеру не уведут.
            seen[code] = now
        } else if (handled.compareAndSet(false, true)) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            if (reduced || layer == null) {
                onCode(code)
            } else {
                hit = ScanHit(code, frame?.asImageBitmap(), box?.let { Rect(it.left, it.top, it.right, it.bottom) })
            }
        }
    }

    fun readPhoto(uri: Uri) {
        photoBusy = true
        photoError = null
        scope.launch {
            val result = runCatching {
                val bitmap = ImageTools.decode(context, uri, maxSide = 2400)
                BarcodeReader.read(bitmap)
            }
            photoBusy = false
            result.onSuccess { code ->
                if (code != null) deliver(code) else photoError = "На снимке не нашли штрихкод. Снимите ближе, ровно и без бликов."
            }.onFailure { e ->
                photoError = "Не удалось прочитать снимок (${BarcodeReader.describe(e)}). Введите цифры вручную."
            }
        }
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) readPhoto(uri)
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) readPhoto(uri)
    }
    val shoot: () -> Unit = {
        val uri = ImageTools.newCameraUri(context)
        cameraUri = uri
        runCatching { takePicture.launch(uri) }.onFailure { photoError = "На телефоне не нашлось приложения камеры." }
        Unit
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
        if (it && photoAfterPermission) shoot()
        photoAfterPermission = false
    }
    val photo: () -> Unit = {
        if (granted) {
            shoot()
        } else {
            photoAfterPermission = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    val gallery: () -> Unit = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(retryPending) {
        if (retryPending) {
            delay(800)
            attempt++
            retryPending = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, style = ScreenTitle) },
                navigationIcon = { SheetNavIcon(onBack) },
                windowInsets = sheetBarInsets(),
                colors = sheetBarColors(),
                actions = {
                    if (granted && failure == null) {
                        IconButton(onClick = { torch = !torch }) {
                            Icon(
                                if (torch) Icons.Outlined.FlashlightOff else Icons.Outlined.FlashlightOn,
                                contentDescription = if (torch) "Выключить фонарик" else "Включить фонарик",
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).onGloballyPositioned { layer = it }) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { previewAt = it }, contentAlignment = Alignment.Center) {
                val f = failure
                when {
                    photoBusy -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        NoteText("Ищем штрихкод на снимке…")
                    }
                    granted && f != null -> FailurePanel(
                        failure = f,
                        onPhoto = photo,
                        onGallery = gallery,
                        onRetry = {
                            failure = null
                            attempt++
                        },
                    )
                    granted -> {
                        key(attempt) {
                            CameraPreview(
                                torch = torch,
                                frames = !continuous,
                                onCode = lock,
                                onFailure = { camera, detail ->
                                    if (camera && !autoRetried) {
                                        autoRetried = true
                                        retryPending = true
                                    } else {
                                        failure = ScanFailure(camera, detail)
                                    }
                                },
                            )
                        }
                        // Рамка-подсказка: куда навести код.
                        if (hit == null) {
                            ScanSweep(
                                Modifier
                                    .fillMaxWidth(0.8f)
                                    .height(170.dp)
                                    .onGloballyPositioned { guideAt = it },
                            )
                        }
                        // Покупки подряд: удачный код — короткая вспышка рамки, камера остаётся открытой.
                        if (continuous) {
                            val ring = LocalHues.current.sage.accent
                            Box(
                                Modifier
                                    .fillMaxWidth(0.8f)
                                    .height(170.dp)
                                    .graphicsLayer {
                                        alpha = beep.value
                                        scaleX = 1f + 0.06f * (1f - beep.value)
                                        scaleY = scaleX
                                    }
                                    .border(3.dp, ring, RoundedCornerShape(20.dp))
                                    .background(ring.copy(alpha = 0.14f), RoundedCornerShape(20.dp)),
                            )
                        }
                    }
                    else -> Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Нужен доступ к камере", style = MaterialTheme.typography.titleMedium)
                        NoteText("Камера используется только для чтения штрихкода, фото не сохраняются.")
                        if (asked) {
                            Button(onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
                                )
                            }) { Text("Открыть настройки") }
                        } else {
                            Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Разрешить") }
                        }
                        TextButton(onClick = gallery) { Text("Выбрать фото штрихкода") }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    photoError?.let { ErrorMessage(it) }
                    panel?.invoke()
                    NoteText(
                        if (hint != null && failure == null) {
                            hint
                        } else if (failure == null) {
                            "Наведите камеру на штрихкод или на квадратный код «Честного знака» — продукт найдётся сам. " +
                                "Не читается — снимите код фото."
                        } else {
                            "Цифры под штрихкодом можно ввести и вручную."
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { manual = true }, modifier = Modifier.weight(1f).height(52.dp)) {
                            Icon(Icons.Outlined.Keyboard, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Ввести цифры")
                        }
                        if (failure == null) {
                            OutlinedButton(onClick = photo, modifier = Modifier.weight(1f).height(52.dp)) {
                                Icon(PlateIcons.Camera, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("По фото")
                            }
                        }
                    }
                }
            }
        }
        hit?.let { h ->
            val root = layer
            val p = previewAt
            if (root != null && p != null && root.isAttached && p.isAttached) {
                val density = LocalDensity.current
                val preview = root.localBoundingBoxOf(p)
                val guide = guideAt?.takeIf { it.isAttached }?.let(root::localBoundingBoxOf) ?: preview.deflate(preview.width * 0.1f)
                ScanLock(
                    h,
                    preview = preview,
                    guide = guide,
                    card = productCardRect(root.size.width.toFloat(), 0f, density),
                    onDone = { onCode(h.code) },
                )
            } else {
                LaunchedEffect(h) { onCode(h.code) }
            }
        }
        }
    }

    if (manual) {
        var code by remember { mutableStateOf("") }
        val valid = isProductBarcode(code)
        AlertDialog(
            onDismissRequest = { manual = false },
            title = { Text("Цифры под штрихкодом", style = ScreenTitle) },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(14) },
                    label = { Text("Код") },
                    supportingText = { Text("8 или 13 цифр") },
                    isError = code.isNotEmpty() && !valid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    manual = false
                    deliver(code)
                }) { Text("Найти") }
            },
            dismissButton = { TextButton(onClick = { manual = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun FailurePanel(failure: ScanFailure, onPhoto: () -> Unit, onGallery: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (failure.camera) "Камера не запустилась" else "Сканер не запустился",
            style = MaterialTheme.typography.titleMedium,
        )
        NoteText(
            if (failure.camera) {
                "Живой сканер не смог открыть камеру. Снимите штрихкод обычной камерой телефона — код прочитаем со снимка."
            } else {
                "Распознавание штрихкодов не запустилось на этом телефоне. Попробуйте снять код фото или ввести цифры."
            },
        )
        Button(onClick = onPhoto, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(PlateIcons.Camera, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Сфотографировать штрихкод")
        }
        OutlinedButton(onClick = onGallery, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Выбрать фото")
        }
        TextButton(onClick = onRetry) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Запустить сканер снова")
        }
        NoteText("Причина: ${failure.detail}")
    }
}

/**
 * Превью камеры и чтение кодов. Всё, что может не получиться на конкретном телефоне
 * (запуск ML Kit, запуск камеры, привязка к экрану), ловится и превращается в onFailure,
 * а не в падение приложения. Кадры после ухода с экрана не обрабатываются.
 * onFailure(camera, detail): camera — не открылась камера (а не распознавание).
 */
@Composable
@androidx.annotation.OptIn(androidx.camera.view.TransformExperimental::class)
private fun CameraPreview(
    torch: Boolean,
    /** Нужны ли кадр и место кода на экране (для анимации). Для покупок подряд — нет: кадр на каждый код дорог. */
    frames: Boolean = true,
    onCode: (String, android.graphics.Bitmap?, android.graphics.RectF?) -> Unit,
    onFailure: (Boolean, String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnFailure by rememberUpdatedState(onFailure)

    DisposableEffect(lifecycleOwner) {
        val appContext = context.applicationContext
        val main = ContextCompat.getMainExecutor(context)
        val closed = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null

        val scanner: BarcodeScanner? = try {
            MlKitContext.initializeIfNeeded(appContext)
            BarcodeReader.client()
        } catch (e: Throwable) {
            Log.e(TAG, "Не удалось запустить распознавание штрихкодов", e)
            currentOnFailure(false, BarcodeReader.describe(e))
            null
        }

        if (scanner != null) {
            val providerFuture = ProcessCameraProvider.getInstance(appContext)
            providerFuture.addListener({
                if (closed.get()) return@addListener
                try {
                    val p = providerFuture.get()
                    provider = p
                    // Экран могли закрыть, пока камера запускалась: к уничтоженному экрану не привязываемся.
                    if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
                    if (!p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                        currentOnFailure(true, "задняя камера недоступна")
                        return@addListener
                    }
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { proxy ->
                        analyze(proxy, scanner, closed, main) { code, box ->
                            if (!frames) {
                                currentOnCode(code, null, null)
                                return@analyze
                            }
                            // Где код на экране: из координат кадра анализа — в координаты превью.
                            val onScreen = box?.let { b ->
                                runCatching {
                                    val source = ImageProxyTransformFactory().apply { isUsingRotationDegrees = true }.getOutputTransform(proxy)
                                    val target = previewView.outputTransform ?: return@runCatching null
                                    android.graphics.RectF(b).also { CoordinateTransform(source, target).mapRect(it) }
                                }.getOrNull()
                            }
                            currentOnCode(code, runCatching { previewView.bitmap }.getOrNull(), onScreen)
                        }
                    }
                    p.unbindAll()
                    camera = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (e: Throwable) {
                    Log.e(TAG, "Камера не запустилась", e)
                    if (!closed.get()) currentOnFailure(true, BarcodeReader.describe(e))
                }
            }, main)
        }

        onDispose {
            closed.set(true)
            runCatching { provider?.unbindAll() }
            runCatching { scanner?.close() }
            executor.shutdown()
        }
    }

    LaunchedEffect(camera, torch) {
        val c = camera ?: return@LaunchedEffect
        runCatching { if (c.cameraInfo.hasFlashUnit()) c.cameraControl.enableTorch(torch) }
    }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/** Один кадр: ищем код товара. Кадр закрывается всегда, иначе камера перестанет присылать новые. */
private fun analyze(
    proxy: ImageProxy,
    scanner: BarcodeScanner,
    closed: AtomicBoolean,
    main: Executor,
    onCode: (String, android.graphics.Rect?) -> Unit,
) {
    val media = proxy.image
    if (media == null || closed.get()) {
        proxy.close()
        return
    }
    try {
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener(main) { codes ->
                if (closed.get()) return@addOnSuccessListener
                val code = BarcodeReader.productCode(codes) ?: return@addOnSuccessListener
                onCode(code, codes.firstOrNull { ProductCodes.parse(it.rawValue) == code }?.boundingBox)
            }
            .addOnFailureListener(main) { e -> if (!closed.get()) Log.w(TAG, "Кадр не распознан", e) }
            .addOnCompleteListener(main) { proxy.close() }
    } catch (e: Exception) {
        Log.w(TAG, "Кадр пропущен", e)
        proxy.close()
    }
}

private const val TAG = "PorciaScan"

/** Тот же код в режиме покупок подряд засчитывается снова не раньше чем через столько миллисекунд. */
private const val REPEAT_MS = 2500L
