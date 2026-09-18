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
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.treesurvey.app.domain.YoloTreeDetector
import java.util.concurrent.Executors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.treesurvey.app.domain.SurveyLocationTracker
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.network.model.TelemetryFrame
import com.treesurvey.app.ui.components.*
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DbhUiState
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.io.ByteArrayOutputStream
import java.util.Locale

private enum class DbhCaptureSource { PHONE, TREEPOD }

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun DbhScreen(
    viewModel: DbhViewModel,
    onResultReady: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState by viewModel.uiState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val handshake by ConnectionManager.getInstance(context).handshake.collectAsState()
    val isPodConnected = handshake != null || (telemetry.rangeValid && telemetry.rangeM in 0.3f..35f)

    var manualDistanceText by remember { mutableStateOf("") }
    var phoneOptics by remember { mutableStateOf(PhoneCameraOptics.fallback()) }
    var captureSource by remember { mutableStateOf(DbhCaptureSource.PHONE) }

    // PONO supplies slant range. Pose is handled by rejection gates; applying a
    // cosine correction here would require a separately validated geometry model.
    val sensorSlantM = telemetry.rangeM
    val activeSensorDistance = if (telemetry.rangeValid && !telemetry.isStale && telemetry.rangeM in 0.3f..35f) {
        telemetry.rangeM
    } else null

    val manualDistance = manualDistanceText.toFloatOrNull()?.takeIf { it in 0.3f..35f }
    val measurementDistance = activeSensorDistance ?: manualDistance

    val currentDistance by rememberUpdatedState(measurementDistance ?: 1f)
    val currentOptics by rememberUpdatedState(phoneOptics)

    // Camera and Location Permissions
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
        SurveyLocationTracker.start(context)
        if (!hasCameraPermission || !hasLocationPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    LaunchedEffect(uiState) {
        if (uiState == DbhUiState.RESULT) {
            onResultReady()
        }
    }

    val liveYoloResult by YoloTreeDetector.frameResult.collectAsState()
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    var imageCapture: ImageCapture? by remember { mutableStateOf(null) }
    var activeCameraProvider: ProcessCameraProvider? by remember { mutableStateOf(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeCameraProvider?.unbindAll()
            imageCapture = null
            analysisExecutor.shutdown()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDeep)) {

        // ── 1. Fullscreen Phone Camera Preview with Real-Time YOLO Trunk Analysis ─────
        if (hasCameraPermission) {
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val cameraProvider = cameraProviderFuture.get()
                        activeCameraProvider = cameraProvider

                        // Fast Preview use case
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                        // High-resolution Capture use case
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        imageCapture = capture

                        // Real-time YOLO Trunk Detection Analyzer (15-30 FPS)
                        val analyzer = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                            .build()

                        analyzer.setAnalyzer(analysisExecutor) { imageProxy ->
                            try {
                                val bmp = imageProxy.toBitmap()
                                val deg = imageProxy.imageInfo.rotationDegrees.toFloat()
                                val rotated = if (deg != 0f) {
                                    val m = Matrix().apply { postRotate(deg) }
                                    Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                                } else bmp
                                val previewW = previewView.width.takeIf { it > 0 } ?: 1080
                                val fx = previewW * 0.85f
                                val currentDist = measurementDistance ?: 1.5f
                                YoloTreeDetector.detect(rotated, currentDist, fx)
                            } catch (_: Exception) {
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
            // Camera Permission Needed (Glass Card)
            Box(
                modifier = Modifier.fillMaxSize().background(BgDeep).padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    ) {
                        Icon(
                            Icons.Default.CameraAlt,
                            contentDescription = null,
                            tint = NeonGreen,
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Camera Access Required",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "TreeGrid needs camera access to capture tree trunks and calculate diameter (DBH).",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Spacer(Modifier.height(20.dp))
                        GlassButton(
                            text = "Enable Camera",
                            onClick = {
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.CAMERA,
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            },
                            accentColor = NeonGreen
                        )
                    }
                }
            }
        }

        // ── 2. Dynamic AR DBH Caliper & Holographic Cylinder Viewfinder ───
        if (hasCameraPermission) {
            val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "arDbhAnimation")

            // Vertical scanning laser beam
            val scanPhase by infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = androidx.compose.animation.core.tween(2400, easing = androidx.compose.animation.core.LinearEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "scanPhase"
            )

            // Pulsing caliper expansion
            val caliperPulse by infiniteTransition.animateFloat(
                initialValue = 0.95f,
                targetValue = 1.05f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "caliperPulse"
            )

            // Scanning laser opacity
            val scanAlpha by infiniteTransition.animateFloat(
                initialValue = 0.40f,
                targetValue = 0.85f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "scanAlpha"
            )

            val isManualCentering = captureSource == DbhCaptureSource.TREEPOD
            val isPodLevelAndSteady = isPodConnected && !telemetry.isStale && telemetry.rangeValid &&
                telemetry.motionBelowThreshold &&
                kotlin.math.abs(telemetry.pitchDeg) <= 12f && kotlin.math.abs(telemetry.rollDeg) <= 8f

            val detectedTrunk = liveYoloResult?.treeBox
            val trunkRect = detectedTrunk?.rect
            val hasTrunk = trunkRect != null && detectedTrunk.confidence > 0.30f
            val confPct = ((detectedTrunk?.confidence ?: 0f) * 100).toInt()
            val estDbh = liveYoloResult?.trunkDiameter?.diameterCylinderCm ?: 0f

            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Trunk ROI Bounding Region
                // In Manual Centering mode (ESP32), center framing is fixed at optical boresight.
                // In Phone Auto-Detect mode, snaps dynamically to YOLO detection.
                val left = if (isManualCentering) w * 0.26f else if (hasTrunk) (trunkRect!!.left * w).coerceIn(0f, w - 30f) else w * 0.20f
                val right = if (isManualCentering) w * 0.74f else if (hasTrunk) (trunkRect!!.right * w).coerceIn(left + 30f, w) else w * 0.80f
                val top = if (isManualCentering) h * 0.16f else if (hasTrunk) (trunkRect!!.top * h).coerceIn(0f, h - 30f) else h * 0.20f
                val bottom = if (isManualCentering) h * 0.74f else if (hasTrunk) (trunkRect!!.bottom * h).coerceIn(top + 30f, h) else h * 0.70f
                val cy = h * 0.45f // 1.3 m Breast Height Elevation Plane

                val isCentered = if (isManualCentering) isPodLevelAndSteady else kotlin.math.abs((left + right) / 2f - w / 2f) < w * 0.14f
                val highlightColor = if (isManualCentering) {
                    if (isPodLevelAndSteady) NeonGreen else NeonAmber
                } else {
                    if (hasTrunk && isCentered) NeonGreen else if (hasTrunk) NeonCyan else NeonGreen.copy(alpha = 0.85f)
                }

                // If real-time trunk is detected in phone mode, draw glowing bounding overlay
                if (hasTrunk && !isManualCentering) {
                    drawRect(
                        color = highlightColor.copy(alpha = 0.18f),
                        topLeft = Offset(left, top),
                        size = androidx.compose.ui.geometry.Size(right - left, bottom - top)
                    )
                    drawRect(
                        color = highlightColor,
                        topLeft = Offset(left, top),
                        size = androidx.compose.ui.geometry.Size(right - left, bottom - top),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f)
                    )
                } else if (isManualCentering) {
                    // Manual Centering Framing Zone (Subtle tint to guide tree trunk alignment)
                    drawRect(
                        color = highlightColor.copy(alpha = 0.08f),
                        topLeft = Offset(left, top),
                        size = androidx.compose.ui.geometry.Size(right - left, bottom - top)
                    )
                    drawRect(
                        color = highlightColor.copy(alpha = 0.4f),
                        topLeft = Offset(left, top),
                        size = androidx.compose.ui.geometry.Size(right - left, bottom - top),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 1.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
                        )
                    )
                }

                // 1. Futuristic Corner Targeting Brackets
                val bracketLen = if (isManualCentering) 44f else 36f
                val bracketColor = highlightColor.copy(alpha = if (isManualCentering) 0.95f else 0.85f)
                val strokeW = if (isManualCentering) 3.5f else 3f

                // Top-Left
                drawLine(bracketColor, Offset(left, top), Offset(left + bracketLen, top), strokeW)
                drawLine(bracketColor, Offset(left, top), Offset(left, top + bracketLen), strokeW)
                // Top-Right
                drawLine(bracketColor, Offset(right, top), Offset(right - bracketLen, top), strokeW)
                drawLine(bracketColor, Offset(right, top), Offset(right, top + bracketLen), strokeW)
                // Bottom-Left
                drawLine(bracketColor, Offset(left, bottom), Offset(left + bracketLen, bottom), strokeW)
                drawLine(bracketColor, Offset(left, bottom), Offset(left, bottom - bracketLen), strokeW)
                // Bottom-Right
                drawLine(bracketColor, Offset(right, bottom), Offset(right - bracketLen, bottom), strokeW)
                drawLine(bracketColor, Offset(right, bottom), Offset(right, bottom - bracketLen), strokeW)

                // 2. Central Alignment Guide (Primary vertical axis for manual alignment)
                drawLine(
                    color = highlightColor.copy(alpha = if (isManualCentering) 0.75f else 0.35f),
                    start = Offset(w / 2f, top),
                    end = Offset(w / 2f, bottom),
                    strokeWidth = if (isManualCentering) 2.5f else 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                )

                // 3. Dynamic Laser Scanning Plane
                val scanY = top + (bottom - top) * scanPhase
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            highlightColor.copy(alpha = scanAlpha * 0.3f),
                            highlightColor.copy(alpha = scanAlpha),
                            highlightColor.copy(alpha = scanAlpha * 0.3f),
                            Color.Transparent
                        )
                    ),
                    start = Offset(left - 20f, scanY),
                    end = Offset(right + 20f, scanY),
                    strokeWidth = 3f
                )

                // 4. Breast Height (1.3 m) Holographic Caliper Band
                val caliperWidth = if (isManualCentering) (right - left) else if (hasTrunk) (right - left) else (right - left) * 0.85f * caliperPulse
                val caliperLeft = if (isManualCentering) left else if (hasTrunk) left else (w - caliperWidth) / 2f
                val caliperRight = if (isManualCentering) right else if (hasTrunk) right else (w + caliperWidth) / 2f

                // Caliper horizontal bar
                drawLine(
                    color = highlightColor,
                    start = Offset(caliperLeft, cy),
                    end = Offset(caliperRight, cy),
                    strokeWidth = 3f
                )

                // Caliper left/right jaws (vertical tick marks)
                val jawHeight = 32f
                drawLine(highlightColor, Offset(caliperLeft, cy - jawHeight), Offset(caliperLeft, cy + jawHeight), strokeWidth = 4f)
                drawLine(highlightColor, Offset(caliperRight, cy - jawHeight), Offset(caliperRight, cy + jawHeight), strokeWidth = 4f)

                // Holographic cylinder perspective slice (perspective ellipse at breast height)
                drawOval(
                    color = highlightColor.copy(alpha = 0.22f),
                    topLeft = Offset(caliperLeft, cy - 20f),
                    size = androidx.compose.ui.geometry.Size(caliperWidth, 40f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 1.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                    )
                )

                // Central Crosshair Target
                drawCircle(if (isCentered) NeonGreen else highlightColor, radius = 4f, center = Offset(w / 2f, cy))
                drawCircle(
                    (if (isCentered) NeonGreen else highlightColor).copy(alpha = 0.4f),
                    radius = 14f,
                    center = Offset(w / 2f, cy),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f)
                )
            }

            // Live AR HUD Chip Floating over Viewfinder
            val isCenteredFlag = if (isManualCentering) {
                isPodLevelAndSteady
            } else if (hasTrunk) {
                val b = trunkRect!!
                kotlin.math.abs(b.centerX() - 0.5f) < 0.14f
            } else false

            val hudText = when {
                isManualCentering && !isPodConnected -> "ESP32 CAM: CONNECT TREEPOD VIA WI-FI / USB"
                isManualCentering && !telemetry.rangeValid -> "ESP32 CAM: AIM LIDAR AT TRUNK (RANGE NEEDED)"
                isManualCentering && !telemetry.motionBelowThreshold -> "ESP32 CAM: HOLD TREEPOD STEADY"
                isManualCentering && kotlin.math.abs(telemetry.pitchDeg) > 12f ->
                    "LEVEL PITCH: ${String.format(Locale.US, "%+.1f°", telemetry.pitchDeg)} (MAX ±12°)"
                isManualCentering && kotlin.math.abs(telemetry.rollDeg) > 8f ->
                    "LEVEL ROLL: ${String.format(Locale.US, "%+.1f°", telemetry.rollDeg)} (MAX ±8°)"
                isManualCentering -> "🎯 MANUAL CENTERING: KEEP TRUNK IN CENTER RETICLE · READY"
                hasTrunk && isCenteredFlag -> "✓ AI TRUNK LOCKED ($confPct%) · LIVE DBH: ~${String.format(Locale.US, "%.1f", estDbh)} cm"
                hasTrunk -> "● TRUNK DETECTED ($confPct%) · CENTER TO LOCK · DBH ~${String.format(Locale.US, "%.1f", estDbh)} cm"
                else -> "AR 1.3m DBH SCANNER · SCANNING FOR TRUNK..."
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = (-110).dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xD0071813),
                    border = BorderStroke(
                        1.dp,
                        if (isCenteredFlag) NeonGreen.copy(alpha = 0.85f)
                        else if (isManualCentering) NeonAmber.copy(alpha = 0.8f)
                        else if (hasTrunk) NeonCyan.copy(alpha = 0.7f)
                        else NeonGreen.copy(alpha = 0.4f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (isCenteredFlag) NeonGreen else if (isManualCentering) NeonAmber else if (hasTrunk) NeonCyan else NeonAmber)
                        )
                        Text(
                            hudText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isCenteredFlag) NeonGreen else if (isManualCentering) NeonAmber else if (hasTrunk) NeonCyan else TextPrimary,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }
        }

        // ── 3. Top Glass Bar ─────────────────────────────────────────
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = Color(0x35081A14),
                borderColor = Color(0x40FFFFFF)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                        size = 38.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "DBH Measurement",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            if (isPodConnected) "TreePod Telemetry Active" else "Phone Camera Field Mode",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPodConnected) NeonGreen else NeonCyan,
                            fontSize = 11.sp
                        )
                    }
                    GlassBadge(
                        text = if (isPodConnected) "POD LINKED" else "PHONE",
                        color = if (isPodConnected) NeonGreen else NeonCyan
                    )
                }
            }
        }

        // ── 4. Bottom Glass Deck & Shutter Control ──────────────────
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = captureSource == DbhCaptureSource.PHONE,
                    onClick = { captureSource = DbhCaptureSource.PHONE },
                    label = { Text("Phone camera") },
                    leadingIcon = { Icon(Icons.Default.PhoneAndroid, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = captureSource == DbhCaptureSource.TREEPOD,
                    onClick = { captureSource = DbhCaptureSource.TREEPOD },
                    enabled = isPodConnected,
                    label = { Text("ESP camera") },
                    leadingIcon = { Icon(Icons.Default.CameraAlt, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Location status pill
            CaptureLocationStatus(viewModel)

            // Real-Time Sensor Telemetry Card (Glassmorphism)
            if (activeSensorDistance != null || isPodConnected) {
                val displayDistance = activeSensorDistance ?: telemetry.rangeM
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = NeonGreen.copy(alpha = 0.5f),
                    backgroundColor = Color(0x380A2218)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(NeonGreen)
                            )
                            Text(
                                "LIVE TREEPOD SENSOR (AUTOMATIC)",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                color = NeonGreen,
                                letterSpacing = 1.sp
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                if (displayDistance > 0f) String.format(Locale.US, "%.2f", displayDistance) else "--.--",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = NeonGreen
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "m (slant)",
                                fontSize = 13.sp,
                                color = TextSecondary,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                        }
                        Text(
                            String.format(
                                Locale.US,
                                "Raw PONO: %.2fm · Pitch: %+.1f° · Roll: %+.1f°",
                                sensorSlantM,
                                telemetry.pitchDeg,
                                telemetry.rollDeg
                            ),
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                // Manual Distance Input Card (Glassmorphism)
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = NeonCyan.copy(alpha = 0.4f),
                    backgroundColor = Color(0x38071813)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "ENTER DISTANCE TO TRUNK",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = NeonCyan,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = manualDistanceText,
                            onValueChange = { value ->
                                if (value.length <= 5 && value.all { it.isDigit() || it == '.' }) {
                                    manualDistanceText = value
                                }
                            },
                            modifier = Modifier.width(220.dp),
                            enabled = uiState != DbhUiState.CAPTURING && uiState != DbhUiState.PROCESSING,
                            singleLine = true,
                            label = { Text("Distance (m)", color = TextSecondary) },
                            placeholder = { Text("e.g. 3.50", color = TextSecondary.copy(alpha = 0.5f)) },
                            suffix = { Text("m", color = TextSecondary) },
                            isError = manualDistanceText.isNotEmpty() && measurementDistance == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NeonCyan,
                                unfocusedBorderColor = OutlineSoft,
                                focusedLabelColor = NeonCyan,
                                cursorColor = NeonCyan,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }
                }
            }

            // Compact Telemetry Info Strip
            if (isPodConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassCard(modifier = Modifier.weight(1f), backgroundColor = Color(0x20142A22)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Text("QUALITY", fontSize = 8.sp, color = TextSecondary)
                            Text(
                                if (telemetry.rangeQuality > 0) String.format(Locale.US, "%.0f%%", telemetry.rangeQuality * 100) else "—",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = NeonGreen
                            )
                        }
                    }
                    GlassCard(modifier = Modifier.weight(1f), backgroundColor = Color(0x20142A22)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Text("STABILITY", fontSize = 8.sp, color = TextSecondary)
                            Text(
                                if (telemetry.motionBelowThreshold) "STEADY" else "MOVING",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (telemetry.motionBelowThreshold) NeonGreen else NeonAmber
                            )
                        }
                    }
                    GlassCard(modifier = Modifier.weight(1f), backgroundColor = Color(0x20142A22)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Text("BATTERY", fontSize = 8.sp, color = TextSecondary)
                            Text(
                                if (telemetry.batteryPercent > 0) "${telemetry.batteryPercent}%" else "—",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }

            // Error notice
            if (errorMessage != null && uiState == DbhUiState.ERROR) {
                Text(
                    errorMessage!!,
                    color = SensorRed,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // ── Glass Shutter Button ─────────────────────────────────
            val guideTrunk = liveYoloResult?.treeBox
            val previewCentered = guideTrunk != null &&
                guideTrunk.confidence >= 0.45f &&
                kotlin.math.abs(guideTrunk.rect.centerX() - 0.5f) <= 0.12f
            val canTrigger = if (captureSource == DbhCaptureSource.TREEPOD) {
                isPodConnected && (uiState == DbhUiState.GUIDANCE || uiState == DbhUiState.ERROR)
            } else {
                hasCameraPermission && previewCentered && (uiState == DbhUiState.GUIDANCE || uiState == DbhUiState.ERROR) && measurementDistance != null
            }

            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = if (canTrigger) listOf(
                                NeonGreen.copy(alpha = 0.28f),
                                Color(0x1800FF88),
                                Color(0x0500FF88)
                            ) else listOf(
                                Color(0x20FFFFFF),
                                Color(0x08FFFFFF)
                            )
                        )
                    )
                    .border(
                        width = 2.5.dp,
                        brush = Brush.verticalGradient(
                            colors = if (canTrigger) listOf(
                                NeonGreen,
                                NeonCyan.copy(alpha = 0.6f)
                            ) else listOf(
                                Color(0x40FFFFFF),
                                Color(0x15FFFFFF)
                            )
                        ),
                        shape = CircleShape
                    )
                    .clickable(enabled = canTrigger) {
                        if (captureSource == DbhCaptureSource.TREEPOD) {
                            viewModel.onTrigger(null)
                            return@clickable
                        }
                        val distance = measurementDistance
                        if (distance != null) {
                            val capture = imageCapture
                            if (capture != null) {
                                viewModel.onPhoneCaptureStarted()
                                capture.takePicture(
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageCapturedCallback() {
                                        override fun onCaptureSuccess(image: ImageProxy) {
                                            val rotationDegrees = image.imageInfo.rotationDegrees
                                            val bytes = normalizeCapturedJpeg(image)
                                            val focalRatio = currentOptics.horizontalFocalRatio(rotationDegrees)
                                            val trunkRect = liveYoloResult?.treeBox?.rect
                                            image.close()
                                            if (bytes == null) {
                                                viewModel.onPhoneCameraError("Could not decode the captured image")
                                            } else {
                                                viewModel.onPhoneCameraCaptured(
                                                    jpegBytes = bytes,
                                                    rangeM = distance,
                                                    focalLengthRatio = focalRatio,
                                                    trunkBounds = trunkRect,
                                                    cameraIntrinsicsAvailable = currentOptics.isCalibrated
                                                )
                                            }
                                        }

                                        override fun onError(exception: ImageCaptureException) {
                                            viewModel.onPhoneCameraError(
                                                exception.message ?: "Camera capture failed"
                                            )
                                        }
                                    }
                                )
                            } else {
                                viewModel.onPhoneCameraError("Camera is not ready")
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                // Inner button core
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            if (canTrigger) Brush.linearGradient(
                                listOf(NeonGreen.copy(alpha = 0.85f), ForestTeal)
                            ) else Brush.linearGradient(
                                listOf(Color(0x30FFFFFF), Color(0x15FFFFFF))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (captureSource == DbhCaptureSource.TREEPOD) Icons.Default.CameraAlt else Icons.Default.PhoneAndroid,
                        contentDescription = "Capture Trunk",
                        tint = if (canTrigger) BgDeep else TextSecondary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Text(
                when {
                    captureSource == DbhCaptureSource.TREEPOD && canTrigger -> "Trunk centered manually · Tap to capture with ESP camera"
                    captureSource == DbhCaptureSource.TREEPOD && !isPodConnected -> "Connect TreePod via Wi-Fi/USB to enable ESP camera"
                    captureSource == DbhCaptureSource.TREEPOD && !telemetry.rangeValid -> "Aim TreePod LiDAR at trunk (valid distance required)"
                    captureSource == DbhCaptureSource.TREEPOD && !telemetry.motionBelowThreshold -> "Hold TreePod steady to capture"
                    captureSource == DbhCaptureSource.TREEPOD && kotlin.math.abs(telemetry.pitchDeg) > 12f ->
                        "Level TreePod pitch: ${String.format(Locale.US, "%+.1f°", telemetry.pitchDeg)} (limit ±12°)"
                    captureSource == DbhCaptureSource.TREEPOD && kotlin.math.abs(telemetry.rollDeg) > 8f ->
                        "Level TreePod roll: ${String.format(Locale.US, "%+.1f°", telemetry.rollDeg)} (limit ±8°)"
                    canTrigger -> "Phone guide ready · tap to capture and calculate DBH"
                    !previewCentered -> "Center one clear trunk inside the guide"
                    else -> "Provide distance to enable capture"
                },
                fontSize = 11.sp,
                color = if (canTrigger) TextPrimary else TextSecondary
            )
        }

        // ── 5. Processing Glass Overlay ──────────────────────────────
        AnimatedVisibility(
            visible = uiState == DbhUiState.PROCESSING || uiState == DbhUiState.CAPTURING,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC07120E)),
                contentAlignment = Alignment.Center
            ) {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .padding(24.dp),
                    borderColor = NeonGreen.copy(alpha = 0.5f),
                    backgroundColor = Color(0x4010261E)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp)
                    ) {
                        CircularProgressIndicator(
                            color = NeonGreen,
                            modifier = Modifier.size(52.dp),
                            strokeWidth = 3.5.dp
                        )
                        Spacer(Modifier.height(18.dp))
                        Text(
                            if (uiState == DbhUiState.CAPTURING) "Capturing Frame…" else "Segmenting Trunk & Computing DBH…",
                            color = TextPrimary,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Urban Street Trunk Model · Cylinder-Corrected DBH",
                            color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

// ── Camera Optics Helper ─────────────────────────────────────────────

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

private fun rotateBitmap(bmp: Bitmap, degrees: Float): Bitmap {
    if (degrees == 0f) return bmp
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
}
