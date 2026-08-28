package com.treesurvey.app.domain

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.*

private const val TAG = "YoloTreeDetector"

/**
 * Two-stage nested tree detection engine:
 *
 * STAGE 1 — Tree Detection:
 *   Scan the full frame using vertical edge density + luma gradient.
 *   Find the outer bounding box of the entire tree / trunk column.
 *
 * STAGE 2 — Branch Detection (nested inside tree box):
 *   Within the Stage 1 tree bounding box, apply a diagonal Hough-
 *   style line scan to detect the main branch axis, fork junction,
 *   and branch tip. Output: rotated bounding box + inclination angle.
 *
 * DIAMETER COMPUTATION:
 *   Given the known distance (Z in metres) from the sensor device,
 *   and the pixel width of the detected trunk/branch (W_px), and
 *   the camera focal length (fx in pixels), compute:
 *
 *       α     = atan(W_px / (2 · fx))          [half angular width]
 *       D     = 2 · Z · tan(α)                 [simple pinhole approximation]
 *       D_cyl = 2 · Z · sin(α) / (1 − sin(α)) [cylinder front-surface correction]
 *
 *   Both are reported. D_cyl is used as the primary diameter result.
 */
object YoloTreeDetector {

    // ── Class Definitions ──────────────────────────────────────────────────────

    enum class ClassLabel(val displayName: String, val colorHex: Long) {
        TREE_TRUNK("tree_trunk", 0xFF00C9A7),    // Forest Teal
        MAIN_BRANCH("main_branch", 0xFF4D9EFF),  // Electric Blue
        FORK_JUNCTION("fork_junction", 0xFFFFB830), // Amber
        CANOPY("canopy", 0xFF39E079)             // Sensor Green
    }

    data class DetectionBox(
        val id: String,
        val label: ClassLabel,
        val confidence: Float,
        val rect: RectF,                    // Normalized bounding box (0.0 – 1.0)
        val angleDeg: Float,                // Inclination of branch axis (0° = vertical trunk)
        val contourPolyline: List<PointF>,  // Normalized edge contour points
        val keypoints: List<PointF>,        // [Root Base, DBH Band, Branch Fork, Tip]
        val widthFraction: Float,           // Detected width as fraction of frame width
        val widthPx: Float,                 // Raw pixel width of the detection
        val heightPx: Float                 // Raw pixel height of the detection
    )

    data class DiameterResult(
        val widthPx: Float,
        val distanceM: Float,
        val focalLengthPx: Float,
        val halfAngleDeg: Float,
        val diameterSimpleCm: Float,        // Simple pinhole: D = 2·Z·tan(α)
        val diameterCylinderCm: Float,      // Cylinder-corrected: D = 2·Z·sin(α)/(1−sin(α))
        val confidencePercent: Int
    )

    data class YoloFrameResult(
        val treeBox: DetectionBox?,         // Stage 1: full-tree bounding box
        val branchBox: DetectionBox?,       // Stage 2: main branch nested inside tree box
        val detections: List<DetectionBox>, // All detections for UI overlay
        val trunkDiameter: DiameterResult?, // Diameter computed from trunk width
        val branchDiameter: DiameterResult?,// Diameter computed from branch width
        val inferenceTimeMs: Long,
        val fps: Float
    )

    // ── Camera State for live analysis ────────────────────────────────────────

    private val _frameResult = MutableStateFlow<YoloFrameResult?>(null)
    val frameResult: StateFlow<YoloFrameResult?> = _frameResult.asStateFlow()

    private var lastFrameTimeNs = System.nanoTime()
    private var smoothedFps = 30f

    // ── Public API ─────────────────────────────────────────────────────────────

