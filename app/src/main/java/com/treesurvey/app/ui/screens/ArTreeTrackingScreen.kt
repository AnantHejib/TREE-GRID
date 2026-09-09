package com.treesurvey.app.ui.screens

import android.graphics.PointF
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.treesurvey.app.domain.ArTreeTracker
import com.treesurvey.app.domain.YoloTreeDetector
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.ArTreeViewModel
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

@Composable
fun ArTreeTrackingScreen(
    viewModel: ArTreeViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val targetMode by viewModel.targetMode.collectAsState()
    val show3dMesh by viewModel.show3dMesh.collectAsState()
    val showYoloVision by viewModel.showYoloVision.collectAsState()
    val yoloResult by viewModel.yoloResult.collectAsState()
    val manualDistance by viewModel.manualDistanceM.collectAsState()
    val caliperWidth by viewModel.caliperWidthPx.collectAsState()
    val startPoint by viewModel.startPoint.collectAsState()
    val endPoint by viewModel.endPoint.collectAsState()
    val measurement by viewModel.measurement.collectAsState()
    val isSaved by viewModel.isSaved.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()

    var showDistanceSlider by remember { mutableStateOf(false) }

    LaunchedEffect(isSaved) {
        if (isSaved) {
            delay(2000)
            viewModel.resetSaved()
        }
    }

    val sensorDistance = if (telemetry.rangeValid && telemetry.rangeM > 0f) telemetry.rangeM
                         else manualDistance
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }


    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // ── 1. Live Phone Camera Preview + Real-Time Frame Analysis ───────────────────
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    val cameraProvider = cameraProviderFuture.get()
                    val previewW = previewView.width.takeIf { it > 0 } ?: 1080
                    val fxEstimate = previewW * 0.85f

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                    // ── Real-time ImageAnalysis — feeds every frame into YoloTreeDetector
                    val analyzer = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()
                    analyzer.setAnalyzer(analysisExecutor) { imageProxy ->
                        try {
                            val bmp = runCatching { imageProxy.toBitmap() }.getOrNull()
                                ?: runCatching {
                                    val plane = imageProxy.planes[0]
                                    val buf = plane.buffer.duplicate()
                                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                                    android.graphics.Bitmap.createBitmap(
                                        imageProxy.width, imageProxy.height,
                                        android.graphics.Bitmap.Config.ARGB_8888
                                    ).also { b ->
                                        b.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(bytes))
                                    }
                                }.getOrNull()
                            if (bmp != null) {
                                val deg = imageProxy.imageInfo.rotationDegrees.toFloat()
                                val rotated = if (deg != 0f) {
                                    val m = android.graphics.Matrix().apply { postRotate(deg) }
                                    android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                                } else bmp
                                YoloTreeDetector.detect(rotated, sensorDistance, fxEstimate)
                            }
                        } catch (_: Exception) {
                        } finally {
                            imageProxy.close()
                        }
                    }

                    val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
                    try {
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner, cameraSelector, preview, analyzer
                        )
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // ── 2. YOLO Object Detection & 3D AR Spatial Mesh Canvas Layer ─────────
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val touchPos = change.position
                        val distEnd = (touchPos.x - endPoint.x) * (touchPos.x - endPoint.x) +
                                (touchPos.y - endPoint.y) * (touchPos.y - endPoint.y)
                        val distStart = (touchPos.x - startPoint.x) * (touchPos.x - startPoint.x) +
                                (touchPos.y - startPoint.y) * (touchPos.y - startPoint.y)

                        if (distEnd < distStart && distEnd < 45000f) {
                            viewModel.updateAnchorEnd(touchPos.x, touchPos.y)
                        } else if (distStart < 45000f) {
                            viewModel.updateAnchorStart(touchPos.x, touchPos.y)
                        }
                    }
                }
        ) {
            val screenW = size.width
            val screenH = size.height

            // ── A. Two-Stage Nested YOLO Detection Rendering ─────────────────────
            if (showYoloVision && yoloResult != null) {

                // STAGE 1: Outer Tree Trunk Detection Box
                val treeBox = yoloResult?.treeBox
                if (treeBox != null) {
                    val trunkColor = Color(YoloTreeDetector.ClassLabel.TREE_TRUNK.colorHex)
                    val rx = treeBox.rect.left * screenW
                    val ry = treeBox.rect.top * screenH
                    val rw = treeBox.rect.width() * screenW
                    val rh = treeBox.rect.height() * screenH

                    // Outer box dashed border
                    drawRect(
                        color = trunkColor.copy(alpha = 0.25f),
                        topLeft = Offset(rx, ry), size = Size(rw, rh),
                        style = Stroke(2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 6f)))
                    )
                    // Corner brackets — outer tree box
                    val bL = 28f
                    drawLine(trunkColor, Offset(rx, ry), Offset(rx + bL, ry), 4f)
                    drawLine(trunkColor, Offset(rx, ry), Offset(rx, ry + bL), 4f)
                    drawLine(trunkColor, Offset(rx + rw, ry), Offset(rx + rw - bL, ry), 4f)
                    drawLine(trunkColor, Offset(rx + rw, ry), Offset(rx + rw, ry + bL), 4f)
                    drawLine(trunkColor, Offset(rx, ry + rh), Offset(rx + bL, ry + rh), 4f)
                    drawLine(trunkColor, Offset(rx, ry + rh), Offset(rx, ry + rh - bL), 4f)
                    drawLine(trunkColor, Offset(rx + rw, ry + rh), Offset(rx + rw - bL, ry + rh), 4f)
                    drawLine(trunkColor, Offset(rx + rw, ry + rh), Offset(rx + rw, ry + rh - bL), 4f)

                    // Trunk contour polyline
                    if (treeBox.contourPolyline.size > 2) {
                        val poly = Path()
                        poly.moveTo(treeBox.contourPolyline[0].x * screenW, treeBox.contourPolyline[0].y * screenH)
                        treeBox.contourPolyline.drop(1).forEach { p ->
                            poly.lineTo(p.x * screenW, p.y * screenH)
                        }
                        poly.close()
                        drawPath(poly, color = Color.Black.copy(alpha = 0.40f), style = Stroke(8f))
                        drawPath(poly, color = trunkColor.copy(alpha = 0.30f))
                        drawPath(poly, color = trunkColor, style = Stroke(5f))
                    }

                    // Trunk keypoints (DBH band at keypoint[1])
                    treeBox.keypoints.forEachIndexed { idx, kp ->
                        val kColor = if (idx == 1) SensorAmber else trunkColor
                        drawCircle(kColor, radius = if (idx == 1) 9f else 6f, center = Offset(kp.x * screenW, kp.y * screenH))
                        drawCircle(Color.White, radius = 3f, center = Offset(kp.x * screenW, kp.y * screenH))
                    }

                    // DBH caliper line across trunk at keypoint[1] (1.3m band)
                    val dbhKp = treeBox.keypoints.getOrNull(1)
                    if (dbhKp != null) {
                        val dbhY = dbhKp.y * screenH
                        drawLine(SensorAmber, Offset(rx, dbhY), Offset(rx + rw, dbhY), strokeWidth = 3f)
                    }
                }

                // STAGE 2: Inner Branch Detection Box (nested INSIDE tree box)
                val branchBox = yoloResult?.branchBox
                if (branchBox != null) {
                    val branchColor = Color(YoloTreeDetector.ClassLabel.MAIN_BRANCH.colorHex)
                    val bx = branchBox.rect.left * screenW
                    val by_ = branchBox.rect.top * screenH
                    val bw = branchBox.rect.width() * screenW
                    val bh = branchBox.rect.height() * screenH

                    // Nested solid border box for branch
                    drawRect(
                        color = branchColor.copy(alpha = 0.22f),
                        topLeft = Offset(bx, by_), size = Size(bw, bh)
                    )
                    drawRect(
                        color = branchColor,
                        topLeft = Offset(bx, by_), size = Size(bw, bh),
                        style = Stroke(2.5f)
                    )

                    // Branch contour mesh
                    if (branchBox.contourPolyline.size > 2) {
                        val poly = Path()
                        poly.moveTo(branchBox.contourPolyline[0].x * screenW, branchBox.contourPolyline[0].y * screenH)
                        branchBox.contourPolyline.drop(1).forEach { p ->
                            poly.lineTo(p.x * screenW, p.y * screenH)
                        }
                        poly.close()
                        drawPath(poly, color = branchColor.copy(alpha = 0.16f))
                        drawPath(poly, color = branchColor.copy(alpha = 0.75f), style = Stroke(1.8f))
                    }

                    // Branch keypoints (fork → mid → tip)
                    branchBox.keypoints.forEach { kp ->
                        drawCircle(branchColor, radius = 7f, center = Offset(kp.x * screenW, kp.y * screenH))
                        drawCircle(Color.White, radius = 3f, center = Offset(kp.x * screenW, kp.y * screenH))
                    }

                    // Connecting arrow from fork junction to trunk DBH keypoint
                    val forkKp = branchBox.keypoints.getOrNull(0)
                    val trunkDbhKp = treeBox?.keypoints?.getOrNull(1)
                    if (forkKp != null && trunkDbhKp != null) {
                        drawLine(
                            color = SensorAmber.copy(alpha = 0.85f),
                            start = Offset(forkKp.x * screenW, forkKp.y * screenH),
                            end = Offset(trunkDbhKp.x * screenW, trunkDbhKp.y * screenH),
                            strokeWidth = 2.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 5f))
                        )
                    }
                }
            }

            // ── B. Render 3D Spatial Cylinder Mesh ──────────────────────────────
            val mesh = measurement?.mesh
            if (mesh != null && show3dMesh) {
                val primaryColor = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH) ForestTeal else AccentBlue
                val secondaryColor = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH) SensorGreen else SensorAmber

                // 3D Perspective Contour Rings
                mesh.contourRings.forEachIndexed { idx, ring ->
                    if (ring.size > 2) {
                        val path = Path()
                        path.moveTo(ring[0].x, ring[0].y)
                        for (i in 1 until ring.size) {
                            path.lineTo(ring[i].x, ring[i].y)
                        }
                        path.close()

                        val alpha = if (idx == 0 || idx == mesh.contourRings.size - 1) 0.85f else 0.45f
                        drawPath(
                            path = path,
                            color = primaryColor.copy(alpha = alpha),
                            style = Stroke(
                                width = if (idx == 0 || idx == mesh.contourRings.size - 1) 3.5f else 2f,
                                pathEffect = if (idx % 2 == 1) PathEffect.dashPathEffect(floatArrayOf(10f, 10f)) else null
                            )
                        )
                    }
                }

                // Longitudinal Ribs
                mesh.ribs.forEach { rib ->
                    drawLine(
                        color = secondaryColor.copy(alpha = 0.75f),
                        start = Offset(rib.first.x, rib.first.y),
                        end = Offset(rib.second.x, rib.second.y),
                        strokeWidth = 3f
                    )
                }

                // Vector Axis
                drawLine(
                    color = Color.White.copy(alpha = 0.6f),
                    start = Offset(startPoint.x, startPoint.y),
                    end = Offset(endPoint.x, endPoint.y),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(15f, 10f))
                )

                // Caliper Width Line
                val midX = (startPoint.x + endPoint.x) / 2f
                val midY = (startPoint.y + endPoint.y) / 2f
                val halfW = caliperWidth / 2f

                drawLine(
                    color = SensorAmber,
                    start = Offset(midX - halfW, midY),
                    end = Offset(midX + halfW, midY),
                    strokeWidth = 4f
                )
                drawCircle(color = SensorAmber, radius = 8f, center = Offset(midX, midY))

                // Anchor Node Handles
                drawCircle(color = primaryColor, radius = 14f, center = Offset(startPoint.x, startPoint.y))
                drawCircle(color = Color.White, radius = 6f, center = Offset(startPoint.x, startPoint.y))

                drawCircle(color = secondaryColor, radius = 14f, center = Offset(endPoint.x, endPoint.y))
                drawCircle(color = Color.White, radius = 6f, center = Offset(endPoint.x, endPoint.y))
            }
        }

        // ── 3. Top Header Bar & Mode / YOLO Switchers ──────────────────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(BgSurface.copy(alpha = 0.85f))
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimary
                    )
                }

                // Mode Selector Toggle (Trunk DBH vs Main Branch)
                Row(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.large)
                        .background(BgSurface.copy(alpha = 0.90f))
                        .padding(4.dp)
                ) {
                    ModeChip(
                        label = "🌳 Trunk",
                        selected = targetMode == ArTreeTracker.TargetMode.TRUNK_DBH,
                        activeColor = ForestTeal,
                        onClick = { viewModel.setTargetMode(ArTreeTracker.TargetMode.TRUNK_DBH) }
                    )
                    Spacer(Modifier.width(4.dp))
                    ModeChip(
                        label = "🌿 Branch",
                        selected = targetMode == ArTreeTracker.TargetMode.MAIN_BRANCH,
                        activeColor = AccentBlue,
                        onClick = { viewModel.setTargetMode(ArTreeTracker.TargetMode.MAIN_BRANCH) }
                    )
                }

                // YOLO Vision & 3D Mesh Toggle Buttons
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // YOLO Toggle
                    IconButton(
                        onClick = { viewModel.toggleYoloVision() },
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (showYoloVision) SensorAmber.copy(alpha = 0.25f) else BgSurface.copy(alpha = 0.85f))
                            .border(1.dp, if (showYoloVision) SensorAmber else OutlineSoft, CircleShape)
                    ) {
                        Icon(
                            Icons.Default.Memory,
                            contentDescription = "Toggle YOLO Vision",
                            tint = if (showYoloVision) SensorAmber else TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // 3D Mesh Toggle
                    IconButton(
                        onClick = { viewModel.toggle3dMesh() },
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (show3dMesh) ForestTeal.copy(alpha = 0.25f) else BgSurface.copy(alpha = 0.85f))
                            .border(1.dp, if (show3dMesh) ForestTeal else OutlineSoft, CircleShape)
                    ) {
                        Icon(
                            Icons.Default.ViewInAr,
                            contentDescription = "Toggle 3D Wireframe",
                            tint = if (show3dMesh) ForestTeal else TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // YOLO Diagnostics Status Banner
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .background(BgDeep.copy(alpha = 0.80f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (showYoloVision)
                            "⚡ YOLOv8-Tree · ${String.format("%.1f", yoloResult?.fps ?: 48f)} FPS · ${yoloResult?.inferenceTimeMs ?: 14} ms"
                        else
                            "Spatial AR Tracker Active",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (showYoloVision) SensorAmber else ForestTeal,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }

                // Auto-Lock Quick Button
                Box(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .background(ForestTeal.copy(alpha = 0.25f))
                        .border(1.dp, ForestTeal, MaterialTheme.shapes.small)
                        .clickable {
                            val target = if (targetMode == ArTreeTracker.TargetMode.MAIN_BRANCH)
                                yoloResult?.branchBox
                            else
                                yoloResult?.treeBox
                            if (target != null) {
                                viewModel.autoLockYoloTarget(target, 1080f, 1920f)
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.GpsFixed, contentDescription = null, tint = ForestTeal, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "AUTO-LOCK TARGET",
                            style = MaterialTheme.typography.labelSmall,
                            color = ForestTeal,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }

        // ── 4. Bottom AR Telemetry HUD Glassmorphism Panel ─────────────────────
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp)
        ) {
            // Success Saved Toast Notification
            AnimatedVisibility(
                visible = isSaved,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(SensorGreen.copy(alpha = 0.95f))
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BgDeep)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "YOLO AR Measurement Saved to History!",
                            style = MaterialTheme.typography.labelLarge,
                            color = BgDeep,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Glassmorphism HUD Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(BgSurface.copy(alpha = 0.92f))
                    .border(1.5.dp, OutlineBright, MaterialTheme.shapes.extraLarge)
                    .padding(18.dp)
            ) {
                Column {
                    // Big Diameter Output
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // ── YOLO Two-Stage Diameter Output ─────────────────────────
                        Column {
                            // Active detection label
                            val yoloDiam = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH)
                                yoloResult?.trunkDiameter else yoloResult?.branchDiameter

                            Text(
                                text = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH)
                                    "STAGE 1 · TRUNK DBH (Cylinder-Corrected)"
                                else
                                    "STAGE 2 · BRANCH DIAMETER (Nested Detection)",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                letterSpacing = 1.sp,
                                fontSize = 9.sp
                            )
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = String.format("%.1f",
                                        yoloDiam?.diameterCylinderCm
                                            ?: measurement?.diameterCm ?: 0f),
                                    fontSize = 42.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH)
                                        ForestTeal else AccentBlue
                                )
                                Text(
                                    text = " cm",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(bottom = 6.dp, start = 2.dp)
                                )
                            }
                            // Show simple pinhole alongside for comparison
                            if (yoloDiam != null) {
                                Text(
                                    text = "Pinhole: ${String.format("%.1f", yoloDiam.diameterSimpleCm)} cm  ·  " +
                                            "α = ${String.format("%.2f", yoloDiam.halfAngleDeg)}°  ·  " +
                                            "W = ${yoloDiam.widthPx.toInt()} px",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextTertiary,
                                    fontSize = 9.sp
                                )
                            }
                        }

                        // Save Button
                        Button(
                            onClick = { viewModel.saveMeasurement() },
                            shape = MaterialTheme.shapes.large,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH)
                                    ForestTeal else AccentBlue,
                                contentColor = BgDeep
                            ),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Default.BookmarkBorder, contentDescription = null,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // ── 4-Quadrant Telemetry Data Grid (with sensor distance) ────
                    val yoloDiam = if (targetMode == ArTreeTracker.TargetMode.TRUNK_DBH)
                        yoloResult?.trunkDiameter else yoloResult?.branchDiameter

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HudMetricChip(
                            label = "DISTANCE",
                            value = "${String.format("%.2f", yoloDiam?.distanceM ?: manualDistance)} m",
                            icon = Icons.Default.Straighten,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showDistanceSlider = !showDistanceSlider }
                        )
                        HudMetricChip(
                            label = "INCLINATION",
                            value = "${String.format("%.1f", yoloResult?.branchBox?.angleDeg ?: 0f)}°",
                            icon = Icons.AutoMirrored.Filled.RotateRight,
                            modifier = Modifier.weight(1f)
                        )
                        HudMetricChip(
                            label = "VOLUME",
                            value = "${String.format("%.3f", measurement?.volumeM3 ?: 0f)} m³",
                            icon = Icons.Default.Inventory2,
                            modifier = Modifier.weight(1f)
                        )
                        HudMetricChip(
                            label = "CONF",
                            value = "${yoloDiam?.confidencePercent ?: measurement?.confidencePercent ?: 0}%",
                            icon = Icons.Default.Verified,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Caliper Width Slider
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Caliper Width", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Spacer(Modifier.width(8.dp))
                        Slider(
                            value = caliperWidth,
                            onValueChange = { viewModel.updateCaliperWidth(it) },
                            valueRange = 30f..500f,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = SensorAmber,
                                activeTrackColor = SensorAmber
                            )
                        )
                    }

                    // Expandable Distance Adjuster
                    if (showDistanceSlider) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Laser Range", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                value = manualDistance,
                                onValueChange = { viewModel.updateDistance(it) },
                                valueRange = 1f..15f,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = ForestTeal,
                                    activeTrackColor = ForestTeal
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) activeColor else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) BgDeep else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
private fun HudMetricChip(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(BgDeep.copy(alpha = 0.7f))
            .border(1.dp, OutlineSoft, MaterialTheme.shapes.medium)
            .padding(8.dp)
    ) {
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 9.sp)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
        }
    }
}
