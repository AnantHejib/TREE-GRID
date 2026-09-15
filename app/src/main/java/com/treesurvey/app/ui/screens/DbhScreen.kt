package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.util.SizeF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.treesurvey.app.domain.YoloTreeDetector
import com.treesurvey.app.domain.TrunkAlignment
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DbhUiState
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun DbhScreen(
    viewModel: DbhViewModel,
    onResultReady: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState  by viewModel.uiState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()

    var distanceText by remember { mutableStateOf("") }
    var distanceWasEdited by remember { mutableStateOf(false) }
    var phoneOptics by remember { mutableStateOf(PhoneCameraOptics.fallback()) }
    val measurementDistance = distanceText.toFloatOrNull()?.takeIf { it in 0.5f..30f }

    LaunchedEffect(telemetry.rangeValid, telemetry.rangeM) {
        if (!distanceWasEdited && telemetry.rangeValid && telemetry.rangeM in 0.5f..30f) {
            distanceText = String.format(java.util.Locale.US, "%.2f", telemetry.rangeM)
        }
    }

    val currentDistance by rememberUpdatedState(measurementDistance ?: 1f)
    val currentOptics by rememberUpdatedState(phoneOptics)

    // ── Camera Permission ───────────────────────────────────────────────
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasCameraPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        hasLocationPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission || !hasLocationPermission) permissionLauncher.launch(arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ))
    }

    // ── Live YOLO Detection Results ─────────────────────────────────────
    val liveDetection by YoloTreeDetector.frameResult.collectAsState()
    val trunkAlignment = if ((liveDetection?.treeBox?.confidence ?: 0f) >= 0.50f) {
        TrunkAlignment.fromNormalizedCenter(liveDetection?.treeBox?.rect?.centerX())
    } else TrunkAlignment.NO_TRUNK
    var centeredFrameCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(liveDetection) {
        centeredFrameCount = if (trunkAlignment == TrunkAlignment.CENTERED) {
            (centeredFrameCount + 1).coerceAtMost(6)
        } else {
            0
        }
    }
    val alignmentStable = trunkAlignment == TrunkAlignment.CENTERED && centeredFrameCount >= 4

    var imageCapture: ImageCapture? by remember { mutableStateOf(null) }
    var activeCameraProvider: ProcessCameraProvider? by remember { mutableStateOf(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            activeCameraProvider?.unbindAll()
            analysisExecutor.shutdown()
            imageCapture = null
        }
    }

    LaunchedEffect(uiState) {
        if (uiState == DbhUiState.RESULT) onResultReady()
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDeep)) {

        // ── 1. Live Phone Camera Preview ────────────────────────────────
        if (hasCameraPermission) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val cameraProvider = cameraProviderFuture.get()
                        activeCameraProvider = cameraProvider
                        // Preview use case
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        // Capture use case
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        imageCapture = capture

                        // ── Real-time ImageAnalysis use case ──────────────
                        val analyzer = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                            .build()
                        analyzer.setAnalyzer(analysisExecutor) { imageProxy ->
                            try {
                                val bmp = imageProxy.toBitmap()
                                    ?: imageProxy.toRgbaBitmap()
                                if (bmp != null) {
                                    // Rotate to upright orientation
                                    val rotated = rotateBitmap(bmp, imageProxy.imageInfo.rotationDegrees.toFloat())
                                    val focalPx = rotated.width * currentOptics.horizontalFocalRatio(
                                        imageProxy.imageInfo.rotationDegrees
                                    )
                                    YoloTreeDetector.detect(rotated, currentDistance, focalPx)
                                }
                            } catch (e: Exception) {
                                // Silently skip bad frames
                            } finally {
                                imageProxy.close()
                            }
                        }

                        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                        try {
                            cameraProvider.unbindAll()
                            val camera = cameraProvider.bindToLifecycle(
                                lifecycleOwner, cameraSelector,
                                preview, capture, analyzer
                            )
                            phoneOptics = PhoneCameraOptics.from(
                                Camera2CameraInfo.from(camera.cameraInfo)
                            )
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Permission required state
            Box(
                modifier = Modifier.fillMaxSize().background(BgDeep).padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = ForestTeal, modifier = Modifier.size(64.dp))
                    Spacer(Modifier.height(16.dp))
                    Text("Camera Access Required", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Kinetics TreeGrid needs camera access to capture tree trunk images and compute DBH.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { permissionLauncher.launch(arrayOf(
                            Manifest.permission.CAMERA,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )) },
                        colors = ButtonDefaults.buttonColors(containerColor = ForestTeal, contentColor = BgDeep)
                    ) { Text("Enable Phone Camera", fontWeight = FontWeight.Bold) }
                }
            }
        }

        // ── 2. Real-Time Detection Overlay Canvas ────────────────────────
        // Shows live bounding boxes from YoloTreeDetector on every frame
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val det = liveDetection

            if (det != null && hasCameraPermission) {

                val alignmentColor = if (alignmentStable) SensorGreen else SensorAmber
                drawLine(
                    color = alignmentColor.copy(alpha = 0.85f),
                    start = Offset(w / 2f, h * 0.18f),
                    end = Offset(w / 2f, h * 0.78f),
                    strokeWidth = if (alignmentStable) 4f else 2f,
                    pathEffect = if (alignmentStable) null else PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                )

                // ── STAGE 1: Trunk Box ─────────────────────────────────
                val treeBox = det.treeBox
                if (treeBox != null) {
                    val color = Color(YoloTreeDetector.ClassLabel.TREE_TRUNK.colorHex)
                    val rx = treeBox.rect.left * w
                    val ry = treeBox.rect.top * h
                    val rw = treeBox.rect.width() * w
                    val rh = treeBox.rect.height() * h

                    // Live instance-style highlight: the brown fill identifies
                    // the selected trunk while the outline keeps it visible over bark.
                    val trunkPath = Path().apply {
                        val points = treeBox.contourPolyline
                        if (points.size > 2) {
                            moveTo(points.first().x * w, points.first().y * h)
                            points.drop(1).forEach { lineTo(it.x * w, it.y * h) }
                            close()
                        } else {
                            addRect(Rect(rx, ry, rx + rw, ry + rh))
                        }
                    }
                    drawPath(trunkPath, color = Color.Black.copy(alpha = 0.40f), style = Stroke(9f))
                    drawPath(trunkPath, color = color.copy(alpha = 0.30f))
                    drawPath(trunkPath, color = color, style = Stroke(5f))

                    // DBH caliper band at keypoint[1]
                    val dbhKp = treeBox.keypoints.getOrNull(1)
                    if (dbhKp != null) {
                        val dbhY = dbhKp.y * h
                        val edgeHalfHeight = 26f
                        drawLine(color, Offset(rx, dbhY - edgeHalfHeight), Offset(rx, dbhY + edgeHalfHeight), 4f)
                        drawLine(color, Offset(rx + rw, dbhY - edgeHalfHeight), Offset(rx + rw, dbhY + edgeHalfHeight), 4f)
                        drawLine(SensorAmber, Offset(rx, dbhY), Offset(rx + rw, dbhY), 3f)
                        drawCircle(Color.White, radius = 4f, center = Offset((rx + rx + rw) / 2f, dbhY))
                    }

                    val trunkCenterX = treeBox.rect.centerX() * w
                    drawLine(
                        color = alignmentColor,
                        start = Offset(trunkCenterX, h * 0.52f),
                        end = Offset(w / 2f, h * 0.52f),
                        strokeWidth = 5f
                    )
                    drawCircle(alignmentColor, radius = 8f, center = Offset(trunkCenterX, h * 0.52f))
                }

                // ── STAGE 2: Branch Box (nested inside trunk box) ─────
                val branchBox = det.branchBox
                if (branchBox != null && AppSettings.showAdvancedOverlay) {
                    val bColor = Color(YoloTreeDetector.ClassLabel.MAIN_BRANCH.colorHex)
                    val bx = branchBox.rect.left * w
                    val by_ = branchBox.rect.top * h
                    val bw = branchBox.rect.width() * w
                    val bh_ = branchBox.rect.height() * h

                    drawRect(bColor.copy(alpha = 0.15f), topLeft = Offset(bx, by_), size = Size(bw, bh_))
                    drawRect(bColor, topLeft = Offset(bx, by_), size = Size(bw, bh_), style = Stroke(2.2f))

                    branchBox.contourPolyline.takeIf { it.size > 2 }?.let { pts ->
                        val poly = Path()
                        poly.moveTo(pts[0].x * w, pts[0].y * h)
                        pts.drop(1).forEach { p -> poly.lineTo(p.x * w, p.y * h) }
                        poly.close()
                        drawPath(poly, color = bColor.copy(alpha = 0.60f), style = Stroke(1.8f))
                    }

                    branchBox.keypoints.forEach { kp ->
                        drawCircle(bColor, radius = 7f, center = Offset(kp.x * w, kp.y * h))
                        drawCircle(Color.White, radius = 3f, center = Offset(kp.x * w, kp.y * h))
                    }
                }

                // ── Live DBH readout (if trunk detected) ───────────────
                val diam = det.trunkDiameter
                if (diam != null && treeBox != null && AppSettings.showAdvancedOverlay) {
                    val labelX = treeBox.rect.left * w + 8f
                    val labelY = treeBox.rect.top * h - 4f
                    // DBH label tag background
                    drawRect(
                        Color(0xCC000000),
                        topLeft = Offset(labelX - 4f, labelY - 18f),
                        size = Size(140f, 22f)
                    )
                }
            } else if (hasCameraPermission) {
                // Static framing guide while waiting for first detection
                StaticFramingGuide(w, h, ForestTeal.copy(alpha = 0.55f))
            }
        }

        // ── 3. Detection HUD chip row ────────────────────────────────────
        if (hasCameraPermission && liveDetection != null) {
            val det = liveDetection!!
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 68.dp, start = 16.dp, end = 16.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DetectionChip(
                    label = "TRUNK",
                    value = det.treeBox?.let { "DETECTED ${(it.confidence * 100).toInt()}%" } ?: "SEARCHING",
                    color = Color(YoloTreeDetector.ClassLabel.TREE_TRUNK.colorHex)
                )
                DetectionChip(
                    label = "ALIGN",
                    value = when (trunkAlignment) {
                        TrunkAlignment.MOVE_LEFT -> "← LEFT"
                        TrunkAlignment.MOVE_RIGHT -> "RIGHT →"
                        TrunkAlignment.CENTERED -> if (alignmentStable) "LOCKED" else "HOLD"
                        TrunkAlignment.NO_TRUNK -> "—"
                    },
                    color = if (alignmentStable) SensorGreen else SensorAmber
                )
                if (measurementDistance != null) det.trunkDiameter?.let { d ->
                    DetectionChip(
                        label = "DBH LIVE",
                        value = "${"%.1f".format(d.diameterCylinderCm)} cm",
                        color = SensorAmber
                    )
                }
                Spacer(Modifier.weight(1f))
                if (AppSettings.showAdvancedOverlay) DetectionChip(
                    label = "FPS",
                    value = "${det.fps.toInt()}",
                    color = SensorGreen
                )
            }
        }

        // ── 4. Top bar ──────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .background(BgDeep)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                }
                Text(
                    "DBH  ·  Live Detection",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // ── 5. Bottom HUD panel ──────────────────────────────────────────
        if (hasCameraPermission && uiState != DbhUiState.CAPTURING && uiState != DbhUiState.PROCESSING) {
            val direction = when (trunkAlignment) {
                TrunkAlignment.MOVE_LEFT -> "←"
                TrunkAlignment.MOVE_RIGHT -> "→"
                TrunkAlignment.CENTERED -> if (alignmentStable) "✓" else "◎"
                TrunkAlignment.NO_TRUNK -> "◎"
            }
            val instruction = when (trunkAlignment) {
                TrunkAlignment.MOVE_LEFT -> "Move camera left"
                TrunkAlignment.MOVE_RIGHT -> "Move camera right"
                TrunkAlignment.CENTERED -> "Tree centred — hold steady"
                TrunkAlignment.NO_TRUNK -> "Point at one clear trunk"
            }
            val tint = if (alignmentStable) SensorGreen else TextPrimary
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .padding(top = 132.dp, start = 20.dp, end = 20.dp),
                color = BgDeep.copy(alpha = 0.86f),
                shape = MaterialTheme.shapes.large
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(direction, fontSize = 32.sp, color = tint)
                    Column {
                        Text(instruction, color = tint, fontWeight = FontWeight.Bold)
                        Text(
                            if (alignmentStable) "Aligned with the centre guide" else "Bring the trunk onto the middle line",
                            color = TextSecondary, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .background(BgDeep)
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CaptureLocationStatus(viewModel)
            TelemetryRow(telemetry)
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = distanceText,
                onValueChange = { value ->
                    if (value.length <= 5 && value.all { it.isDigit() || it == '.' }) {
                        distanceWasEdited = true
                        distanceText = value
                    }
                },
                modifier = Modifier.width(210.dp),
                enabled = uiState != DbhUiState.CAPTURING && uiState != DbhUiState.PROCESSING,
                singleLine = true,
                label = { Text("Lens-to-bark distance") },
                placeholder = { Text("e.g. 3.50") },
                suffix = { Text("m") },
                isError = distanceText.isNotEmpty() && measurementDistance == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ForestTeal,
                    focusedLabelColor = ForestTeal,
                    cursorColor = ForestTeal
                )
            )
            Text(
                if (phoneOptics.isCalibrated) "Phone camera intrinsics detected" else "Camera optics estimated - calibrate for field accuracy",
                style = MaterialTheme.typography.labelSmall,
                color = if (phoneOptics.isCalibrated) SensorGreen else SensorAmber
            )
            Spacer(Modifier.height(10.dp))

            val guidanceText = when {
                uiState == DbhUiState.CAPTURING  -> "Capturing phone camera shot…"
                uiState == DbhUiState.PROCESSING -> "Detecting trunk and refining boundaries…"
                uiState == DbhUiState.ERROR      -> errorMessage ?: "Measurement failed - retake"
                !hasCameraPermission             -> "Camera permission needed"
                measurementDistance == null      -> "Enter the measured distance to the trunk"
                trunkAlignment == TrunkAlignment.MOVE_LEFT -> "← Move camera left"
                trunkAlignment == TrunkAlignment.MOVE_RIGHT -> "Move camera right →"
                trunkAlignment == TrunkAlignment.CENTERED && !alignmentStable -> "Centered - hold steady…"
                trunkAlignment == TrunkAlignment.CENTERED -> "Centered and locked - tap to measure"
                else -> "Align one trunk at 1.3 m height"
            }
            val guidanceColor = when {
                uiState == DbhUiState.CAPTURING || uiState == DbhUiState.PROCESSING -> SensorAmber
                uiState == DbhUiState.ERROR                                          -> SensorRed
                !hasCameraPermission                                                -> SensorRed
                alignmentStable                                                     -> SensorGreen
                liveDetection?.treeBox != null                                      -> SensorAmber
                else                                                                -> TextSecondary
            }
            Text(guidanceText, style = MaterialTheme.typography.titleMedium, color = guidanceColor, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))

            // Capture trigger button
            val canTrigger = hasCameraPermission &&
                (uiState == DbhUiState.GUIDANCE || uiState == DbhUiState.ERROR) &&
                measurementDistance != null && alignmentStable && liveDetection?.treeBox != null
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .background(
                        if (canTrigger && liveDetection?.treeBox != null)
                            Brush.linearGradient(listOf(ForestTeal, ForestTeal))
                        else if (canTrigger)
                            Brush.linearGradient(listOf(ForestTeal, ForestTeal))
                        else
                            Brush.linearGradient(listOf(OutlineSoft, OutlineBright))
                    )
                    .then(
                        if (canTrigger) Modifier.border(2.dp, SensorGreen.copy(alpha = 0.6f), CircleShape)
                        else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    onClick = {
                        val capture = imageCapture
                        val trunk = liveDetection?.treeBox
                        val distance = measurementDistance
                        if (capture != null && trunk != null && distance != null && alignmentStable) {
                            viewModel.onPhoneCaptureStarted()
                            capture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        val rotationDegrees = image.imageInfo.rotationDegrees
                                        val bytes = normalizeCapturedJpeg(image)
                                        val focalRatio = currentOptics.horizontalFocalRatio(rotationDegrees)
                                        image.close()
                                        if (bytes == null) {
                                            viewModel.onPhoneCameraError("Could not decode the captured phone image")
                                        } else {
                                            viewModel.onPhoneCameraCaptured(
                                                bytes,
                                                distance,
                                                focalRatio,
                                                android.graphics.RectF(trunk.rect),
                                                currentOptics.isCalibrated
                                            )
                                        }
                                    }
                                    override fun onError(exception: ImageCaptureException) {
                                        viewModel.onPhoneCameraError(
                                            exception.message ?: "Phone camera capture failed"
                                        )
                                    }
                                }
                            )
                        } else {
                            viewModel.onPhoneCameraError("Center the detected trunk, hold steady, and enter its distance")
                        }
                    },
                    enabled = canTrigger,
                    modifier = Modifier.size(78.dp)
                ) {
                    Icon(Icons.Default.Camera, "Trigger", tint = BgDeep, modifier = Modifier.size(36.dp))
                }
            }
        }

        // ── Processing overlay ───────────────────────────────────────────
        if (uiState == DbhUiState.PROCESSING || uiState == DbhUiState.CAPTURING) {
            Box(
                modifier = Modifier.fillMaxSize().background(BgDeep.copy(alpha = 0.75f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = ForestTeal, modifier = Modifier.size(54.dp), strokeWidth = 3.5.dp)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        if (uiState == DbhUiState.CAPTURING) "Capturing Frame…" else "Detecting Trunk and Refining Edges…",
                        color = TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Phone intrinsics · Sobel gradients · IQR rejection",
                        color = TextSecondary, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

// ── Helpers ────────────────────────────────────────────────────────────────

private data class PhoneCameraOptics(
    val focalRatioX: Float,
    val focalRatioY: Float,
    val isCalibrated: Boolean
) {
    fun horizontalFocalRatio(rotationDegrees: Int): Float =
        if (rotationDegrees == 90 || rotationDegrees == 270) focalRatioY else focalRatioX

    companion object {
        fun fallback() = PhoneCameraOptics(0.85f, 0.85f, false)

        @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
        fun from(cameraInfo: Camera2CameraInfo): PhoneCameraOptics {
            val intrinsic = cameraInfo.getCameraCharacteristic(
                CameraCharacteristics.LENS_INTRINSIC_CALIBRATION
            )
            val sensorRect = cameraInfo.getCameraCharacteristic(
                CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE
            ) ?: cameraInfo.getCameraCharacteristic(
                CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE
            )
            if (intrinsic != null && intrinsic.size >= 2 && sensorRect != null) {
                val ratioX = intrinsic[0] / sensorRect.width().toFloat()
                val ratioY = intrinsic[1] / sensorRect.height().toFloat()
                if (ratioX.isFinite() && ratioY.isFinite() && ratioX > 0f && ratioY > 0f) {
                    return PhoneCameraOptics(ratioX, ratioY, true)
                }
            }

            val focalMm = cameraInfo.getCameraCharacteristic(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
            )?.firstOrNull()
            val sensorSize: SizeF? = cameraInfo.getCameraCharacteristic(
                CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
            )
            if (focalMm != null && sensorSize != null && sensorSize.width > 0f && sensorSize.height > 0f) {
                return PhoneCameraOptics(
                    focalRatioX = focalMm / sensorSize.width,
                    focalRatioY = focalMm / sensorSize.height,
                    isCalibrated = true
                )
            }
            return fallback()
        }
    }
}

/** Convert CameraX's unrotated in-memory JPEG into upright JPEG pixels. */
private fun normalizeCapturedJpeg(image: ImageProxy): ByteArray? = try {
    val buffer = image.planes[0].buffer.duplicate()
    val encoded = ByteArray(buffer.remaining())
    buffer.get(encoded)
    val decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.size) ?: return null
    val upright = rotateBitmap(decoded, image.imageInfo.rotationDegrees.toFloat())
    ByteArrayOutputStream().use { output ->
        if (!upright.compress(Bitmap.CompressFormat.JPEG, 95, output)) return null
        output.toByteArray()
    }
} catch (e: Exception) {
    null
}

/** Draw corner brackets framing guide (used before first detection arrives) */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.StaticFramingGuide(
    w: Float, h: Float, color: Color
) {
    val l = w * 0.20f; val r = w * 0.80f
    val t = h * 0.12f; val b = h * 0.88f
    val bL = 30f
    drawLine(color, Offset(l, t), Offset(l + bL, t), 3.5f)
    drawLine(color, Offset(l, t), Offset(l, t + bL), 3.5f)
    drawLine(color, Offset(r, t), Offset(r - bL, t), 3.5f)
    drawLine(color, Offset(r, t), Offset(r, t + bL), 3.5f)
    drawLine(color, Offset(l, b), Offset(l + bL, b), 3.5f)
    drawLine(color, Offset(l, b), Offset(l, b - bL), 3.5f)
    drawLine(color, Offset(r, b), Offset(r - bL, b), 3.5f)
    drawLine(color, Offset(r, b), Offset(r, b - bL), 3.5f)
}

/** Convert ImageProxy to Bitmap (RGBA_8888 format, returned from ImageAnalysis) */
private fun ImageProxy.toRgbaBitmap(): Bitmap? = try {
    val plane = planes[0]
    val buffer = plane.buffer.duplicate()
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(bytes))
    bmp
} catch (e: Exception) { null }

/** Rotate bitmap to correct phone orientation */
private fun rotateBitmap(bmp: Bitmap, degrees: Float): Bitmap {
    if (degrees == 0f) return bmp
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
}

/** Small HUD chip for detection stats */
@Composable
private fun DetectionChip(label: String, value: String, color: Color) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(BgDeep.copy(alpha = 0.82f))
            .border(1.dp, color.copy(alpha = 0.5f), MaterialTheme.shapes.small)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, fontSize = 8.sp, letterSpacing = 0.8.sp)
        Text(value, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
private fun TelemetryRow(telemetry: TelemetryFrame) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        TelemetryChip("POD RANGE", if (telemetry.rangeValid) String.format("%.2f m", telemetry.rangeM) else "Manual", telemetry.rangeValid)
        TelemetryChip("QUALITY", if (telemetry.rangeQuality > 0) String.format("%.0f%%", telemetry.rangeQuality * 100) else "—", telemetry.rangeQuality > 0)
        TelemetryChip("MOTION", if (telemetry.motionBelowThreshold) "Steady" else "Moving", telemetry.motionBelowThreshold)
        TelemetryChip("BAT", if (telemetry.batteryPercent > 0) "${telemetry.batteryPercent}%" else "—", telemetry.batteryPercent > 0)
    }
}

@Composable
private fun TelemetryChip(label: String, value: String, good: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(BgElevated.copy(alpha = 0.85f))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.labelLarge, color = if (good) SensorGreen else SensorRed, fontWeight = FontWeight.Bold)
    }
}
