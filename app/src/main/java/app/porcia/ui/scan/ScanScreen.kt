package app.porcia.ui.scan

import app.porcia.ui.theme.ScreenTitle
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import app.porcia.ui.components.NoteText
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Коды товаров: EAN-13/8 (Россия и Европа), UPC-A/E (США). */
fun isProductBarcode(code: String): Boolean = code.all { it.isDigit() } && code.length in setOf(8, 12, 13, 14)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(onBack: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    var torch by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    var cameraFailed by remember { mutableStateOf(false) }
    val handled = remember { AtomicBoolean(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Штрихкод", style = ScreenTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    if (granted && !cameraFailed) {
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
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (granted && cameraFailed) {
                    Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Камера не запустилась", style = MaterialTheme.typography.titleMedium)
                        NoteText(
                            "Возможно, её занимает другое приложение. Закройте его и откройте сканер снова " +
                                "или введите цифры под штрихкодом вручную.",
                        )
                    }
                } else if (granted) {
                    CameraPreview(
                        torch = torch,
                        onCode = { code -> if (handled.compareAndSet(false, true)) onCode(code) },
                        onFailure = { cameraFailed = true },
                    )
                    // Рамка-подсказка: куда навести код.
                    Box(
                        Modifier
                            .fillMaxWidth(0.8f)
                            .height(160.dp)
                            .border(BorderStroke(2.dp, Color.White.copy(alpha = 0.9f)), MaterialTheme.shapes.medium),
                    )
                } else {
                    Column(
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
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    NoteText("Наведите камеру на штрихкод на упаковке — продукт найдётся сам.")
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { manual = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text("Ввести цифры вручную")
                    }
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
                    if (handled.compareAndSet(false, true)) onCode(code)
                }) { Text("Найти") }
            },
            dismissButton = { TextButton(onClick = { manual = false }) { Text("Отмена") } },
        )
    }
}

/**
 * Превью камеры и чтение кодов. Всё, что может не получиться на конкретном телефоне
 * (запуск ML Kit, запуск камеры, привязка к экрану), ловится и превращается в onFailure,
 * а не в падение приложения. Кадры после ухода с экрана не обрабатываются.
 */
@Composable
private fun CameraPreview(torch: Boolean, onCode: (String) -> Unit, onFailure: () -> Unit) {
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
            BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E)
                    .build(),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Не удалось запустить распознавание штрихкодов", e)
            null
        }

        if (scanner == null) {
            currentOnFailure()
        } else {
            val providerFuture = ProcessCameraProvider.getInstance(appContext)
            providerFuture.addListener({
                if (closed.get()) return@addListener
                try {
                    val p = providerFuture.get()
                    provider = p
                    // Экран могли закрыть, пока камера запускалась: к уничтоженному экрану не привязываемся.
                    if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor) { proxy -> analyze(proxy, scanner, closed, main) { currentOnCode(it) } }
                    p.unbindAll()
                    camera = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (e: Exception) {
                    Log.e(TAG, "Камера не запустилась", e)
                    if (!closed.get()) currentOnFailure()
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
    onCode: (String) -> Unit,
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
                codes.firstNotNullOfOrNull { it.rawValue?.takeIf(::isProductBarcode) }?.let(onCode)
            }
            .addOnFailureListener(main) { e -> if (!closed.get()) Log.w(TAG, "Кадр не распознан", e) }
            .addOnCompleteListener(main) { proxy.close() }
    } catch (e: Exception) {
        Log.w(TAG, "Кадр пропущен", e)
        proxy.close()
    }
}

private const val TAG = "PorciaScan"
