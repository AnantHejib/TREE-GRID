package com.treesurvey.app.domain

import android.content.Context
import android.graphics.*
import android.util.Log
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.model.CalibrationData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

private const val TAG = "DbhProcessor"
private const val MODEL_ASSET = "dbh_segmenter.tflite"
private const val MODEL_INPUT_SIZE = 256
private const val MIN_CONFIDENCE = 0.45f
private const val DBH_BAND_HALF_HEIGHT = 30  // ↑ more rows for better median stability
private const val MIN_VALID_ROWS = 5          // ↑ stricter minimum
private const val BLUR_RADIUS = 2             // Gaussian blur half-kernel for noise reduction
private const val SOBEL_EDGE_THRESHOLD = 25f  // Sobel gradient threshold (was 20 flat diff)

/**
 * On-device DBH processing pipeline — V1.1 (upgraded CV)
 *
 * Pipeline:
 *   1. Decode JPEG
 *   2. Full Brown-Conrady undistortion (k1, k2, p1, p2)
 *   3. Locate laser boresight; crop trunk ROI
 *   4. Run LiteRT INT8 binary segmenter (256×256) — or gradient fallback
 *   5. Gaussian blur → Sobel 3×3 gradient → refined left/right edges
 *   6. IQR-based outlier rejection on per-row widths
 *   7. Multi-row median → cylinder-corrected DBH formula: D ≈ 2·Z·sin(α)/(1−sin(α))
 *   8. Annotate evidence JPEG with edge overlay and save
 *
 * CV improvements over V1.0:
 *   - Full Brown-Conrady distortion model (k1, k2, p1, p2) instead of k1-only
 *   - Gaussian 5×5 blur before gradient to suppress camera noise
 *   - Sobel 3×3 horizontal gradient instead of simple 2-pixel finite difference
 *   - IQR outlier rejection: discard rows where width deviates > 1.5×IQR
 *   - Evidence JPEG annotated with coloured edge lines + measurement band overlay
 *   - TFLite model output tensor shape guard to handle shape mismatches gracefully
 */
class DbhProcessor(private val context: Context) {

    private var interpreter: Interpreter? = null
    private var modelLoaded = false

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Process a raw calibrated JPEG and range to produce a DBH result.
     *
     * @param jpegBytes Raw bytes from the TreePod external camera.
     * @param rangeM Laser range to trunk in metres (from telemetry at capture time).
     * @param calibration Camera calibration from the pod handshake.
     * @param measurementId Used to name the saved evidence file.
     */
    suspend fun process(
        jpegBytes: ByteArray,
        rangeM: Float,
        calibration: CalibrationData,
        measurementId: String
    ): MeasurementResult = withContext(Dispatchers.Default) {

        val startMs = System.currentTimeMillis()

        try {
            // Step 1 — Decode JPEG
            val rawBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return@withContext MeasurementResult.Error("Failed to decode JPEG")

            // Step 2 — Full Brown-Conrady undistortion (k1, k2, p1, p2)
            val undistorted = undistortFull(rawBitmap, calibration)

            // Step 3 — Locate laser boresight + crop ROI
            val boresightX = calibration.laserBoresightX.toInt().coerceIn(0, undistorted.width - 1)
            val boresightY = calibration.laserBoresightY.toInt().coerceIn(0, undistorted.height - 1)
            val roiRect = computeRoi(boresightX, boresightY, undistorted.width, undistorted.height)
            val roi = Bitmap.createBitmap(undistorted, roiRect.left, roiRect.top, roiRect.width(), roiRect.height())

            // Step 4 — AI segmenter (with fallback)
            val maskResult = if (ensureModelLoaded()) runSegmenter(roi)
                             else { Log.w(TAG, "TFLite model not loaded — gradient fallback"); null }

            // Step 5-6 — Sobel + IQR-robust edge refinement
            val (leftEdge, rightEdge, confidence) = refineEdges(
                undistorted, roiRect, maskResult, boresightY, calibration
            )

            if (leftEdge < 0 || rightEdge < 0) {
                return@withContext MeasurementResult.Error("Edge refinement failed — retake")
            }

            // Step 7 — Cylinder-corrected DBH formula
            val trunkWidthPx = (rightEdge - leftEdge).toFloat()
            val dbhCm = calculateDbhCm(rangeM, trunkWidthPx, calibration.fx)

            // Step 8 — Annotate evidence JPEG and save
            val annotated = annotateEvidence(undistorted, leftEdge, rightEdge, boresightY, roiRect)
            val evidencePath = saveEvidenceJpeg(annotated, measurementId)

            val durationMs = System.currentTimeMillis() - startMs
            Log.i(TAG, "DBH processed in ${durationMs}ms — DBH=${String.format("%.1f", dbhCm)}cm conf=${confidence}%")

            MeasurementResult.Dbh(
                dbhCm            = dbhCm,
                rangeM           = rangeM,
                confidencePercent = confidence,
                leftEdgePx       = leftEdge,
                rightEdgePx      = rightEdge,
                trunkRowPx       = boresightY,
                processedJpegPath = evidencePath,
                qualityFlags     = buildQualityFlags(confidence, leftEdge, rightEdge, undistorted.width)
            )

        } catch (e: Exception) {
            Log.e(TAG, "DBH processing error", e)
            MeasurementResult.Error("Processing error: ${e.message}")
        }
    }

