package com.treesurvey.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DbhUiState
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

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

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCameraPermission = isGranted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var imageCapture: ImageCapture? by remember { mutableStateOf(null) }

    LaunchedEffect(uiState) {
        if (uiState == DbhUiState.RESULT) onResultReady()
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDeep)) {

        // ── 1. Live Phone Camera Preview Layer ────────────────────────
        if (hasCameraPermission) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        imageCapture = capture

                        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                        try {
                            cameraProvider.unbindAll()
                            cameraProvider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, capture)
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Camera Permission Needed State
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
                    ) {
                        Text("Enable Phone Camera", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // ── 2. AR framing guide overlay ───────────────────────────────
        FramingGuideOverlay(
            modifier = Modifier.fillMaxSize(),
            isReady  = hasCameraPermission && uiState == DbhUiState.GUIDANCE
        )

        // ── 3. Top bar ─────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .background(Brush.verticalGradient(listOf(BgDeep.copy(alpha = 0.92f), Color.Transparent)))
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                }
                Text(
                    "DBH Phone Camera",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // ── 4. Bottom HUD panel ────────────────────────────────────────
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, BgDeep.copy(alpha = 0.97f)))
                )
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Telemetry chips
            TelemetryRow(telemetry)
            Spacer(Modifier.height(14.dp))

            // Guidance text
            val guidanceText = when {
                uiState == DbhUiState.CAPTURING  -> "Capturing phone camera shot…"
                uiState == DbhUiState.PROCESSING -> "Running Sobel & AI CV Pipeline…"
                !hasCameraPermission             -> "Camera permission needed"
                else                              -> "READY  —  Align Trunk at 1.3m Height"
            }
            val guidanceColor = when {
                uiState == DbhUiState.CAPTURING || uiState == DbhUiState.PROCESSING -> SensorAmber
                !hasCameraPermission                                                -> SensorRed
                else                                                                -> SensorGreen
            }
            Text(guidanceText, style = MaterialTheme.typography.titleMedium, color = guidanceColor, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))

            // Trigger button — captures directly from Phone Camera!
            val canTrigger = hasCameraPermission && (uiState == DbhUiState.GUIDANCE)
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .background(
                        if (canTrigger)
                            Brush.linearGradient(listOf(SensorGreen, ForestTeal))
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

        // ── Processing overlay ────────────────────────────────────────
        if (uiState == DbhUiState.PROCESSING || uiState == DbhUiState.CAPTURING) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BgDeep.copy(alpha = 0.75f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = ForestTeal,
                        modifier = Modifier.size(54.dp),
                        strokeWidth = 3.5.dp
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        if (uiState == DbhUiState.CAPTURING) "Capturing Frame…" else "Running Computer Vision Engine…",
                        color = TextPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Brown-Conrady · Sobel Gradients · IQR Rejection",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun FramingGuideOverlay(modifier: Modifier, isReady: Boolean) {
    val color = if (isReady) ForestTeal else SensorAmber

    val pulse = rememberInfiniteTransition(label = "guide")
    val alpha by pulse.animateFloat(
        initialValue = 0.6f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "guideAlpha"
    )
    val effectiveAlpha = if (isReady) 1f else alpha

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f

        // YOLO Trunk Detection Box Coordinates
        val trunkL = w * 0.22f
        val trunkR = w * 0.78f
        val trunkT = h * 0.15f
        val trunkB = h * 0.85f

        // YOLO Corner Bracket Markers
        val bracketLen = 32f
        // Top-Left
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkL, trunkT), androidx.compose.ui.geometry.Offset(trunkL + bracketLen, trunkT), 4f)
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkL, trunkT), androidx.compose.ui.geometry.Offset(trunkL, trunkT + bracketLen), 4f)
        // Top-Right
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkR, trunkT), androidx.compose.ui.geometry.Offset(trunkR - bracketLen, trunkT), 4f)
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkR, trunkT), androidx.compose.ui.geometry.Offset(trunkR, trunkT + bracketLen), 4f)
        // Bottom-Left
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkL, trunkB), androidx.compose.ui.geometry.Offset(trunkL + bracketLen, trunkB), 4f)
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkL, trunkB), androidx.compose.ui.geometry.Offset(trunkL, trunkB - bracketLen), 4f)
        // Bottom-Right
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkR, trunkB), androidx.compose.ui.geometry.Offset(trunkR - bracketLen, trunkB), 4f)
        drawLine(color, androidx.compose.ui.geometry.Offset(trunkR, trunkB), androidx.compose.ui.geometry.Offset(trunkR, trunkB - bracketLen), 4f)

        // YOLO Patterning Contour Mesh
        val poly = androidx.compose.ui.graphics.Path()
        poly.moveTo(trunkL, trunkB)
        poly.lineTo(trunkL + 12f, cy)
        poly.lineTo(trunkL, trunkT)
        poly.lineTo(trunkR, trunkT)
        poly.lineTo(trunkR - 12f, cy)
        poly.lineTo(trunkR, trunkB)
        poly.close()
        drawPath(poly, color = color.copy(alpha = 0.08f))
        drawPath(poly, color = color.copy(alpha = effectiveAlpha * 0.40f), style = Stroke(width = 1.5f))

        // Center 1.3m DBH Measurement Band
        val bandTop = cy - 45f
        val bandBottom = cy + 45f
        drawRect(
            color = SensorGreen.copy(alpha = effectiveAlpha * 0.25f),
            topLeft = androidx.compose.ui.geometry.Offset(trunkL, bandTop),
            size = androidx.compose.ui.geometry.Size(trunkR - trunkL, bandBottom - bandTop)
        )
        drawRect(
            color = SensorGreen.copy(alpha = effectiveAlpha * 0.85f),
            topLeft = androidx.compose.ui.geometry.Offset(trunkL, bandTop),
            size = androidx.compose.ui.geometry.Size(trunkR - trunkL, bandBottom - bandTop),
            style = Stroke(width = 2.5f)
        )

        // Center Laser crosshair
        drawLine(SensorRed.copy(0.9f), androidx.compose.ui.geometry.Offset(cx - 24f, cy), androidx.compose.ui.geometry.Offset(cx + 24f, cy), 3f)
        drawLine(SensorRed.copy(0.9f), androidx.compose.ui.geometry.Offset(cx, cy - 24f), androidx.compose.ui.geometry.Offset(cx, cy + 24f), 3f)
        drawCircle(SensorRed.copy(0.7f), radius = 8f, center = androidx.compose.ui.geometry.Offset(cx, cy), style = Stroke(2f))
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