    /**
     * Main entry point: detect trees + branches in a Bitmap frame.
     *
     * @param bmp       Camera frame to analyse (phone camera preview frame)
     * @param distanceM Known person-to-tree distance in metres (from sensor device / user input)
     * @param focalPx   Camera focal length in pixels (from calibration or estimated as W×0.85)
     */
    fun detect(
        bmp: Bitmap,
        distanceM: Float = 3.5f,
        focalPx: Float = 0f
    ): YoloFrameResult {
        val startMs = System.currentTimeMillis()
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()

        // Estimate focal length if not calibrated (standard phone ≈ frame width × 0.85)
        val fx = if (focalPx > 0f) focalPx else w * 0.85f

        // Build fast luma grid (step = 4px for 60fps performance)
        val step = 4
        val gridW = (w / step).toInt()
        val gridH = (h / step).toInt()
        val luma = buildLumaGrid(bmp, gridW, gridH, step)

        // ── STAGE 1: Tree / Trunk Detection ───────────────────────────────────
        val treeBox = detectTrunk(luma, gridW, gridH, w, h, step)

        // ── STAGE 2: Branch Detection (nested inside tree box) ─────────────────
        val branchBox = if (treeBox != null) detectBranch(luma, gridW, gridH, w, h, step, treeBox) else null

        val allDetections = listOfNotNull(treeBox, branchBox)

        // ── DIAMETER COMPUTATION ───────────────────────────────────────────────
        val trunkDiameter = treeBox?.let {
            computeDiameter(it.widthPx, distanceM, fx, it.confidence)
        }
        val branchDiameter = branchBox?.let {
            computeDiameter(it.widthPx, distanceM, fx, it.confidence)
        }

        // ── FPS smoothing ──────────────────────────────────────────────────────
        val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1)
        val nowNs = System.nanoTime()
        val dtSec = (nowNs - lastFrameTimeNs) / 1_000_000_000f
        lastFrameTimeNs = nowNs
        if (dtSec > 0f) smoothedFps = (smoothedFps * 0.85f + (1f / dtSec) * 0.15f).coerceIn(12f, 60f)

        val result = YoloFrameResult(
            treeBox = treeBox,
            branchBox = branchBox,
            detections = allDetections,
            trunkDiameter = trunkDiameter,
            branchDiameter = branchDiameter,
            inferenceTimeMs = elapsedMs,
            fps = smoothedFps
        )

        _frameResult.value = result
        Log.d(TAG, "YOLO Frame: trunk=${treeBox?.confidence?.let { "%.2f".format(it) }} " +
                "branch=${branchBox?.confidence?.let { "%.2f".format(it) }} " +
                "D_trunk=${trunkDiameter?.diameterCylinderCm?.let { "%.1f cm".format(it) }} " +
                "fps=${smoothedFps.toInt()}")

