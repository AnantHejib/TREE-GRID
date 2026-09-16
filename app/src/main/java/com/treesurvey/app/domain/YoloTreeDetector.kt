package com.treesurvey.app.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.*

private const val TAG = "YoloTreeDetector"

/**
 * Trunk acquisition using an optional one-class segmentation model, or explicitly
 * labelled HSV/edge evidence when no model is installed. Diameter is measured
 * at the user's marked breast-height guide, not across the whole detection box.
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
        val heightPx: Float,                // Raw pixel height of the detection
        val measurementLeftNormalized: Float = rect.left,
        val measurementRightNormalized: Float = rect.right,
        val measurementRowNormalized: Float = 0.5f,
        val fresh: Boolean = true,
        val stableFrameCount: Int = 1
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
        val fps: Float,
        val detectionSource: String = "HSV + edges",
        val capturedAtElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    )

    // ── Camera State for live analysis ────────────────────────────────────────

    private val _frameResult = MutableStateFlow<YoloFrameResult?>(null)
    val frameResult: StateFlow<YoloFrameResult?> = _frameResult.asStateFlow()

    private var lastFrameTimeNs = System.nanoTime()
    private var smoothedFps = 30f
    private val frameStability = TrunkFrameStability()
    private var model: Yolo11SegModel? = null
    private var modelInitialized = false

    /** Call once before live or still detection. No trained weights means an
     * explicitly labelled HSV/edge fallback, never a simulated model score. */
    @Synchronized
    fun initialize(context: Context) {
        if (modelInitialized) return
        model = Yolo11SegModel.load(context.applicationContext)
        modelInitialized = true
    }

    @Synchronized
    fun resetTracking() {
        frameStability.reset()
        _frameResult.value = null
        lastFrameTimeNs = System.nanoTime()
        smoothedFps = 0f
    }

    // ── Public API ─────────────────────────────────────────────────────────────

    /**
     * Detect a single trunk at the marked measurement guide.
     *
     * @param bmp       Camera frame to analyse (phone camera preview frame)
     * @param distanceM Known camera-lens-to-bark distance in metres (from sensor device / user input)
     * @param focalPx Calibrated focal length in pixels for this bitmap; zero disables metric output.
     */
    @Synchronized
    fun detect(
        bmp: Bitmap,
        distanceM: Float = 0f,
        focalPx: Float = 0f,
        useTemporalTracking: Boolean = true,
        publishResult: Boolean = true,
        measurementRowNormalized: Float = 0.5f
    ): YoloFrameResult {
        val startMs = System.currentTimeMillis()
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()

        // A guessed focal length cannot support a metric result.
        val fx = focalPx
        require(measurementRowNormalized.isFinite() && measurementRowNormalized in 0.12f..0.88f)
        val capturedAtMs = SystemClock.elapsedRealtime()

        // Build a shared colour grid (step = 4px for real-time performance).
        // Luma locates the initial paired edges; HSV then shapes the live contour.
        val step = 4
        val gridW = (w / step).toInt().coerceAtLeast(1)
        val gridH = (h / step).toInt().coerceAtLeast(1)
        val colourGrid by lazy { buildColourGrid(bmp, gridW, gridH, step) }
        val luma by lazy { buildLumaGrid(colourGrid) }

        // ── STAGE 1: Tree / Trunk Detection ───────────────────────────────────
        val segmentation = model?.segmentDetailed(bmp, measurementRowNormalized = measurementRowNormalized)
        val modelBand = segmentation?.let {
            TrunkBandMeasurement.fromMask(it.mask, model!!.inputSize, model!!.inputSize, measurementRowNormalized)
        }
        val modelBox = modelBand?.let { band -> boxFromBand(band, w, h, segmentation!!.confidence, "TRUNK-MODEL") }
        val refinedProposal = if (model == null && gridW >= 24 && gridH >= 24) {
            detectTrunk(luma, gridW, gridH, w, h, step)?.let {
                refineLiveTrunkWithHsv(it, colourGrid, gridW, gridH, w, h, measurementRowNormalized)
            } ?: detectCenteredTrunkWithHsv(colourGrid, gridW, gridH, w, h, measurementRowNormalized)
        } else null
        // An installed trunk model rejecting the scene must not be overridden
        // by colour heuristics that can also detect walls and poles.
        val rawTreeBox = modelBox ?: refinedProposal
        // A still capture must be evaluated independently. Reusing the live
        // track here can blend a previous preview box into a differently
        // cropped ImageCapture frame or briefly resurrect a lost trunk.
        val treeBox = if (useTemporalTracking) stabilizeTrunk(rawTreeBox, capturedAtMs) else rawTreeBox

        // ── STAGE 2: Branch Detection (nested inside tree box) ─────────────────
        // Branch diameter requires independently measured branch boundaries.
        // Do not manufacture it as a fixed fraction of the trunk width.
        val branchBox: DetectionBox? = null

        val allDetections = listOfNotNull(treeBox, branchBox)

        // ── DIAMETER COMPUTATION ───────────────────────────────────────────────
        val trunkDiameter = treeBox?.takeIf {
            it.fresh && distanceM.isFinite() && distanceM > 0f && fx.isFinite() && fx > 0f &&
                (!useTemporalTracking || it.stableFrameCount >= 3)
        }?.let {
            computeDiameter(it.widthPx, distanceM, fx, it.confidence)
        }
        val branchDiameter: DiameterResult? = null

        // ── FPS smoothing ──────────────────────────────────────────────────────
        val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1)
        if (useTemporalTracking) {
            val nowNs = System.nanoTime()
            val dtSec = (nowNs - lastFrameTimeNs) / 1_000_000_000f
            lastFrameTimeNs = nowNs
            if (dtSec > 0f) smoothedFps = smoothedFps * 0.85f + (1f / dtSec) * 0.15f
        }

        val result = YoloFrameResult(
            treeBox = treeBox,
            branchBox = branchBox,
            detections = allDetections,
            trunkDiameter = trunkDiameter,
            branchDiameter = branchDiameter,
            inferenceTimeMs = elapsedMs,
            fps = if (useTemporalTracking) smoothedFps else 0f,
            detectionSource = if (model != null) "Trunk model" else "HSV + edges (no trained model)",
            capturedAtElapsedRealtimeMs = capturedAtMs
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
                PointF(cx, 0.5f), // Proposal guide only; actual band boundaries are validated below.
                PointF(cx, topNorm + (bottomNorm - topNorm) * 0.25f), // Upper Stem
                PointF(cx, topNorm)                              // Crown Base
            ),
            widthFraction = rightNorm - leftNorm,
            widthPx = widthPx,
            heightPx = heightPx
        )
    }

    // ── Stage 2: Branch Detection (inside tree bounding box) ──────────────────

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
        private var distanceM: Float = 0f,
        private var focalPx: Float = 0f
    ) : ImageAnalysis.Analyzer {

        fun setDistance(d: Float) { distanceM = d }
        fun setFocalLength(f: Float) { focalPx = f }

        override fun analyze(image: ImageProxy) {
            try {
                val bmp = PhoneCameraFrames.uprightBitmap(image)
                try {
                    detect(bmp, distanceM, focalPx)
                } finally {
                    bmp.recycle()
                }
            } catch (e: Exception) {
                resetTracking()
                Log.w(TAG, "Live analysis error: ${e.message}")
            } finally {
                image.close()
            }
        }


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
        frameW: Float,
        frameH: Float,
        measurementRow: Float
    ): DetectionBox? {
        val proposalLeft = (proposal.rect.left * gridW).toInt().coerceIn(0, gridW - 2)
        val proposalRight = (proposal.rect.right * gridW).toInt().coerceIn(proposalLeft + 1, gridW)
        val proposalTop = (proposal.rect.top * gridH).toInt().coerceIn(0, gridH - 2)
        val proposalBottom = (proposal.rect.bottom * gridH).toInt().coerceIn(proposalTop + 1, gridH)
        // Learn bark near the DBH/lower-stem band. The upper proposal often
        // contains branches and sky; the very bottom often contains grass.
        val top = ((measurementRow - 0.09f) * gridH).toInt().coerceAtLeast(proposalTop)
        val bottom = ((measurementRow + 0.09f) * gridH).toInt().coerceAtMost(proposalBottom)
        if (bottom - top < 9) return null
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
        val band = TrunkBandMeasurement.fromRows(validated.map { (row, bound) ->
            TrunkBandMeasurement.Row(row.toFloat() / gridH, bound.left.toFloat() / gridW, bound.right.toFloat() / gridW)
        }, measurementRow) ?: return null
        val hsvConfidence = (validated.map { it.second.contrast }.average().toFloat() * 2.5f).coerceIn(0f, 1f)
        return boxFromBand(band, frameW, frameH,
            (proposal.confidence * 0.45f + evidence.profile.reliability * 0.25f + hsvConfidence * 0.30f)
                .coerceIn(0f, 0.97f), "TRUNK-HSV")
    }

    /** Finds a trunk around the aiming line when luminance edges lose against
     * high-contrast bark texture. HSV is learned from a small central stem
     * sample, then both exterior colour transitions are validated across rows. */
    private fun detectCenteredTrunkWithHsv(
        pixels: IntArray,
        gridW: Int,
        gridH: Int,
        frameW: Float,
        frameH: Float,
        measurementRow: Float
    ): DetectionBox? {
        val profileTop = (gridH * (measurementRow - 0.09f)).toInt()
        val profileBottom = (gridH * (measurementRow + 0.09f)).toInt()
        if (profileBottom - profileTop < 9) return null
        val seedHalfWidth = (gridW * 0.055f).toInt().coerceAtLeast(3)
        val candidates = listOf(0.50f, 0.42f, 0.58f).mapNotNull { centreFraction ->
            val centre = (gridW * centreFraction).toInt().coerceIn(seedHalfWidth + 1, gridW - seedHalfWidth - 2)
            val evidence = HsvTrunkRefiner.buildEvidence(
                pixels, gridW, gridH, centre - seedHalfWidth, centre + seedHalfWidth,
                profileTop, profileBottom
            ) ?: return@mapNotNull null
            if (evidence.profile.reliability < 0.20f) return@mapNotNull null
            val rows = (0..8).map { profileTop + ((profileBottom - profileTop - 1) * it / 8) }
            val validated = rows.mapNotNull { row ->
                HsvTrunkRefiner.validateBounds(
                    evidence.likelihood, gridW, gridH,
                    (row - 2).coerceAtLeast(profileTop), (row + 3).coerceAtMost(profileBottom),
                    centre, (gridW * 0.06f).toInt(), (gridW * 0.94f).toInt(), minimumContrast = 0.055f
                )?.takeIf { bound -> (bound.right - bound.left) in (gridW * 0.10f).toInt()..(gridW * 0.62f).toInt() }
                    ?.let { row to it }
            }
            val band = TrunkBandMeasurement.fromRows(validated.map { (row, bound) ->
                TrunkBandMeasurement.Row(row.toFloat() / gridH, bound.left.toFloat() / gridW, bound.right.toFloat() / gridW)
            }, measurementRow) ?: return@mapNotNull null
            val centreOffset = abs((band.left + band.right) * 0.5f - 0.5f)
            val contrast = validated.map { it.second.contrast }.average().toFloat()
            val score = evidence.profile.reliability * 0.35f + (contrast * 3f).coerceAtMost(1f) * 0.45f +
                (1f - centreOffset * 2f).coerceIn(0f, 1f) * 0.20f
            band to score
        }
        val best = candidates.maxByOrNull { it.second } ?: return null
        return boxFromBand(best.first, frameW, frameH,
            (0.48f + best.second * 0.42f).coerceAtMost(0.90f), "TRUNK-HSV")
    }

    private fun boxFromBand(
        band: TrunkBandMeasurement.Band,
        frameW: Float,
        frameH: Float,
        confidence: Float,
        id: String
    ): DetectionBox {
        val top = band.rows.first().y
        val bottom = band.rows.last().y
        val center = (band.left + band.right) * 0.5f
        return DetectionBox(
            id, ClassLabel.TREE_TRUNK, confidence,
            RectF(band.rows.minOf { it.left }, top, band.rows.maxOf { it.right }, bottom),
            0f,
            band.rows.map { PointF(it.left, it.y) } + band.rows.asReversed().map { PointF(it.right, it.y) },
            listOf(PointF(center, bottom), PointF(center, band.row)),
            band.width, band.width * frameW, (bottom - top) * frameH,
            measurementLeftNormalized = band.left,
            measurementRightNormalized = band.right,
            measurementRowNormalized = band.row
        )
    }

    /** Readiness is temporal, but the measurement always uses this frame's
     * actual edges. Missing frames immediately remove all capture evidence. */
    private fun stabilizeTrunk(current: DetectionBox?, nowMs: Long): DetectionBox? {
        val band = current?.let {
            TrunkBandMeasurement.Band(it.measurementLeftNormalized, it.measurementRightNormalized,
                it.measurementRowNormalized, emptyList())
        }
        val count = frameStability.update(band, nowMs)
        return current?.copy(stableFrameCount = count, fresh = true)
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
