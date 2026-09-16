package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.RectF
import android.hardware.*
import android.hardware.camera2.CaptureRequest
import android.os.SystemClock
import android.util.Rational
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.*
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.treesurvey.app.domain.*
import com.treesurvey.app.ui.viewmodels.DbhUiState
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun DbhScreen(viewModel: DbhViewModel, onResultReady: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val handshake by com.treesurvey.app.network.ConnectionManager.getInstance(context).handshake.collectAsState()
    val realPod = handshake?.let { !it.deviceSerial.startsWith("DEMO") && it.rangefinderAvailable } == true
    val message by viewModel.errorMessage.collectAsState()
    val busy = state == DbhUiState.CAPTURING || state == DbhUiState.PROCESSING
    var permitted by remember { mutableStateOf(hasCameraAccess(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = hasCameraAccess(context)
    }
    LaunchedEffect(Unit) {
        if (!permitted || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            permission.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    var distance by remember { mutableStateOf("") }
    var uncertainty by remember { mutableStateOf("") }
    var usePod by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf("") }
    var mountingConfirmed by remember { mutableStateOf(false) }
    var heightConfirmed by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var frame by remember { mutableStateOf<YoloTreeDetector.YoloFrameResult?>(null) }
    var optics by remember { mutableStateOf<PhoneCameraFrames.Calibration?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var frames by remember { mutableStateOf<PhoneCameraFrames?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val main = remember { ContextCompat.getMainExecutor(context) }
    val capturing = remember { AtomicBoolean(false) }
    val disposed = remember { AtomicBoolean(false) }
    val level = rememberPhoneLevel()
    val currentLevel by rememberUpdatedState(level)
    val trunk = frame?.takeIf { tick - it.capturedAtElapsedRealtimeMs in 0L..500L }?.treeBox?.takeIf { it.fresh }
    val alignment = TrunkAlignment.fromNormalizedCenter(trunk?.let { (it.measurementLeftNormalized + it.measurementRightNormalized) / 2 })
    val stable = trunk != null && trunk.stableFrameCount >= 4 && alignment == TrunkAlignment.CENTERED
    val range = if (usePod) { if (!realPod) null else CaptureRange.pod(telemetry.rangeM, telemetry.rangeQuality, telemetry.timestampMs,
        System.currentTimeMillis(), offset.toFloatOrNull(), uncertainty.toFloatOrNull(), mountingConfirmed) }
        else CaptureRange.manual(distance.toFloatOrNull(), uncertainty.toFloatOrNull())
    val ready = !busy && capture != null && stable && range != null && optics != null && heightConfirmed && (level == null || level.isLevel)
    LaunchedEffect(state) {
        capturing.set(busy)
        if (state == DbhUiState.RESULT) onResultReady()
    }
    LaunchedEffect(owner) {
        while (true) {
            tick = SystemClock.elapsedRealtime()
            permitted = hasCameraAccess(context)
            delay(150)
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) { frame = null; heightConfirmed = false }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        onDispose { disposed.set(true); executor.shutdown() }
    }
    DisposableEffect(permitted, viewportSize, owner) {
        heightConfirmed = false
        val cancelled = AtomicBoolean(false)
        var provider: ProcessCameraProvider? = null
        var owned: Array<UseCase> = emptyArray()
        var analysis: ImageAnalysis? = null
        if (permitted && viewportSize.width > 0 && viewportSize.height > 0) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (!cancelled.get()) try {
                    val p = future.get()
                    provider = p
                    val selector = CameraSelector.DEFAULT_BACK_CAMERA
                    val info = selector.filter(p.availableCameraInfos).first()
                    val mapping = PhoneCameraFrames(Camera2CameraInfo.from(info))
                    val rotation = previewView.display?.rotation ?: 0
                    val previewBuilder = Preview.Builder().setTargetRotation(rotation)
                    Camera2Interop.Extender(previewBuilder).apply {
                        setSessionCaptureCallback(mapping.callback)
                        setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                        setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                    }
                    val preview = previewBuilder.build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val shot = ImageCapture.Builder().setTargetRotation(rotation).setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
                    val analyzer = ImageAnalysis.Builder().setTargetRotation(rotation)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
                    analysis = analyzer
                    executor.execute { YoloTreeDetector.initialize(context); YoloTreeDetector.resetTracking() }
                    analyzer.setAnalyzer(executor) { image ->
                        try {
                            if (!cancelled.get() && !capturing.get() && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                val calibration = mapping.calibration(image)
                                val bitmap = PhoneCameraFrames.uprightBitmap(image)
                                val detected = try { YoloTreeDetector.detect(bitmap, measurementRowNormalized = 0.5f) } finally { bitmap.recycle() }
                                main.execute {
                                    if (!cancelled.get() && !capturing.get()) { frame = detected; optics = calibration; cameraError = null }
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("DbhCamera", "Analysis failed", e)
                            main.execute { if (!cancelled.get()) { frame = null; cameraError = "Camera analysis failed. Reopen measurement." } }
                        } finally { image.close() }
                    }
                    val group = UseCaseGroup.Builder().setViewPort(ViewPort.Builder(Rational(viewportSize.width, viewportSize.height), rotation)
                        .setScaleType(ViewPort.FILL_CENTER).build()).addUseCase(preview).addUseCase(shot).addUseCase(analyzer).build()
                    val camera = p.bindToLifecycle(owner, selector, group)
                    camera.cameraControl.setZoomRatio(1f)
                    owned = arrayOf(preview, shot, analyzer)
                    capture = shot; frames = mapping
                } catch (e: Exception) {
                    android.util.Log.e("DbhCamera", "Camera initialization failed", e)
                    cameraError = "Camera unavailable. Close other camera apps and reopen measurement."
                }
            }, main)
        }
        onDispose {
            cancelled.set(true); analysis?.clearAnalyzer()
            if (owned.isNotEmpty()) provider?.unbind(*owned)
            capture = null; frames = null; frame = null; optics = null
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, enabled = !busy) { Text("Back") }
            Text("DBH measurement", style = MaterialTheme.typography.titleLarge)
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black).onSizeChanged { viewportSize = it }) {
            if (permitted) AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height * 0.5f
                trunk?.let { t ->
                    if (t.contourPolyline.isNotEmpty()) {
                        val path = Path().apply {
                            t.contourPolyline.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * size.width, p.y * size.height) else lineTo(p.x * size.width, p.y * size.height) }; close()
                        }
                        drawPath(path, Color(0xFFB86A34).copy(alpha = 0.30f))
                    }
                    drawLine(Color(0xFFFFC857), Offset(t.measurementLeftNormalized * size.width, y), Offset(t.measurementRightNormalized * size.width, y), 5f)
                }
                drawLine(Color.White.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1f)
                drawLine(Color.White.copy(alpha = 0.5f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1f)
            }
            Surface(Modifier.align(Alignment.TopCenter).padding(10.dp), color = Color.Black.copy(alpha = 0.8f), shape = MaterialTheme.shapes.medium) {
                Column(Modifier.padding(12.dp)) {
                    Text(if (stable) "Trunk stable" else alignment.guidance, color = Color.White)
                    Text("Place the line on your measured 1.3 m mark", color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!permitted) Button(onClick = { permission.launch(arrayOf(Manifest.permission.CAMERA)) }, modifier = Modifier.align(Alignment.Center)) { Text("Allow camera") }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CaptureLocationStatus(viewModel)
            Text(frame?.detectionSource ?: "Searching for trunk", style = MaterialTheme.typography.bodySmall)
            Text(when (optics?.hasIntrinsicMetadata) { true -> "Camera metadata mapped to measurement frame"; false -> "Estimated optics: verify against tape measurements"; null -> "Waiting for camera geometry" }, style = MaterialTheme.typography.bodySmall)
            Text(level?.let { if (it.isLevel) "Phone level" else "Keep phone upright and level (within 5 degrees)" } ?: "Level sensor unavailable: keep phone upright and level", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !usePod, onClick = { usePod = false; heightConfirmed = false }, label = { Text("Manual distance") }, enabled = !busy)
                FilterChip(selected = usePod, onClick = { usePod = true; heightConfirmed = false }, label = { Text("TreePod") }, enabled = !busy && realPod)
            }
            if (usePod) {
                Text(if (range != null) "Fresh TreePod range: %.2f m".format(range.metres) else "Waiting for valid TreePod range and checked offset")
                OutlinedTextField(offset, { offset = it; mountingConfirmed = false; heightConfirmed = false }, label = { Text("Sensor-to-lens offset (cm)") }, supportingText = { Text("Positive if sensor is closer to bark than the phone lens. Enter 0 only when aligned.") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = !busy, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(mountingConfirmed, { mountingConfirmed = it }, enabled = !busy); Text("Mount offset checked; sensor targets this trunk") }
            } else OutlinedTextField(distance, { distance = it; heightConfirmed = false }, label = { Text("Lens-to-bark distance (m)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = !busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(uncertainty, { uncertainty = it }, label = { Text("Estimated distance error +/- (cm)") }, supportingText = { Text("Use your measuring device's error estimate. Required for uncertainty calculation.") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = !busy, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(heightConfirmed, { heightConfirmed = it }, enabled = !busy); Text("Line is on my measured 1.3 m mark; distance checked from this position") }
            cameraError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        Button(enabled = ready, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), onClick = {
            val shot = capture ?: return@Button
            val mapping = frames ?: return@Button
            val reading = range ?: return@Button
            val detected = trunk ?: return@Button
            if (!capturing.compareAndSet(false, true)) return@Button
            val bounds = RectF(detected.measurementLeftNormalized, 0.41f, detected.measurementRightNormalized, 0.59f)
            viewModel.onPhoneCaptureStarted()
            shot.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        check(currentLevel == null || currentLevel!!.isLevel) { "Phone tilted during capture. Level it and retake." }
                        check(CaptureRange.isFreshAtCapture(reading, System.currentTimeMillis())) { "TreePod range expired during capture. Retry while holding still." }
                        val calibration = mapping.calibration(image) ?: throw IllegalStateException("Camera frame calibration unavailable. Try another camera device.")
                        val bitmap = PhoneCameraFrames.uprightBitmap(image)
                        val jpeg = try { PhoneCameraFrames.jpeg(bitmap) } finally { bitmap.recycle() }
                        main.execute { if (!disposed.get()) viewModel.onPhoneCameraCaptured(jpeg, reading.metres, calibration.data, bounds, calibration.hasIntrinsicMetadata, 0.5f, true, reading.uncertaintyM) }
                    } catch (e: Exception) {
                        main.execute { if (!disposed.get()) viewModel.onPhoneCameraError(e.message ?: "Capture failed") }
                    } finally { image.close() }
                }
                override fun onError(exception: ImageCaptureException) {
                    main.execute { if (!disposed.get()) viewModel.onPhoneCameraError("Camera capture failed. Please retry.") }
                }
            })
        }) { Text(if (busy) "Checking measurement..." else "Capture DBH") }
    }
}

private fun hasCameraAccess(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
private fun rememberPhoneLevel(): PhoneLevel? {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var level by remember { mutableStateOf<PhoneLevel?>(null) }
    DisposableEffect(owner) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) { level = PhoneLevel.fromGravity(event.values[0], event.values[1], event.values[2]) }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        fun update() {
            manager.unregisterListener(listener)
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            else level = null
        }
        val observer = LifecycleEventObserver { _, _ -> update() }
        owner.lifecycle.addObserver(observer); update()
        onDispose { owner.lifecycle.removeObserver(observer); manager.unregisterListener(listener) }
    }
    return level
}