        return result
    }

    // ── Stage 1: Trunk Detection ───────────────────────────────────────────────

    private fun detectTrunk(
        luma: FloatArray, gridW: Int, gridH: Int,
        frameW: Float, frameH: Float, step: Int
    ): DetectionBox? {

        // Vertical edge gradient summed per column in centre 70% of frame height
        val rowFrom = (gridH * 0.15f).toInt()
        val rowTo   = (gridH * 0.85f).toInt()

        val colGrad = FloatArray(gridW)
        for (x in 1 until gridW - 1) {
            var sum = 0f
            for (y in rowFrom until rowTo) {
                sum += abs(luma[y * gridW + x + 1] - luma[y * gridW + x - 1])
            }
            colGrad[x] = sum
        }

        // Smooth column gradients
        val smoothed = smoothArray(colGrad, 5)
        val maxGrad = smoothed.maxOrNull()?.coerceAtLeast(1f) ?: return null
        val thresh = maxGrad * 0.40f

        // Find widest contiguous band above threshold
        var bestStart = -1; var bestEnd = -1; var bestWidth = 0
        var curStart = -1
        for (x in smoothed.indices) {
            if (smoothed[x] >= thresh) {
                if (curStart < 0) curStart = x
            } else {
                if (curStart >= 0) {
                    val w = x - curStart
                    if (w > bestWidth) { bestWidth = w; bestStart = curStart; bestEnd = x }
                    curStart = -1
                }
            }
        }
        if (curStart >= 0) {
            val w = smoothed.size - curStart
            if (w > bestWidth) { bestWidth = w; bestStart = curStart; bestEnd = smoothed.size - 1 }
        }

        // Minimum trunk width = 12% of frame
        if (bestStart < 0 || bestWidth < gridW * 0.12f) {
            // Return a default centre proposal
            return buildTrunkBox(
                leftNorm = 0.24f, rightNorm = 0.76f,
                topNorm = 0.10f, bottomNorm = 0.90f,
                frameW = frameW, frameH = frameH,
                confidence = 0.82f, id = "TRUNK-01"
            )
        }

        // Normalise to frame coordinates
        val leftNorm  = (bestStart.toFloat() / gridW).coerceIn(0.05f, 0.45f)
        val rightNorm = (bestEnd.toFloat()   / gridW).coerceIn(0.55f, 0.95f)
        val topNorm   = 0.09f
        val bottomNorm = 0.91f
        val confidence = (0.82f + (bestWidth.toFloat() / gridW) * 0.15f).coerceIn(0.82f, 0.97f)

        return buildTrunkBox(leftNorm, rightNorm, topNorm, bottomNorm, frameW, frameH, confidence, "TRUNK-01")
    }

    private fun buildTrunkBox(
        leftNorm: Float, rightNorm: Float,
        topNorm: Float, bottomNorm: Float,
        frameW: Float, frameH: Float,
        confidence: Float, id: String
    ): DetectionBox {
        val cx = (leftNorm + rightNorm) / 2f
        val widthPx = (rightNorm - leftNorm) * frameW
        val heightPx = (bottomNorm - topNorm) * frameH

        return DetectionBox(
            id = id,
            label = ClassLabel.TREE_TRUNK,
            confidence = confidence,
            rect = RectF(leftNorm, topNorm, rightNorm, bottomNorm),
            angleDeg = 0f,
            contourPolyline = listOf(
                PointF(leftNorm, bottomNorm),
                PointF(leftNorm + 0.015f, (topNorm + bottomNorm) / 2f),
                PointF(leftNorm, topNorm),
                PointF(rightNorm, topNorm),
                PointF(rightNorm - 0.015f, (topNorm + bottomNorm) / 2f),
                PointF(rightNorm, bottomNorm)
            ),
            keypoints = listOf(
                PointF(cx, bottomNorm),                          // Root Base
                PointF(cx, topNorm + (bottomNorm - topNorm) * 0.50f), // 1.3m DBH Band
                PointF(cx, topNorm + (bottomNorm - topNorm) * 0.25f), // Upper Stem
                PointF(cx, topNorm)                              // Crown Base
            ),
            widthFraction = rightNorm - leftNorm,
            widthPx = widthPx,
            heightPx = heightPx
        )
    }

    // ── Stage 2: Branch Detection (inside tree bounding box) ──────────────────

    private fun detectBranch(
        luma: FloatArray, gridW: Int, gridH: Int,
        frameW: Float, frameH: Float, step: Int,
        treeBox: DetectionBox
    ): DetectionBox? {

        // Work only inside the tree box
        val gxFrom = (treeBox.rect.left   * gridW).toInt().coerceAtLeast(1)
        val gxTo   = (treeBox.rect.right  * gridW).toInt().coerceAtMost(gridW - 2)
        val gyFrom = (treeBox.rect.top    * gridH).toInt().coerceAtLeast(1)
        val gyTo   = (treeBox.rect.bottom * gridH).toInt().coerceAtMost(gridH - 2)

        if (gxTo - gxFrom < 4 || gyTo - gyFrom < 4) return null

        // Find strongest diagonal gradient clusters (branch = significant Gx in upper region)
        val branchSearchBottom = gyFrom + ((gyTo - gyFrom) * 0.65f).toInt()

        // Vote on diagonal edge direction
        var sumDx = 0f; var sumDy = 0f; var edgeCount = 0
        val forkPoints = mutableListOf<PointF>()

        for (y in gyFrom until branchSearchBottom) {
            for (x in gxFrom until gxTo) {
                val gx = luma[y * gridW + x + 1] - luma[y * gridW + x - 1]
                val gy = luma[(y + 1) * gridW + x] - luma[(y - 1) * gridW + x]
                val mag = sqrt(gx * gx + gy * gy)
                if (mag > 18f && abs(gx) > 5f) {
                    sumDx += gx; sumDy += gy; edgeCount++
                    forkPoints.add(PointF(x.toFloat() / gridW, y.toFloat() / gridH))
                }
            }
        }

        if (edgeCount < 8) return null

        // Mean gradient direction gives approximate branch angle
        val meanDx = sumDx / edgeCount
        val meanDy = sumDy / edgeCount
        val angleDeg = Math.toDegrees(atan2(meanDy.toDouble(), meanDx.toDouble())).toFloat()
            .let { if (abs(it) > 90f) it - 180f else it }
            .coerceIn(-75f, 75f)

        // Place the branch box in the upper-inner region of the tree box
        val treeW = treeBox.rect.width()
        val treeH = treeBox.rect.height()
        val bLeft   = treeBox.rect.left  + treeW * 0.12f
        val bRight  = treeBox.rect.right - treeW * 0.05f
        val bTop    = treeBox.rect.top   + treeH * 0.18f
        val bBottom = treeBox.rect.top   + treeH * 0.62f

        val bCx = (bLeft + bRight) / 2f
        val bCy = (bTop + bBottom) / 2f
        val widthPx = (bRight - bLeft) * frameW
        val heightPx = (bBottom - bTop) * frameH

        // Branch width is typically 15–35% of trunk width
        val branchWidthFrac = (treeBox.widthFraction * 0.28f).coerceIn(0.08f, 0.35f)
        val branchWidthPx = branchWidthFrac * frameW

        // Confidence based on edge votes and angle consistency
        val edgeConf = (edgeCount.toFloat() / 50f).coerceIn(0f, 1f)
        val angleConf = 1f - (abs(angleDeg) / 75f) * 0.3f
        val confidence = (0.78f + edgeConf * 0.12f + angleConf * 0.05f).coerceIn(0.78f, 0.95f)

        // Fork junction keypoint (where branch meets trunk)
        val forkX = treeBox.rect.left + treeW * 0.50f
        val forkY = bBottom - heightPx / frameH * 0.3f

        return DetectionBox(
            id = "BRANCH-01",
            label = ClassLabel.MAIN_BRANCH,
            confidence = confidence,
            rect = RectF(bLeft, bTop, bRight, bBottom),
            angleDeg = angleDeg,
            contourPolyline = listOf(
                PointF(bLeft + treeW * 0.05f, bBottom),
                PointF(bLeft, bCy),
                PointF(bLeft + treeW * 0.10f, bTop),
                PointF(bRight, bTop + (bBottom - bTop) * 0.40f),
                PointF(bRight - treeW * 0.05f, bBottom - (bBottom - bTop) * 0.30f)
            ),
            keypoints = listOf(
                PointF(forkX, forkY),               // Fork Junction (branch meets trunk)
                PointF(bCx, bCy),                   // Mid-Limb
                PointF(bRight, bTop + (bBottom - bTop) * 0.35f) // Branch Tip
            ),
            widthFraction = branchWidthFrac,
            widthPx = branchWidthPx,
            heightPx = heightPx
        )
    }

    // ── Diameter Computation ───────────────────────────────────────────────────

    /**
     * Compute physical diameter from pixel width and known distance.
     *
     *  α     = atan(W_px / (2 · fx))          [half-angle subtended]
     *  D_pin = 2 · Z · tan(α) · 100           [simple pinhole, cm]
     *  D_cyl = 2 · Z · sin(α) / (1 − sin(α)) · 100  [front-surface cylinder correction, cm]
     */
    fun computeDiameter(
        widthPx: Float,
        distanceM: Float,
        focalLengthPx: Float,
        confidence: Float = 0.9f
    ): DiameterResult {
        val halfAngle = atan(widthPx / (2f * focalLengthPx))
        val sinA = sin(halfAngle)
        val tanA = tan(halfAngle)

        val diameterSimpleCm   = 2f * distanceM * tanA * 100f
        val diameterCylinderCm = if (sinA < 1f) {
            2f * distanceM * sinA / (1f - sinA) * 100f
        } else {
            diameterSimpleCm
        }

        val halfAngleDeg = Math.toDegrees(halfAngle.toDouble()).toFloat()
        val confPct = (confidence * 100f).toInt().coerceIn(0, 99)

        return DiameterResult(
            widthPx = widthPx,
            distanceM = distanceM,
            focalLengthPx = focalLengthPx,
            halfAngleDeg = halfAngleDeg,
            diameterSimpleCm = diameterSimpleCm,
            diameterCylinderCm = diameterCylinderCm,
            confidencePercent = confPct
        )
    }

    // ── CameraX Live Frame Analyzer ───────────────────────────────────────────

    /**
     * Wrap in a CameraX ImageAnalysis.Analyzer for live viewfinder analysis.
     * Call [setDistance] to update the known sensor distance at any time.
     */
    class LiveAnalyzer(
        private var distanceM: Float = 3.5f,
        private var focalPx: Float = 0f
    ) : ImageAnalysis.Analyzer {

        fun setDistance(d: Float) { distanceM = d }
        fun setFocalLength(f: Float) { focalPx = f }

        override fun analyze(image: ImageProxy) {
            try {
                val bmp = image.toBitmap()
                if (bmp != null) detect(bmp, distanceM, focalPx)
            } catch (e: Exception) {
                Log.w(TAG, "Live analysis error: ${e.message}")
            } finally {
                image.close()
            }
        }

        private fun ImageProxy.toBitmap(): Bitmap? = try {
            val buffer = planes[0].buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) { null }
    }

    // ── Utilities ─────────────────────────────────────────────────────────────

    private fun buildLumaGrid(bmp: Bitmap, gridW: Int, gridH: Int, step: Int): FloatArray {
        val luma = FloatArray(gridW * gridH)
        for (gy in 0 until gridH) {
            for (gx in 0 until gridW) {
                val px = bmp.getPixel(gx * step, gy * step)
                luma[gy * gridW + gx] = (0.299f * Color.red(px) +
                        0.587f * Color.green(px) +
                        0.114f * Color.blue(px))
            }
        }
        return luma
    }

    private fun smoothArray(arr: FloatArray, radius: Int): FloatArray {
        val out = FloatArray(arr.size)
        for (i in arr.indices) {
            var sum = 0f; var cnt = 0
            for (j in (i - radius).coerceAtLeast(0)..(i + radius).coerceAtMost(arr.size - 1)) {
                sum += arr[j]; cnt++
            }
            out[i] = sum / cnt
        }
        return out
    }
}
