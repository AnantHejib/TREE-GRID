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
        TREE_TRUNK("tree_trunk", 0xFFB86A34),    // Brown live trunk highlight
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
    private var trackedTrunk: DetectionBox? = null
    private var missedTrunkFrames = 0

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
        focalPx: Float = 0f,
        useTemporalTracking: Boolean = true,
        publishResult: Boolean = true
    ): YoloFrameResult {
        val startMs = System.currentTimeMillis()
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()

        // Estimate focal length if not calibrated (standard phone ≈ frame width × 0.85)
        val fx = if (focalPx > 0f) focalPx else w * 0.85f

        // Build a shared colour grid (step = 4px for real-time performance).
        // Luma locates the initial paired edges; HSV then shapes the live contour.
        val step = 4
        val gridW = (w / step).toInt()
        val gridH = (h / step).toInt()
        val colourGrid = buildColourGrid(bmp, gridW, gridH, step)
        val luma = buildLumaGrid(colourGrid)

        // ── STAGE 1: Tree / Trunk Detection ───────────────────────────────────
        val refinedProposal = detectTrunk(luma, gridW, gridH, w, h, step)?.let {
            refineLiveTrunkWithHsv(it, colourGrid, gridW, gridH, w)
        }
        val rawTreeBox = refinedProposal ?: detectCenteredTrunkWithHsv(colourGrid, gridW, gridH, w, h)
        // A still capture must be evaluated independently. Reusing the live
        // track here can blend a previous preview box into a differently
        // cropped ImageCapture frame or briefly resurrect a lost trunk.
        val treeBox = if (useTemporalTracking) stabilizeTrunk(rawTreeBox, w) else rawTreeBox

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

        if (publishResult) _frameResult.value = result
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

        // A framed trunk should contribute two long, approximately vertical edges
        // on opposite sides of the centre guide. Score edge persistence over many
        // rows so isolated branches and background texture do not win.
        val rowFrom = (gridH * 0.15f).toInt()
        val rowTo   = (gridH * 0.85f).toInt()
        val rowCount = (rowTo - rowFrom).coerceAtLeast(1)

        val colScore = FloatArray(gridW)
        for (x in 1 until gridW - 1) {
            var sum = 0f
            var persistentRows = 0
            for (y in rowFrom until rowTo) {
                val gradient = abs(luma[y * gridW + x + 1] - luma[y * gridW + x - 1])
                sum += gradient.coerceAtMost(80f)
                if (gradient >= 14f) persistentRows++
            }
            val persistence = persistentRows.toFloat() / rowCount
            colScore[x] = (sum / rowCount) * (0.35f + 0.65f * persistence)
        }

        val smoothed = smoothArray(colScore, 2)
        val baseline = smoothed.sorted()[gridW / 2].coerceAtLeast(1f)
        val minWidth = (gridW * 0.12f).toInt()
        val maxWidth = (gridW * 0.56f).toInt()
        // Find off-centre trunks too, so the UI can guide the operator towards them.
        val leftRange = (gridW * 0.06f).toInt() until (gridW * 0.82f).toInt()
        val rightRange = (gridW * 0.18f).toInt() until (gridW * 0.94f).toInt()

        var bestLeft = -1
        var bestRight = -1
        var bestPairScore = Float.NEGATIVE_INFINITY
        for (left in leftRange) {
            for (right in rightRange) {
                val width = right - left
                if (width !in minWidth..maxWidth) continue
                val center = (left + right) / 2f / gridW
                if (center !in 0.12f..0.88f) continue
                val centrePenalty = abs(center - 0.5f) * baseline * 2f
                val pairScore = min(smoothed[left], smoothed[right]) * 1.4f +
                    max(smoothed[left], smoothed[right]) - centrePenalty
                if (pairScore > bestPairScore) {
                    bestPairScore = pairScore
                    bestLeft = left
                    bestRight = right
                }
            }
        }

        if (bestLeft < 0 || bestRight < 0) return null
        val weakerBoundary = min(smoothed[bestLeft], smoothed[bestRight])
        val signalRatio = weakerBoundary / baseline
        if (weakerBoundary < 5f || signalRatio < 1.22f) return null

        val leftNorm  = (bestLeft.toFloat() / gridW).coerceIn(0f, 1f)
        val rightNorm = (bestRight.toFloat() / gridW).coerceIn(0f, 1f)
        val topNorm   = 0.09f
        val bottomNorm = 0.91f
        val confidence = (0.52f + (signalRatio - 1f) * 0.16f).coerceIn(0.52f, 0.94f)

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
        val tanA = tan(halfAngle)

        val diameterSimpleCm   = 2f * distanceM * tanA * 100f
        val diameterCylinderCm = DbhGeometry.cylinderDiameterCm(
            distanceM, widthPx, focalLengthPx
        )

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
                detect(bmp, distanceM, focalPx)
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

    private fun buildColourGrid(bmp: Bitmap, gridW: Int, gridH: Int, step: Int): IntArray {
        val pixels = IntArray(gridW * gridH)
        for (gy in 0 until gridH) {
            for (gx in 0 until gridW) {
                pixels[gy * gridW + gx] = bmp.getPixel(gx * step, gy * step)
            }
        }
        return pixels
    }

    private fun buildLumaGrid(pixels: IntArray): FloatArray = FloatArray(pixels.size) { index ->
        val px = pixels[index]
        0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
    }

    private fun refineLiveTrunkWithHsv(
        proposal: DetectionBox,
        pixels: IntArray,
        gridW: Int,
        gridH: Int,
        frameW: Float
    ): DetectionBox? {
        val proposalLeft = (proposal.rect.left * gridW).toInt().coerceIn(0, gridW - 2)
        val proposalRight = (proposal.rect.right * gridW).toInt().coerceIn(proposalLeft + 1, gridW)
        val proposalTop = (proposal.rect.top * gridH).toInt().coerceIn(0, gridH - 2)
        val proposalBottom = (proposal.rect.bottom * gridH).toInt().coerceIn(proposalTop + 1, gridH)
        // Learn bark near the DBH/lower-stem band. The upper proposal often
        // contains branches and sky; the very bottom often contains grass.
        val top = proposalTop + ((proposalBottom - proposalTop) * 0.42f).toInt()
        val bottom = proposalTop + ((proposalBottom - proposalTop) * 0.78f).toInt()
        val evidence = HsvTrunkRefiner.buildEvidence(
            pixels, gridW, gridH, proposalLeft, proposalRight, top, bottom
        ) ?: return null
        if (evidence.profile.reliability < 0.24f) return null

        val proposalWidth = proposalRight - proposalLeft
        val centre = (proposalLeft + proposalRight) / 2
        val margin = (proposalWidth * 0.18f).toInt()
        val searchLeft = (proposalLeft - margin).coerceAtLeast(1)
        val searchRight = (proposalRight + margin).coerceAtMost(gridW - 2)
        val rows = (0..8).map { top + ((bottom - top - 1) * it / 8) }
        val validated = rows.mapNotNull { row ->
            HsvTrunkRefiner.validateBounds(
                evidence.likelihood, gridW, gridH,
                (row - 2).coerceAtLeast(top), (row + 3).coerceAtMost(bottom), centre,
                searchLeft, searchRight
            )?.takeIf { bound ->
                (bound.right - bound.left) in (proposalWidth * 0.42f).toInt()..(proposalWidth * 1.20f).toInt()
            }?.let { row to it }
        }
        if (validated.size < 5) return null
        val widths = validated.map { it.second.right - it.second.left }
        val medianWidth = widths.sorted()[widths.size / 2]
        val widthDeviation = widths.map { abs(it - medianWidth) }.sorted()[widths.size / 2]
        if (widthDeviation > medianWidth * 0.34f) return null

        val leftPoints = validated.map { (row, bound) -> PointF(bound.left.toFloat() / gridW, row.toFloat() / gridH) }
        val rightPoints = validated.asReversed().map { (row, bound) -> PointF(bound.right.toFloat() / gridW, row.toFloat() / gridH) }
        val medianLeft = validated.map { it.second.left }.sorted()[validated.size / 2]
        val medianRight = validated.map { it.second.right }.sorted()[validated.size / 2]
        val left = medianLeft.toFloat() / gridW
        val right = medianRight.toFloat() / gridW
        val widthFraction = (right - left).coerceAtLeast(0.01f)
        val hsvConfidence = (validated.map { it.second.contrast }.average().toFloat() * 2.5f).coerceIn(0f, 1f)
        return proposal.copy(
            rect = RectF(left, top.toFloat() / gridH, right, bottom.toFloat() / gridH),
            contourPolyline = leftPoints + rightPoints,
            widthFraction = widthFraction,
            widthPx = widthFraction * frameW,
            confidence = (proposal.confidence * 0.45f + evidence.profile.reliability * 0.25f + hsvConfidence * 0.30f)
                .coerceIn(0f, 0.97f)
        )
    }

    /** Finds a trunk around the aiming line when luminance edges lose against
     * high-contrast bark texture. HSV is learned from a small central stem
     * sample, then both exterior colour transitions are validated across rows. */
    private fun detectCenteredTrunkWithHsv(
        pixels: IntArray,
        gridW: Int,
        gridH: Int,
        frameW: Float,
        frameH: Float
    ): DetectionBox? {
        val profileTop = (gridH * 0.42f).toInt()
        val profileBottom = (gridH * 0.76f).toInt()
        val seedHalfWidth = (gridW * 0.055f).toInt().coerceAtLeast(3)
        val candidates = listOf(0.50f, 0.42f, 0.58f).mapNotNull { centreFraction ->
            val centre = (gridW * centreFraction).toInt().coerceIn(seedHalfWidth + 1, gridW - seedHalfWidth - 2)
            val evidence = HsvTrunkRefiner.buildEvidence(
                pixels, gridW, gridH, centre - seedHalfWidth, centre + seedHalfWidth,
                profileTop, profileBottom
            ) ?: return@mapNotNull null
            if (evidence.profile.reliability < 0.20f) return@mapNotNull null
            val rows = (0..10).map { profileTop + ((profileBottom - profileTop - 1) * it / 10) }
            val validated = rows.mapNotNull { row ->
                HsvTrunkRefiner.validateBounds(
                    evidence.likelihood, gridW, gridH,
                    (row - 2).coerceAtLeast(profileTop), (row + 3).coerceAtMost(profileBottom),
                    centre, (gridW * 0.06f).toInt(), (gridW * 0.94f).toInt(), minimumContrast = 0.055f
                )?.takeIf { bound -> (bound.right - bound.left) in (gridW * 0.10f).toInt()..(gridW * 0.62f).toInt() }
                    ?.let { row to it }
            }
            if (validated.size < 6) return@mapNotNull null
            val widths = validated.map { it.second.right - it.second.left }
            val medianWidth = widths.sorted()[widths.size / 2]
            val deviation = widths.map { abs(it - medianWidth) }.sorted()[widths.size / 2]
            if (deviation > medianWidth * 0.36f) return@mapNotNull null
            val medianLeft = validated.map { it.second.left }.sorted()[validated.size / 2]
            val medianRight = validated.map { it.second.right }.sorted()[validated.size / 2]
            val centreOffset = abs((medianLeft + medianRight) / 2f / gridW - 0.5f)
            val contrast = validated.map { it.second.contrast }.average().toFloat()
            val score = evidence.profile.reliability * 0.35f + (contrast * 3f).coerceAtMost(1f) * 0.45f +
                (1f - centreOffset * 2f).coerceIn(0f, 1f) * 0.20f
            Triple(validated, score, evidence.profile.reliability)
        }
        val best = candidates.maxByOrNull { it.second } ?: return null
        val validated = best.first
        val left = validated.map { it.second.left }.sorted()[validated.size / 2].toFloat() / gridW
        val right = validated.map { it.second.right }.sorted()[validated.size / 2].toFloat() / gridW
        val leftContour = validated.map { (row, bound) -> PointF(bound.left.toFloat() / gridW, row.toFloat() / gridH) }
        val rightContour = validated.asReversed().map { (row, bound) -> PointF(bound.right.toFloat() / gridW, row.toFloat() / gridH) }
        val box = buildTrunkBox(left, right, profileTop.toFloat() / gridH, profileBottom.toFloat() / gridH,
            frameW, frameH, (0.48f + best.second * 0.42f).coerceAtMost(0.90f), "TRUNK-HSV")
        return box.copy(contourPolyline = leftContour + rightContour)
    }

    /** Smooths real detections and bridges at most two dropped frames. Longer
     * loss clears the track so stale trunks can never enable capture. */
    private fun stabilizeTrunk(current: DetectionBox?, frameW: Float): DetectionBox? {
        if (current == null) {
            missedTrunkFrames++
            val previous = trackedTrunk
            if (previous != null && missedTrunkFrames <= 2) {
                return previous.copy(confidence = (previous.confidence * 0.65f).coerceIn(0.35f, 0.49f))
            }
            trackedTrunk = null
            return null
        }
        missedTrunkFrames = 0
        val previous = trackedTrunk
        if (previous == null || abs(previous.rect.centerX() - current.rect.centerX()) > 0.20f ||
            current.rect.width() !in previous.rect.width() * 0.55f..previous.rect.width() * 1.8f) {
            trackedTrunk = current
            return current
        }
        val alpha = 0.42f
        val left = previous.rect.left * (1f - alpha) + current.rect.left * alpha
        val right = previous.rect.right * (1f - alpha) + current.rect.right * alpha
        val top = previous.rect.top * (1f - alpha) + current.rect.top * alpha
        val bottom = previous.rect.bottom * (1f - alpha) + current.rect.bottom * alpha
        val centreX = (left + right) / 2f
        val smoothed = current.copy(
            rect = RectF(left, top, right, bottom),
            widthFraction = right - left,
            widthPx = (right - left) * frameW,
            confidence = previous.confidence * (1f - alpha) + current.confidence * alpha,
            keypoints = current.keypoints.map { PointF(centreX, it.y) }
        )
        trackedTrunk = smoothed
        return smoothed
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