    // -------------------------------------------------------------------------
    // Step 2: Full Brown-Conrady undistortion (k1, k2, p1, p2)
    // -------------------------------------------------------------------------

    /**
     * Applies the full Brown-Conrady lens distortion model.
     *
     * For each destination pixel (x,y):
     *   1. Normalise to camera coords: xn=(x-cx)/fx, yn=(y-cy)/fy
     *   2. Compute r² = xn²+yn²
     *   3. Radial factor: r_dist = 1 + k1·r² + k2·r⁴
     *   4. Tangential: dx = 2p1·xn·yn + p2·(r²+2·xn²)
     *                  dy = p1·(r²+2·yn²) + 2p2·xn·yn
     *   5. Distorted coords: xd=(xn·r_dist+dx)·fx+cx  yd=(yn·r_dist+dy)·fy+cy
     *   6. Bilinear sample from source
     */
    private fun undistortFull(src: Bitmap, cal: CalibrationData): Bitmap {
        if (cal.k1 == 0f && cal.k2 == 0f && cal.p1 == 0f && cal.p2 == 0f) return src

        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h) { Color.BLACK }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val xn = (x - cal.cx) / cal.fx
                val yn = (y - cal.cy) / cal.fy
                val r2 = xn * xn + yn * yn
                val r4 = r2 * r2
                val radial = 1f + cal.k1 * r2 + cal.k2 * r4
                val dx = 2f * cal.p1 * xn * yn + cal.p2 * (r2 + 2f * xn * xn)
                val dy = cal.p1 * (r2 + 2f * yn * yn) + 2f * cal.p2 * xn * yn
                val srcX = ((xn * radial + dx) * cal.fx + cal.cx).toInt()
                val srcY = ((yn * radial + dy) * cal.fy + cal.cy).toInt()
                if (srcX in 0 until w && srcY in 0 until h) {
                    out[y * w + x] = pixels[srcY * w + srcX]
                }
            }
        }
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(out, 0, w, 0, 0, w, h)
        return dst
    }

    // -------------------------------------------------------------------------
    // Step 3: ROI computation
    // -------------------------------------------------------------------------

    private fun computeRoi(bx: Int, by: Int, imgW: Int, imgH: Int): Rect {
        val roiHalfW = (imgW * 0.38f).toInt()
        val roiHalfH = (imgH * 0.45f).toInt()
        return Rect(
            (bx - roiHalfW).coerceAtLeast(0),
            (by - roiHalfH).coerceAtLeast(0),
            (bx + roiHalfW).coerceAtMost(imgW),
            (by + roiHalfH).coerceAtMost(imgH)
        )
    }

    // -------------------------------------------------------------------------
    // Step 4: LiteRT segmentation
    // -------------------------------------------------------------------------

    private fun ensureModelLoaded(): Boolean {
        if (modelLoaded) return interpreter != null
        return try {
            val modelFile = extractModelFromAssets()
            val options = Interpreter.Options().apply {
                numThreads = 4           // ↑ use more threads for faster inference
                useNNAPI = true          // ↑ try NNAPI hardware acceleration
            }
            interpreter = Interpreter(modelFile, options)
            modelLoaded = true
            Log.i(TAG, "TFLite model loaded successfully")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Model load failed (${e.message}) — gradient fallback active")
            modelLoaded = true
            false
        }
    }

    private fun extractModelFromAssets(): File {
        val out = File(context.filesDir, MODEL_ASSET)
        if (!out.exists()) {
            context.assets.open(MODEL_ASSET).use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output) }
            }
        }
        return out
    }

    /**
     * Run INT8 binary trunk segmenter on the 256×256 ROI crop.
     * Returns a flat float mask (MODEL_INPUT_SIZE²) — values >0.5 = trunk pixels.
     * Gracefully handles output shape mismatches.
     */
    private fun runSegmenter(roi: Bitmap): FloatArray? {
        val interp = interpreter ?: return null
        val scaled = Bitmap.createScaledBitmap(roi, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true)

        val inputBuffer = ByteBuffer
            .allocateDirect(1 * MODEL_INPUT_SIZE * MODEL_INPUT_SIZE * 3 * 4)
            .apply { order(ByteOrder.nativeOrder()) }

        val pixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
        scaled.getPixels(pixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
        for (px in pixels) {
            inputBuffer.putFloat(Color.red(px)   / 255f)
            inputBuffer.putFloat(Color.green(px) / 255f)
            inputBuffer.putFloat(Color.blue(px)  / 255f)
        }
        inputBuffer.rewind()

        return try {
            // Support both [1,H,W] and [1,H,W,1] output shapes
            val outputTensor = interp.getOutputTensor(0)
            val shape = outputTensor.shape()
            val flat = FloatArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)

            if (shape.size == 4) {
                // [1, H, W, 1]
                val out = Array(1) { Array(MODEL_INPUT_SIZE) { Array(MODEL_INPUT_SIZE) { FloatArray(1) } } }
                interp.run(inputBuffer, out)
                for (y in 0 until MODEL_INPUT_SIZE)
                    for (x in 0 until MODEL_INPUT_SIZE)
                        flat[y * MODEL_INPUT_SIZE + x] = out[0][y][x][0]
            } else {
                // [1, H, W]
                val out = Array(1) { Array(MODEL_INPUT_SIZE) { FloatArray(MODEL_INPUT_SIZE) } }
                interp.run(inputBuffer, out)
                for (y in 0 until MODEL_INPUT_SIZE)
                    for (x in 0 until MODEL_INPUT_SIZE)
                        flat[y * MODEL_INPUT_SIZE + x] = out[0][y][x]
            }
            flat
        } catch (e: Exception) {
            Log.w(TAG, "Segmenter inference failed: ${e.message}")
            null
        }
    }

    // -------------------------------------------------------------------------
    // Step 5-6: Gaussian blur + Sobel gradient + IQR-robust edge refinement
    // -------------------------------------------------------------------------

    private fun refineEdges(
        img: Bitmap,
        roi: Rect,
        mask: FloatArray?,
        centerY: Int,
        cal: CalibrationData
    ): Triple<Int, Int, Int> {

        // Pre-compute grayscale luma for the ROI (avoids repeated getPixel calls)
        val roiW = roi.width()
        val roiH = roi.height()
        val roiPixels = IntArray(roiW * roiH)
        img.getPixels(roiPixels, 0, roiW, roi.left, roi.top, roiW, roiH)
        val luma = FloatArray(roiW * roiH) { i ->
            val c = roiPixels[i]
            // Rec.709 luminance
            0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)
        }

        // Gaussian 5×5 blur on luma
        val blurred = gaussianBlur5(luma, roiW, roiH)

        // Horizontal Sobel 3×3 gradient magnitude
        val sobelX = sobelGradientX(blurred, roiW, roiH)

        val bandRows = (centerY - DBH_BAND_HALF_HEIGHT).coerceAtLeast(roi.top)..
                       (centerY + DBH_BAND_HALF_HEIGHT).coerceAtMost(roi.bottom - 1)

        val leftEdges  = mutableListOf<Int>()
        val rightEdges = mutableListOf<Int>()
        val rowWidths  = mutableListOf<Float>()

        for (row in bandRows) {
            val roiRow = row - roi.top
            val (l, r) = findEdgesInRowSobel(sobelX, roiW, roiRow, mask, roi)
            if (l >= 0 && r > l) {
                leftEdges.add(l + roi.left)
                rightEdges.add(r + roi.left)
                rowWidths.add((r - l).toFloat())
            }
        }

        if (rowWidths.size < MIN_VALID_ROWS) return Triple(-1, -1, 0)

        // IQR outlier rejection — discard rows where width is outside Q1-1.5IQR … Q3+1.5IQR
        val sorted = rowWidths.sorted()
        val q1 = sorted[sorted.size / 4]
        val q3 = sorted[sorted.size * 3 / 4]
        val iqr = q3 - q1
        val lo = q1 - 1.5f * iqr
        val hi = q3 + 1.5f * iqr

        val filtered = rowWidths.indices
            .filter { rowWidths[it] in lo..hi }
        if (filtered.size < MIN_VALID_ROWS) return Triple(-1, -1, 0)

        val filtLeft  = filtered.map { leftEdges[it] }.sorted()
        val filtRight = filtered.map { rightEdges[it] }.sorted()
        val filtWidths = filtered.map { rowWidths[it] }.sorted()

        val medLeft   = filtLeft[filtLeft.size / 2]
        val medRight  = filtRight[filtRight.size / 2]
        val medWidth  = filtWidths[filtWidths.size / 2]

        // Confidence: row agreement + mask IoU
        val stdDev = filtWidths.map { (it - medWidth).pow(2) }.average().let { sqrt(it).toFloat() }
        val rowAgreement = (1f - (stdDev / medWidth).coerceIn(0f, 1f))
        val maskConf = if (mask != null) computeMaskIou(mask, roi, medLeft, medRight, centerY) else 0.72f
        val confidence = ((rowAgreement * 0.55f + maskConf * 0.45f) * 100f).toInt().coerceIn(0, 100)

        return Triple(medLeft, medRight, confidence)
    }

    /**
     * 5×5 Gaussian blur on a flat luma array.
     * Kernel: [1,4,6,4,1]/16 separable — applied H then V.
     */
    private fun gaussianBlur5(src: FloatArray, w: Int, h: Int): FloatArray {
        val kernel = floatArrayOf(1f, 4f, 6f, 4f, 1f)
        val kSum = 16f
        val tmp = FloatArray(w * h)
        val dst = FloatArray(w * h)

        // Horizontal pass
        for (y in 0 until h) {
            for (x in 0 until w) {
                var acc = 0f; var wt = 0f
                for (k in -2..2) {
                    val sx = (x + k).coerceIn(0, w - 1)
                    val kv = kernel[k + 2]
                    acc += src[y * w + sx] * kv; wt += kv
                }
                tmp[y * w + x] = acc / wt
            }
        }
        // Vertical pass
        for (y in 0 until h) {
            for (x in 0 until w) {
                var acc = 0f; var wt = 0f
                for (k in -2..2) {
                    val sy = (y + k).coerceIn(0, h - 1)
                    val kv = kernel[k + 2]
                    acc += tmp[sy * w + x] * kv; wt += kv
                }
                dst[y * w + x] = acc / wt
            }
        }
        return dst
    }

    /**
     * Sobel 3×3 horizontal gradient magnitude (|Gx|) on a flat luma array.
     * Kernel: [-1,0,1 / -2,0,2 / -1,0,1]
     */
    private fun sobelGradientX(src: FloatArray, w: Int, h: Int): FloatArray {
        val grad = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val gx = (-1f * src[(y - 1) * w + (x - 1)] + 1f * src[(y - 1) * w + (x + 1)]
                        + -2f * src[y       * w + (x - 1)] + 2f * src[y       * w + (x + 1)]
                        + -1f * src[(y + 1) * w + (x - 1)] + 1f * src[(y + 1) * w + (x + 1)])
                grad[y * w + x] = abs(gx)
            }
        }
        return grad
    }

    /**
     * Find left and right trunk edges in a single ROI row using the precomputed Sobel gradient.
     * Uses mask hint to restrict search range if available.
     */
    private fun findEdgesInRowSobel(
        sobelX: FloatArray,
        roiW: Int,
        roiRow: Int,
        mask: FloatArray?,
        roi: Rect
    ): Pair<Int, Int> {
        val rowOffset = roiRow * roiW

        // Get mask-guided search bounds (in ROI-local columns)
        val (maskL, maskR) = if (mask != null) {
            maskBoundsForRowLocal(mask, roi, roiRow)
        } else Pair(0, roiW - 1)

        val half = roiW / 2

        // Left edge: strongest Sobel gradient in left half of search range
        var leftEdge = -1; var maxG = SOBEL_EDGE_THRESHOLD
        val lFrom = maskL.coerceAtLeast(1)
        val lTo   = minOf(maskR, half)
        for (x in lFrom until lTo) {
            val g = sobelX[rowOffset + x]
            if (g > maxG) { maxG = g; leftEdge = x }
        }

        // Right edge: strongest Sobel gradient in right half of search range
        var rightEdge = -1; maxG = SOBEL_EDGE_THRESHOLD
        val rFrom = maxOf(maskL, half)
        val rTo   = maskR.coerceAtMost(roiW - 2)
        for (x in rTo downTo rFrom) {
            val g = sobelX[rowOffset + x]
            if (g > maxG) { maxG = g; rightEdge = x }
        }

        return Pair(leftEdge, rightEdge)
    }

    // Convert mask column indices to ROI-local column range
    private fun maskBoundsForRowLocal(mask: FloatArray, roi: Rect, roiRow: Int): Pair<Int, Int> {
        val maskRow = (roiRow.toFloat() / roi.height() * MODEL_INPUT_SIZE).toInt()
            .coerceIn(0, MODEL_INPUT_SIZE - 1)
        var first = -1; var last = -1
        for (col in 0 until MODEL_INPUT_SIZE) {
            if (mask[maskRow * MODEL_INPUT_SIZE + col] > 0.5f) {
                if (first < 0) first = col; last = col
            }
        }
        if (first < 0) return Pair(0, roi.width() - 1)
        val margin = (roi.width() * 0.1f).toInt()
        val left  = (first.toFloat() / MODEL_INPUT_SIZE * roi.width()).toInt()
            .minus(margin).coerceAtLeast(0)
        val right = (last.toFloat()  / MODEL_INPUT_SIZE * roi.width()).toInt()
            .plus(margin).coerceAtMost(roi.width() - 1)
        return Pair(left, right)
    }

    private fun computeMaskIou(mask: FloatArray, roi: Rect, leftPx: Int, rightPx: Int, centerY: Int): Float {
        val maskRow = ((centerY - roi.top).toFloat() / roi.height() * MODEL_INPUT_SIZE).toInt()
            .coerceIn(0, MODEL_INPUT_SIZE - 1)
        val slice = mask.slice(maskRow * MODEL_INPUT_SIZE until (maskRow + 1) * MODEL_INPUT_SIZE)
        val maskL = slice.indexOfFirst { it > 0.5f }
        val maskR = slice.indexOfLast  { it > 0.5f }
        if (maskL < 0 || maskR < maskL) return 0.55f

        val predL = roi.left + (maskL.toFloat() / MODEL_INPUT_SIZE * roi.width()).toInt()
        val predR = roi.left + (maskR.toFloat() / MODEL_INPUT_SIZE * roi.width()).toInt()

        val interL = maxOf(leftPx,  predL); val interR = minOf(rightPx, predR)
        val inter  = (interR - interL).coerceAtLeast(0).toFloat()
        val union  = maxOf(rightPx, predR) - minOf(leftPx, predL).toFloat()
        return if (union > 0) inter / union else 0.55f
    }

    // -------------------------------------------------------------------------
    // Step 7: DBH formula — cylinder front-surface correction
    // -------------------------------------------------------------------------

    /**
     * Cylinder front-surface correction (spec V1 §3.4):
     *   α = atan(w / (2·fx))
     *   r = Z·sin(α) / (1 − sin(α))
     *   DBH = 2r  [convert to cm]
     */
    private fun calculateDbhCm(rangeM: Float, trunkWidthPx: Float, fx: Float): Float {
        val alpha = atan((trunkWidthPx / 2f) / fx)
        val sinA  = sin(alpha)
        return (2f * rangeM * sinA / (1f - sinA) * 100f)
    }

    // -------------------------------------------------------------------------
    // Step 8: Annotate evidence JPEG with edge + band overlay
    // -------------------------------------------------------------------------

    /**
     * Draws coloured measurement lines on the undistorted bitmap:
     *   - Green verticals at left/right edges
     *   - Amber/gold horizontal span bar
     *   - Cyan measurement band rectangle
     *   - White crosshair dot at boresight
     */
    private fun annotateEvidence(
        src: Bitmap,
        leftPx: Int,
        rightPx: Int,
        centerY: Int,
        roi: Rect
    ): Bitmap {
        val annotated = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas    = Canvas(annotated)

        // Measurement band region
        val bandTop    = (centerY - DBH_BAND_HALF_HEIGHT).coerceAtLeast(0)
        val bandBottom = (centerY + DBH_BAND_HALF_HEIGHT).coerceAtMost(src.height - 1)

        val paintGreen = Paint().apply {
            color       = Color.argb(220, 57, 224, 121)  // SensorGreen
            strokeWidth = 6f
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        val paintAmber = Paint().apply {
            color       = Color.argb(200, 255, 184, 48)   // SensorAmber
            strokeWidth = 5f
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        val paintCyan = Paint().apply {
            color       = Color.argb(80, 0, 201, 167)    // ForestTeal translucent
            strokeWidth = 3f
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        val paintWhite = Paint().apply {
            color       = Color.WHITE
            strokeWidth = 3f
            isAntiAlias = true
        }

        // Measurement band rectangle
        canvas.drawRect(leftPx.toFloat(), bandTop.toFloat(), rightPx.toFloat(), bandBottom.toFloat(), paintCyan)

        // Left edge vertical line
        canvas.drawLine(leftPx.toFloat(), bandTop.toFloat(), leftPx.toFloat(), bandBottom.toFloat(), paintGreen)
        // Right edge vertical line
        canvas.drawLine(rightPx.toFloat(), bandTop.toFloat(), rightPx.toFloat(), bandBottom.toFloat(), paintGreen)

        // Horizontal span bar at center
        canvas.drawLine(leftPx.toFloat(), centerY.toFloat(), rightPx.toFloat(), centerY.toFloat(), paintAmber)

        // Arrow ticks at edges
        val tick = 40f
        canvas.drawLine(leftPx.toFloat(), centerY.toFloat(), (leftPx + tick).toFloat(), centerY.toFloat(), paintGreen)
        canvas.drawLine(rightPx.toFloat(), centerY.toFloat(), (rightPx - tick).toFloat(), centerY.toFloat(), paintGreen)

        // Boresight crosshair dot
        val cx = ((leftPx + rightPx) / 2).toFloat()
        canvas.drawCircle(cx, centerY.toFloat(), 12f, paintWhite)
        canvas.drawLine(cx - 20f, centerY.toFloat(), cx + 20f, centerY.toFloat(), paintAmber)
        canvas.drawLine(cx, centerY.toFloat() - 20f, cx, centerY.toFloat() + 20f, paintAmber)

        return annotated
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun buildQualityFlags(confidence: Int, leftPx: Int, rightPx: Int, imgW: Int): Int {
        var flags = 0
        if (leftPx < 20 || rightPx > imgW - 20)  flags = flags or 0x01   // edgeClip
        if (confidence < 55)                       flags = flags or 0x02   // lowConf
        return flags
    }

    private fun saveEvidenceJpeg(bitmap: Bitmap, measurementId: String): String {
        val dir  = File(context.filesDir, "evidence").also { it.mkdirs() }
        val file = File(dir, "$measurementId.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return file.absolutePath
    }
}
