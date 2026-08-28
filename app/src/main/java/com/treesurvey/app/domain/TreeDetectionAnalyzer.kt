package com.treesurvey.app.domain

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.sqrt

private const val TAG = "TreeDetectionAnalyzer"

/**
 * Real-time CameraX ImageAnalysis.Analyzer that evaluates live frames
 * to determine if the camera is correctly framed on a tree trunk.
 *
 * Runs on every frame at low resolution (subsampled for speed) and emits
 * a [FrameQuality] state that the UI can use to guide the operator.
 *
 * Analysis performed per frame:
 *   1. Sharpness (Laplacian variance) — rejects blurry frames
 *   2. Vertical edge density in centre band — detects trunk-like structure
 *   3. Exposure check — rejects over/under-exposed frames
 *   4. Trunk width estimation — ensures trunk fills the guide band
 *
 * No AI inference runs here; this is pure fast pixel arithmetic (~2–5ms/frame).
 */
class TreeDetectionAnalyzer : ImageAnalysis.Analyzer {

    private val _quality = MutableStateFlow(FrameQuality.SEARCHING)
    val quality: StateFlow<FrameQuality> = _quality

    /** Expose latest estimated trunk width as a fraction of frame width (0–1) */
    private val _trunkWidthFraction = MutableStateFlow(0f)
    val trunkWidthFraction: StateFlow<Float> = _trunkWidthFraction

    // Subsample factor — analyze every Nth pixel to stay fast
    private val SUBSAMPLE = 4

    override fun analyze(image: ImageProxy) {
        try {
            val bitmap = image.toBitmap() ?: return image.close()
            val quality = analyzeFrame(bitmap)
            _quality.value = quality
        } catch (e: Exception) {
            Log.w(TAG, "Frame analysis error: ${e.message}")
        } finally {
            image.close()
        }
    }

    /**
     * Convert ImageProxy YUV to ARGB Bitmap (low quality, for analysis only).
     */
    private fun ImageProxy.toBitmap(): Bitmap? {
        val buffer = planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /**
     * Analyse a single live frame for trunk framing quality.
     * Returns a [FrameQuality] enum indicating the current guidance state.
     */
    private fun analyzeFrame(bmp: Bitmap): FrameQuality {
        val w = bmp.width
        val h = bmp.height

        // Region of interest: centre 60% of width, centre 40% of height
        val roiLeft   = (w * 0.20f).toInt()
        val roiRight  = (w * 0.80f).toInt()
        val roiTop    = (h * 0.30f).toInt()
        val roiBottom = (h * 0.70f).toInt()
        val roiW = roiRight - roiLeft
        val roiH = roiBottom - roiTop

        // Build subsampled luma array for the ROI
        val subW = roiW / SUBSAMPLE
        val subH = roiH / SUBSAMPLE
        if (subW < 4 || subH < 4) return FrameQuality.SEARCHING
        val luma = FloatArray(subW * subH)

        for (sy in 0 until subH) {
            for (sx in 0 until subW) {
                val px = bmp.getPixel(roiLeft + sx * SUBSAMPLE, roiTop + sy * SUBSAMPLE)
                luma[sy * subW + sx] =
                    0.2126f * Color.red(px) + 0.7152f * Color.green(px) + 0.0722f * Color.blue(px)
            }
        }

        // ── 1. Exposure check ──────────────────────────────────────────────
        val mean = luma.average().toFloat()
        if (mean < 20f) return FrameQuality.TOO_DARK
        if (mean > 230f) return FrameQuality.TOO_BRIGHT

        // ── 2. Sharpness (Laplacian variance) ─────────────────────────────
        val sharpness = laplacianVariance(luma, subW, subH)
        if (sharpness < 50f) return FrameQuality.TOO_BLURRY

        // ── 3. Vertical edge density (trunk detection) ─────────────────────
        val (edgeDensity, estimatedTrunkFraction) = verticalEdgeDensity(luma, subW, subH)
        _trunkWidthFraction.value = estimatedTrunkFraction

        if (edgeDensity < 0.05f) return FrameQuality.NO_TRUNK_FOUND

        // ── 4. Trunk width in guide band ──────────────────────────────────
        if (estimatedTrunkFraction < 0.15f) return FrameQuality.TOO_FAR
        if (estimatedTrunkFraction > 0.90f) return FrameQuality.TOO_CLOSE

        return FrameQuality.READY
    }

    /**
     * Laplacian variance — a classic sharpness metric.
     * High variance = sharp image; low variance = blurry.
     * Kernel: [0,1,0 / 1,-4,1 / 0,1,0]
     */
    private fun laplacianVariance(luma: FloatArray, w: Int, h: Int): Float {
        val lap = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val v = -4f * luma[y * w + x] +
                        luma[(y - 1) * w + x] + luma[(y + 1) * w + x] +
                        luma[y * w + (x - 1)] + luma[y * w + (x + 1)]
                lap[y * w + x] = v
            }
        }
        val mean = lap.average().toFloat()
        return lap.map { (it - mean) * (it - mean) }.average().toFloat()
    }

    /**
     * Count vertical edges (Sobel Gx > threshold) in each column.
     * A trunk appears as a region of high vertical edge density flanked by low-density sky/background.
     * Returns (density, trunk_width_fraction).
     */
    private fun verticalEdgeDensity(luma: FloatArray, w: Int, h: Int): Pair<Float, Float> {
        val colEdgeCount = IntArray(w)
        val threshold = 30f

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val gx = abs(luma[y * w + (x + 1)] - luma[y * w + (x - 1)])
                if (gx > threshold) colEdgeCount[x]++
            }
        }

        val maxCount = colEdgeCount.max().toFloat().coerceAtLeast(1f)
        val normalised = colEdgeCount.map { it / maxCount }

        // Find contiguous high-density columns (trunk region)
        val densityThresh = 0.3f
        var trunkStart = -1; var trunkEnd = -1; var maxTrunkWidth = 0
        var curStart = -1

        for (x in normalised.indices) {
            if (normalised[x] >= densityThresh) {
                if (curStart < 0) curStart = x
            } else {
                if (curStart >= 0) {
                    val width = x - curStart
                    if (width > maxTrunkWidth) {
                        maxTrunkWidth = width; trunkStart = curStart; trunkEnd = x
                    }
                    curStart = -1
                }
            }
        }

        val overall = normalised.average().toFloat()
        val trunkFraction = maxTrunkWidth.toFloat() / w
        return Pair(overall, trunkFraction)
    }
}

/**
 * Frame quality states emitted by [TreeDetectionAnalyzer].
 * Mapped to guidance text in the UI.
 */
enum class FrameQuality(val guidanceText: String) {
    SEARCHING       ("Searching for trunk…"),
    NO_TRUNK_FOUND  ("No trunk detected — aim at tree"),
    TOO_FAR         ("Move closer to the trunk"),
    TOO_CLOSE       ("Step back — trunk too wide"),
    TOO_BLURRY      ("Hold still — camera shaking"),
    TOO_DARK        ("Too dark — improve lighting"),
    TOO_BRIGHT      ("Too bright — reposition"),
    READY           ("READY — Press Trigger")
}
