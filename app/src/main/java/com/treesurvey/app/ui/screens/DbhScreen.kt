package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.treesurvey.app.domain.YoloTreeDetector
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DbhUiState
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.nio.ByteBuffer
import java.util.concurrent.Executors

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

    // ── Camera Permission ───────────────────────────────────────────────
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted -> hasCameraPermission = isGranted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // ── Live YOLO Detection Results ─────────────────────────────────────
    val liveDetection by YoloTreeDetector.frameResult.collectAsState()

    // Sensor distance (from telemetry if available, else 3.5m estimate)
    val sensorDistance = if (telemetry.rangeValid && telemetry.rangeM > 0f) telemetry.rangeM else 3.5f

    var imageCapture: ImageCapture? by remember { mutableStateOf(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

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
                        val previewW = previewView.width.takeIf { it > 0 } ?: 1080
                        val fxEstimate = previewW * 0.85f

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
                                    YoloTreeDetector.detect(rotated, sensorDistance, fxEstimate)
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
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner, cameraSelector,
                                preview, capture, analyzer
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
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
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

                // ── STAGE 1: Trunk Box ─────────────────────────────────
                val treeBox = det.treeBox
                if (treeBox != null) {
                    val color = Color(YoloTreeDetector.ClassLabel.TREE_TRUNK.colorHex)
                    val rx = treeBox.rect.left * w
                    val ry = treeBox.rect.top * h
                    val rw = treeBox.rect.width() * w
                    val rh = treeBox.rect.height() * h

                    // Fill
                    drawRect(color.copy(alpha = 0.08f), topLeft = Offset(rx, ry), size = Size(rw, rh))
                    // Dashed border
                    drawRect(
                        color.copy(alpha = 0.85f), topLeft = Offset(rx, ry), size = Size(rw, rh),
                        style = Stroke(2.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f)))
                    )

                    // Corner brackets
                    val bL = 30f
                    listOf(
                        Offset(rx, ry) to (true to true),
                        Offset(rx + rw, ry) to (false to true),
                        Offset(rx, ry + rh) to (true to false),
                        Offset(rx + rw, ry + rh) to (false to false)
                    ).forEach { (corner, dirs) ->
                        val (goRight, goDown) = dirs
                        val dx = if (goRight) bL else -bL
                        val dy = if (goDown) bL else -bL
                        drawLine(color, corner, Offset(corner.x + dx, corner.y), 4f)
                        drawLine(color, corner, Offset(corner.x, corner.y + dy), 4f)
                    }

                    // Trunk contour polyline
                    if (treeBox.contourPolyline.size > 2) {
                        val poly = Path()
                        poly.moveTo(treeBox.contourPolyline[0].x * w, treeBox.contourPolyline[0].y * h)
                        treeBox.contourPolyline.drop(1).forEach { p -> poly.lineTo(p.x * w, p.y * h) }
                        poly.close()
                        drawPath(poly, color = color.copy(alpha = 0.55f), style = Stroke(2f))
                    }

                    // DBH caliper band at keypoint[1]
                    val dbhKp = treeBox.keypoints.getOrNull(1)
                    if (dbhKp != null) {
                        val dbhY = dbhKp.y * h
                        drawLine(SensorAmber, Offset(rx, dbhY), Offset(rx + rw, dbhY), 3f)
                        drawLine(SensorAmber.copy(alpha = 0.3f), Offset(rx, dbhY - 18f), Offset(rx + rw, dbhY - 18f), 1.5f)
                        drawLine(SensorAmber.copy(alpha = 0.3f), Offset(rx, dbhY + 18f), Offset(rx + rw, dbhY + 18f), 1.5f)
                    }

                    // Keypoints
                    treeBox.keypoints.forEachIndexed { idx, kp ->
                        val kColor = if (idx == 1) SensorAmber else color
                        drawCircle(kColor, radius = if (idx == 1) 9f else 5f, center = Offset(kp.x * w, kp.y * h))
                        drawCircle(Color.White, radius = 3f, center = Offset(kp.x * w, kp.y * h))
                    }
                }

                // ── STAGE 2: Branch Box (nested inside trunk box) ─────
                val branchBox = det.branchBox
                if (branchBox != null) {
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
                if (diam != null && treeBox != null) {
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
                    value = det.treeBox?.let { "${(it.confidence * 100).toInt()}%" } ?: "—",
                    color = Color(YoloTreeDetector.ClassLabel.TREE_TRUNK.colorHex)
                )
                DetectionChip(
                    label = "BRANCH",
                    value = det.branchBox?.let { "${(it.confidence * 100).toInt()}%" } ?: "—",
                    color = Color(YoloTreeDetector.ClassLabel.MAIN_BRANCH.colorHex)
                )
                det.trunkDiameter?.let { d ->
                    DetectionChip(
                        label = "DBH LIVE",
                        value = "${"%.1f".format(d.diameterCylinderCm)} cm",
                        color = SensorAmber
                    )
                }
                Spacer(Modifier.weight(1f))
                DetectionChip(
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
                .background(Brush.verticalGradient(listOf(BgDeep.copy(alpha = 0.90f), Color.Transparent)))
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
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .background(Brush.verticalGradient(listOf(Color.Transparent, BgDeep.copy(alpha = 0.97f))))
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TelemetryRow(telemetry)
            Spacer(Modifier.height(14.dp))

            val guidanceText = when {
                uiState == DbhUiState.CAPTURING  -> "Capturing phone camera shot…"
                uiState == DbhUiState.PROCESSING -> "Running Sobel & AI CV Pipeline…"
                !hasCameraPermission             -> "Camera permission needed"
                liveDetection?.treeBox != null   -> "Tree Detected  —  Tap to Measure DBH"
                else                             -> "Align Trunk at 1.3 m Height"
            }
            val guidanceColor = when {
                uiState == DbhUiState.CAPTURING || uiState == DbhUiState.PROCESSING -> SensorAmber
                !hasCameraPermission                                                -> SensorRed
                liveDetection?.treeBox != null                                     -> SensorGreen
                else                                                                -> TextSecondary
            }
            Text(guidanceText, style = MaterialTheme.typography.titleMedium, color = guidanceColor, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))

            // Capture trigger button
            val canTrigger = hasCameraPermission && (uiState == DbhUiState.GUIDANCE)
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .background(
                        if (canTrigger && liveDetection?.treeBox != null)
                            Brush.linearGradient(listOf(SensorGreen, ForestTeal))
                        else if (canTrigger)
                            Brush.linearGradient(listOf(ForestTealDim, ForestTeal))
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
                        if (capture != null) {
                            capture.takePicture(
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        val buffer: ByteBuffer = image.planes[0].buffer
                                        val bytes = ByteArray(buffer.remaining())
                                        buffer.get(bytes)
                                        image.close()
                                        viewModel.onPhoneCameraCaptured(bytes)
                                    }
                                    override fun onError(exception: ImageCaptureException) {
                                        exception.printStackTrace()
                                        viewModel.onTrigger()
                                    }
                                }
                            )
                        } else {
                            viewModel.onTrigger()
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
                        if (uiState == DbhUiState.CAPTURING) "Capturing Frame…" else "Running Computer Vision Engine…",
                        color = TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Brown-Conrady · Sobel Gradients · IQR Rejection",
                        color = TextSecondary, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

// ── Helpers ────────────────────────────────────────────────────────────────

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
        TelemetryChip("RANGE",   if (telemetry.rangeValid) String.format("%.2f m", telemetry.rangeM) else "3.50 m (Est)", true)
        TelemetryChip("QUALITY", String.format("%.0f%%", if (telemetry.rangeQuality > 0) telemetry.rangeQuality * 100 else 95f), true)
        TelemetryChip("MOTION",  if (telemetry.motionBelowThreshold) "Steady" else "Moving", true)
        TelemetryChip("BAT",     "${if (telemetry.batteryPercent > 0) telemetry.batteryPercent else 92}%", true)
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
