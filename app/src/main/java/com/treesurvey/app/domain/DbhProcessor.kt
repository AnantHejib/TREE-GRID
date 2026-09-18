package com.treesurvey.app.domain

import android.content.Context
import android.graphics.*
import android.util.Log
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.model.CalibrationData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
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
    private var yolo11Segmenter: Yolo11SegModel? = null
    private var modelLoaded = false
    private var modelInputSize = MODEL_INPUT_SIZE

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
        measurementId: String,
        trunkHintNormalized: RectF? = null,
        additionalQualityFlags: Int = 0,
        rangeStdM: Float = 0.01f,
        pitchDeg: Float = 0f,
        rollDeg: Float = 0f,
        isSensorDistance: Boolean = true
    ): MeasurementResult = withContext(Dispatchers.Default) {

        val startMs = System.currentTimeMillis()

        if (abs(pitchDeg) > 12f || abs(rollDeg) > 8f) {
            return@withContext MeasurementResult.Error(
                "Extreme pose rejected: pitch (${String.format(Locale.US, "%.1f", pitchDeg)}°) must be within ±12° and roll (${String.format(Locale.US, "%.1f", rollDeg)}°) within ±8°"
            )
        }

        try {
            // Step 1 — Decode JPEG
            val rawBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return@withContext MeasurementResult.Error("Failed to decode JPEG")

            // Step 2 — Full Brown-Conrady undistortion (k1, k2, p1, p2)
            val captureCalibration = scaleCalibration(calibration, rawBitmap.width, rawBitmap.height)
            val undistorted = undistortFull(rawBitmap, captureCalibration)

            // Step 3 — Use the detected phone-camera trunk when available; otherwise
            // retain the calibrated TreePod boresight workflow.
            val boresightX = trunkHintNormalized?.centerX()?.times(undistorted.width)?.toInt()
                ?: captureCalibration.laserBoresightX.toInt()
            val boresightY = trunkHintNormalized?.centerY()?.times(undistorted.height)?.toInt()
                ?: captureCalibration.laserBoresightY.toInt()
            val safeBoresightX = boresightX.coerceIn(0, undistorted.width - 1)
            val safeBoresightY = boresightY.coerceIn(0, undistorted.height - 1)
            val roiRect = trunkHintNormalized?.let {
                computeDetectedTrunkRoi(it, safeBoresightY, undistorted.width, undistorted.height)
            } ?: computeRoi(safeBoresightX, safeBoresightY, undistorted.width, undistorted.height)
            val roi = Bitmap.createBitmap(undistorted, roiRect.left, roiRect.top, roiRect.width(), roiRect.height())

            // Step 4 — AI segmenter (with fallback)
            val maskResult = if (ensureModelLoaded()) runSegmenter(roi)
                             else { Log.w(TAG, "TFLite model not loaded — gradient fallback"); null }
            val modelFallbackFlag = if (maskResult == null) 0x10 else 0

            // Step 5-6 — Sobel + IQR-robust edge refinement
            val expectedLeftPx = trunkHintNormalized?.left?.times(undistorted.width)?.toInt()
            val expectedRightPx = trunkHintNormalized?.right?.times(undistorted.width)?.toInt()
            val edgeResult = refineEdges(
                undistorted,
                roiRect,
                maskResult,
                safeBoresightY,
                expectedLeftPx,
                expectedRightPx
            )
            val leftEdge = edgeResult.leftEdge
            val rightEdge = edgeResult.rightEdge
            val confidence = edgeResult.confidence

            if (leftEdge < 0 || rightEdge < 0) {
                return@withContext MeasurementResult.Error(
                    edgeResult.rejectionReason ?: "Edge refinement failed — trunk boundaries could not be verified"
                )
            }

            // Reject edge clipping at image boundaries
            if (leftEdge <= 4 || rightEdge >= undistorted.width - 4) {
                return@withContext MeasurementResult.Error("Trunk edge clipped by frame border — re-center the trunk")
            }

            // Reject if TSD20 beam footprint (3.4° FoV) spills outside trunk bark edges
            val beamHalfAngleRad = Math.toRadians(1.7)
            val beamFootprintRadiusPx = (captureCalibration.fx * tan(beamHalfAngleRad)).toFloat()
            val laserX = safeBoresightX.toFloat()
            val beamLeftPx = laserX - beamFootprintRadiusPx
            val beamRightPx = laserX + beamFootprintRadiusPx

            if (beamLeftPx < leftEdge || beamRightPx > rightEdge) {
                return@withContext MeasurementResult.Error(
                    "TSD20 beam footprint (3.4° FoV) spills outside trunk bark edges (${leftEdge}..${rightEdge} px) — center trunk on laser boresight or move closer"
                )
            }

            // Step 7 — Cylinder-corrected DBH formula
            val trunkWidthPx = (rightEdge - leftEdge).toFloat()
            val widthStdPx = (0.5f + trunkWidthPx * (1f - confidence / 100f) * 0.12f)
                .coerceAtMost(trunkWidthPx * 0.15f)
            val focalRelativeStd = if (additionalQualityFlags and 0x08 != 0) 0.08f else 0.005f
            val estimate = DbhGeometry.estimate(
                rangeM = rangeM,
                trunkWidthPx = trunkWidthPx,
                focalLengthPx = captureCalibration.fx,
                rangeStdM = rangeStdM,
                widthStdPx = widthStdPx,
                focalStdPx = captureCalibration.fx * focalRelativeStd
            )
            val dbhCm = estimate.diameterCm
            if (!dbhCm.isFinite() || dbhCm !in 1f..500f) {
                return@withContext MeasurementResult.Error(
                    "DBH geometry is outside the measurable range — verify distance and camera calibration"
                )
            }

            val effectiveMask = maskResult ?: synthesizeTrunkMask(roiRect, leftEdge, rightEdge)

            // Step 8 — Annotate evidence JPEG and save
            val annotated = annotateEvidence(
                src = undistorted,
                leftPx = leftEdge,
                rightPx = rightEdge,
                centerY = safeBoresightY,
                roi = roiRect,
                mask = effectiveMask,
                dbhCm = dbhCm,
                rangeM = rangeM,
                pitchDeg = pitchDeg,
                rollDeg = rollDeg,
                confidence = confidence,
                isSensorDistance = isSensorDistance
            )
            val evidencePath = saveEvidenceJpeg(annotated, measurementId)
            val maskPath = saveRawMaskJpeg(effectiveMask, roiRect, undistorted.width, undistorted.height, leftEdge, rightEdge, measurementId)

            val durationMs = System.currentTimeMillis() - startMs
            Log.i(TAG, "DBH processed in ${durationMs}ms — DBH=${String.format("%.1f", dbhCm)}cm conf=${confidence}%")

            val rangeUncertainty = maxOf(0.05f, rangeM * 0.01f)
            val focalUncertainty = captureCalibration.fx * focalRelativeStd

            MeasurementResult.Dbh(
                dbhCm            = dbhCm,
                rangeM           = rangeM,
                confidencePercent = confidence,
                uncertaintyCm    = estimate.uncertaintyCm,
                leftEdgePx       = leftEdge,
                rightEdgePx      = rightEdge,
                trunkRowPx       = safeBoresightY,
                processedJpegPath = evidencePath,
                qualityFlags     = buildQualityFlags(confidence, leftEdge, rightEdge, undistorted.width) or
                    additionalQualityFlags or modelFallbackFlag or
                    (if (estimate.uncertaintyCm > max(1.0f, dbhCm * 0.05f)) 0x20 else 0),
                rawMaskJpegPath  = maskPath,
                pitchDeg         = pitchDeg,
                rollDeg          = rollDeg,
                bandRowCoveragePercent = edgeResult.coveragePercent,
                widthSpreadPx    = edgeResult.widthSpreadPx,
                calibratedRangeUncertaintyM = rangeUncertainty,
                focalUncertaintyPx = focalUncertainty
            )

        } catch (e: Exception) {
            Log.e(TAG, "DBH processing error", e)
            MeasurementResult.Error("Processing error: ${e.message}")
        }
    }

    private fun scaleCalibration(calibration: CalibrationData, width: Int, height: Int): CalibrationData {
        if (calibration.imageWidthPx == width && calibration.imageHeightPx == height) return calibration
        val scaleX = width.toFloat() / calibration.imageWidthPx.coerceAtLeast(1)
        val scaleY = height.toFloat() / calibration.imageHeightPx.coerceAtLeast(1)
        return calibration.copy(
            imageWidthPx = width,
            imageHeightPx = height,
            fx = calibration.fx * scaleX,
            fy = calibration.fy * scaleY,
            cx = calibration.cx * scaleX,
            cy = calibration.cy * scaleY,
            laserBoresightX = calibration.laserBoresightX * scaleX,
            laserBoresightY = calibration.laserBoresightY * scaleY
        )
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

    private fun computeDetectedTrunkRoi(bounds: RectF, centerY: Int, imgW: Int, imgH: Int): Rect {
        val detectedLeft = (bounds.left.coerceIn(0f, 1f) * imgW).toInt()
        val detectedRight = (bounds.right.coerceIn(0f, 1f) * imgW).toInt()
        val detectedWidth = (detectedRight - detectedLeft).coerceAtLeast(24)
        val marginX = (detectedWidth * 0.22f).toInt()
        val halfHeight = (imgH * 0.18f).toInt().coerceAtLeast(DBH_BAND_HALF_HEIGHT + 4)
        val left = (detectedLeft - marginX).coerceIn(0, imgW - 2)
        val right = (detectedRight + marginX).coerceIn(left + 2, imgW)
        val top = (centerY - halfHeight).coerceIn(0, imgH - 2)
        val bottom = (centerY + halfHeight).coerceIn(top + 2, imgH)
        return Rect(left, top, right, bottom)
    }

    // -------------------------------------------------------------------------
    // Step 4: LiteRT segmentation
    // -------------------------------------------------------------------------

    private fun ensureModelLoaded(): Boolean {
        if (modelLoaded) return yolo11Segmenter != null || interpreter != null
        return try {
            Yolo11SegModel.load(context)?.let { model ->
                yolo11Segmenter = model
                modelInputSize = model.inputSize
                modelLoaded = true
                Log.i(TAG, "Custom YOLO11s-seg trunk model loaded: ${model.inputSize}x${model.inputSize}")
                return true
            }

            val modelFile = extractModelFromAssets()
            val options = Interpreter.Options().apply {
                numThreads = 4           // ↑ use more threads for faster inference
                useNNAPI = true          // ↑ try NNAPI hardware acceleration
            }
            interpreter = Interpreter(modelFile, options)
            val inputShape = interpreter!!.getInputTensor(0).shape()
            require(
                inputShape.size == 4 && inputShape[0] == 1 &&
                    inputShape[1] == inputShape[2] && inputShape[3] == 3
            ) { "Expected model input [1,N,N,3], got ${inputShape.contentToString()}" }
            modelInputSize = inputShape[1]

            val outputShape = interpreter!!.getOutputTensor(0).shape()
            val outputElements = outputShape.fold(1) { total, value -> total * value }
            require(outputElements == modelInputSize * modelInputSize) {
                "Expected one binary mask value per pixel, got ${outputShape.contentToString()}"
            }
            modelLoaded = true
            Log.i(TAG, "TFLite trunk segmenter loaded: ${modelInputSize}x$modelInputSize")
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
     * Runs a binary trunk segmenter on the detected ROI. FLOAT32, UINT8 and
     * INT8 tensors are supported and dequantized to a 0..1 probability mask.
     */
    private fun runSegmenter(roi: Bitmap): FloatArray? {
        yolo11Segmenter?.let { return it.segment(roi) }
        val interp = interpreter ?: return null
        val inputTensor = interp.getInputTensor(0)
        val outputTensor = interp.getOutputTensor(0)
        val inputType = inputTensor.dataType()
        val outputType = outputTensor.dataType()
        if (inputType !in setOf(DataType.FLOAT32, DataType.UINT8, DataType.INT8) ||
            outputType !in setOf(DataType.FLOAT32, DataType.UINT8, DataType.INT8)
        ) {
            Log.w(TAG, "Unsupported model tensors: input=$inputType output=$outputType")
            return null
        }

        val scaled = Bitmap.createScaledBitmap(roi, modelInputSize, modelInputSize, true)
        val pixels = IntArray(modelInputSize * modelInputSize)
        scaled.getPixels(pixels, 0, modelInputSize, 0, 0, modelInputSize, modelInputSize)

        val inputBuffer = ByteBuffer.allocateDirect(
            pixels.size * 3 * bytesPerElement(inputType)
        ).apply { order(ByteOrder.nativeOrder()) }
        val inputQuant = inputTensor.quantizationParams()
        for (pixel in pixels) {
            putModelValue(inputBuffer, Color.red(pixel) / 255f, inputType, inputQuant.scale, inputQuant.zeroPoint)
            putModelValue(inputBuffer, Color.green(pixel) / 255f, inputType, inputQuant.scale, inputQuant.zeroPoint)
            putModelValue(inputBuffer, Color.blue(pixel) / 255f, inputType, inputQuant.scale, inputQuant.zeroPoint)
        }
        inputBuffer.rewind()

        return try {
            val outputBuffer = ByteBuffer.allocateDirect(
                modelInputSize * modelInputSize * bytesPerElement(outputType)
            ).apply { order(ByteOrder.nativeOrder()) }
            interp.run(inputBuffer, outputBuffer)
            outputBuffer.rewind()

            val outputQuant = outputTensor.quantizationParams()
            FloatArray(modelInputSize * modelInputSize) {
                val raw = getModelValue(
                    outputBuffer, outputType, outputQuant.scale, outputQuant.zeroPoint
                )
                if (raw in 0f..1f) raw else (1f / (1f + exp(-raw)))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Segmenter inference failed: ${e.message}")
            null
        }
    }

    private fun bytesPerElement(type: DataType): Int = if (type == DataType.FLOAT32) 4 else 1

    private fun putModelValue(
        buffer: ByteBuffer,
        value: Float,
        type: DataType,
        scale: Float,
        zeroPoint: Int
    ) {
        when (type) {
            DataType.FLOAT32 -> buffer.putFloat(value)
            DataType.UINT8 -> {
                val quantized = if (scale > 0f) round(value / scale + zeroPoint).toInt() else 0
                buffer.put(quantized.coerceIn(0, 255).toByte())
            }
            DataType.INT8 -> {
                val quantized = if (scale > 0f) round(value / scale + zeroPoint).toInt() else 0
                buffer.put(quantized.coerceIn(-128, 127).toByte())
            }
            else -> error("Unsupported tensor type $type")
        }
    }

    private fun getModelValue(
        buffer: ByteBuffer,
        type: DataType,
        scale: Float,
        zeroPoint: Int
    ): Float = when (type) {
        DataType.FLOAT32 -> buffer.float
        DataType.UINT8 -> (((buffer.get().toInt() and 0xFF) - zeroPoint) * scale)
        DataType.INT8 -> ((buffer.get().toInt() - zeroPoint) * scale)
        else -> error("Unsupported tensor type $type")
    }

    // -------------------------------------------------------------------------
    // Step 5-6: Gaussian blur + Sobel gradient + IQR-robust edge refinement
    // -------------------------------------------------------------------------

    data class RefinedEdgesResult(
        val leftEdge: Int,
        val rightEdge: Int,
        val confidence: Int,
        val coveragePercent: Float = 0f,
        val widthSpreadPx: Float = 0f,
        val rejectionReason: String? = null
    )

    private fun refineEdges(
        img: Bitmap,
        roi: Rect,
        mask: FloatArray?,
        centerY: Int,
        expectedLeftPx: Int?,
        expectedRightPx: Int?
    ): RefinedEdgesResult {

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
        val totalBandRows = (bandRows.last - bandRows.first + 1).coerceAtLeast(1)

        val expectedLeftLocal = expectedLeftPx?.minus(roi.left)
        val expectedRightLocal = expectedRightPx?.minus(roi.left)
        val expectedCenterNormalized = if (expectedLeftLocal != null && expectedRightLocal != null) {
            ((expectedLeftLocal + expectedRightLocal) * 0.5f / roiW).coerceIn(0f, 1f)
        } else 0.5f
        val maskBand = mask?.let {
            TrunkMaskAnalyzer.analyzeBand(
                mask = it,
                width = modelInputSize,
                height = modelInputSize,
                centerYNormalized = ((centerY - roi.top).toFloat() / roiH).coerceIn(0f, 1f),
                halfBandNormalized = (DBH_BAND_HALF_HEIGHT.toFloat() / roiH).coerceIn(0.03f, 0.25f),
                expectedCenterNormalized = expectedCenterNormalized
            )
        }
        val maskLeftLocal = maskBand?.leftNormalized?.times(roiW)?.roundToInt()
        val maskRightLocal = maskBand?.rightNormalized?.times(roiW)?.roundToInt()
        val hsvEvidence = if (expectedLeftLocal != null && expectedRightLocal != null) {
            HsvTrunkRefiner.buildEvidence(
                roiPixels, roiW, roiH,
                expectedLeftLocal.coerceIn(0, roiW - 1),
                expectedRightLocal.coerceIn(1, roiW),
                (bandRows.first - roi.top).coerceAtLeast(0),
                (bandRows.last - roi.top + 1).coerceAtMost(roiH)
            )
        } else null
        hsvEvidence?.profile?.let {
            Log.d(TAG, "Adaptive trunk HSV: H=${it.hueDeg.toInt()} S=${String.format(Locale.US, "%.2f", it.saturation)} " +
                "V=${String.format(Locale.US, "%.2f", it.value)} reliability=${String.format(Locale.US, "%.2f", it.reliability)}")
        }
        if (maskBand == null && expectedLeftLocal != null && expectedRightLocal != null &&
            (hsvEvidence == null || hsvEvidence.profile.reliability < 0.42f)) {
            Log.w(TAG, "HSV trunk profile is not reliable enough for measurement")
            return RefinedEdgesResult(-1, -1, 0, 0f, 0f, "HSV trunk profile is not reliable enough for measurement")
        }
        val hsvBounds = hsvEvidence?.let {
            val proposalWidth = expectedRightLocal!! - expectedLeftLocal!!
            HsvTrunkRefiner.validateBounds(
                it.likelihood, roiW, roiH,
                (bandRows.first - roi.top).coerceAtLeast(0),
                (bandRows.last - roi.top + 1).coerceAtMost(roiH),
                ((expectedLeftLocal + expectedRightLocal) / 2).coerceIn(1, roiW - 2),
                (expectedLeftLocal - proposalWidth / 5).coerceAtLeast(1),
                (expectedRightLocal + proposalWidth / 5).coerceAtMost(roiW - 2)
            )
        }?.takeIf { bounds ->
            val proposalWidth = expectedRightLocal!! - expectedLeftLocal!!
            (bounds.right - bounds.left) in (proposalWidth * 0.45f).toInt()..(proposalWidth * 1.20f).toInt()
        }
        if (expectedLeftLocal != null && expectedRightLocal != null && hsvBounds == null) {
            Log.w(TAG, "HSV evidence does not confirm both trunk edges")
            return RefinedEdgesResult(-1, -1, 0, 0f, 0f, "HSV evidence does not confirm both trunk edges")
        }
        // Detector geometry anchors the search; HSV can correct it without being
        // allowed to jump to a similarly-coloured background object.
        val fusedLeftLocal = maskLeftLocal
            ?: hsvBounds?.left
            ?: expectedLeftLocal
        val fusedRightLocal = maskRightLocal
            ?: hsvBounds?.right
            ?: expectedRightLocal

        val leftEdges  = mutableListOf<Int>()
        val rightEdges = mutableListOf<Int>()
        val rowWidths  = mutableListOf<Float>()
        val validRows = mutableListOf<Int>()
        val expectedWidthPx = if (
            fusedLeftLocal != null && fusedRightLocal != null && fusedRightLocal > fusedLeftLocal
        ) (fusedRightLocal - fusedLeftLocal).toFloat() else null

        for (row in bandRows) {
            val roiRow = row - roi.top
            val (l, r) = findEdgesInRowSobel(
                sobelX = sobelX,
                roiW = roiW,
                roiRow = roiRow,
                mask = mask,
                hsvLikelihood = hsvEvidence?.likelihood,
                roi = roi,
                expectedLeftLocal = fusedLeftLocal,
                expectedRightLocal = fusedRightLocal
            )
            val width = (r - l).toFloat()
            val agreesWithProposal = expectedWidthPx == null ||
                width in (expectedWidthPx * 0.60f)..(expectedWidthPx * 1.40f)
            if (l >= 0 && r > l && agreesWithProposal) {
                leftEdges.add(l + roi.left)
                rightEdges.add(r + roi.left)
                rowWidths.add(width)
                validRows.add(roiRow)
            }
        }

        if (rowWidths.size < MIN_VALID_ROWS) {
            return RefinedEdgesResult(-1, -1, 0, 0f, 0f, "Too few valid measurement band rows ($MIN_VALID_ROWS required)")
        }

        // IQR outlier rejection — discard rows where width is outside Q1-1.5IQR … Q3+1.5IQR
        val sorted = rowWidths.sorted()
        val q1 = sorted[sorted.size / 4]
        val q3 = sorted[sorted.size * 3 / 4]
        val iqr = q3 - q1
        val lo = q1 - 1.5f * iqr
        val hi = q3 + 1.5f * iqr

        val filtered = rowWidths.indices
            .filter { rowWidths[it] in lo..hi }
        if (filtered.size < MIN_VALID_ROWS) {
            return RefinedEdgesResult(-1, -1, 0, 0f, 0f, "Outlier rejection left too few consistent rows")
        }

        val filtLeft  = filtered.map { leftEdges[it] }.sorted()
        val filtRight = filtered.map { rightEdges[it] }.sorted()
        val filtWidths = filtered.map { rowWidths[it] }.sorted()

        val medLeft   = filtLeft[filtLeft.size / 2]
        val medRight  = filtRight[filtRight.size / 2]
        val medWidth  = filtWidths[filtWidths.size / 2]

        val coveragePercent = (filtered.size.toFloat() / totalBandRows * 100f).coerceIn(0f, 100f)
        val widthSpreadPx = (hi - lo).coerceAtLeast(0f)

        // Confidence: row agreement + mask IoU
        val stdDev = filtWidths.map { (it - medWidth).pow(2) }.average().let { sqrt(it).toFloat() }
        val rowAgreement = (1f - (stdDev / medWidth).coerceIn(0f, 1f))
        val proposalAgreement = expectedWidthPx?.let {
            (1f - abs(medWidth - it) / it).coerceIn(0f, 1f)
        } ?: 0.5f
        val maskOrProposalConf = if (mask != null) {
            computeMaskIou(mask, roi, medLeft, medRight, centerY)
        } else {
            proposalAgreement
        }
        val hsvAgreement = hsvEvidence?.let { evidence ->
            val inside = filtered.map { index ->
                val row = validRows[index]
                val left = (leftEdges[index] - roi.left + 2).coerceIn(0, roiW - 1)
                val right = (rightEdges[index] - roi.left - 2).coerceIn(0, roiW - 1)
                (evidence.likelihood[row * roiW + left] + evidence.likelihood[row * roiW + right]) / 2f
            }.average().toFloat() * evidence.profile.reliability
            inside
        } ?: 0.5f
        val confidence = ((rowAgreement * 0.50f + maskOrProposalConf * 0.30f + hsvAgreement * 0.20f) * 100f)
            .toInt().coerceIn(0, 100)

        // Reject if width variation is excessive (split stem, fork, or wall leakage)
        if (medWidth > 0f && (stdDev / medWidth) > 0.22f) {
            return RefinedEdgesResult(-1, -1, 0, coveragePercent, widthSpreadPx,
                "Trunk width inconsistent across measurement band (possible fork, split or background leakage)")
        }

        // Reject if row coverage across band is poor
        if (coveragePercent < 20f) {
            return RefinedEdgesResult(-1, -1, 0, coveragePercent, widthSpreadPx,
                "Insufficient measurement band row coverage (${String.format(Locale.US, "%.0f", coveragePercent)}%) — re-aim centered")
        }

        if (confidence < 45) {
            return RefinedEdgesResult(-1, -1, confidence, coveragePercent, widthSpreadPx,
                "Trunk boundary confidence ($confidence%) below required metrology threshold")
        }

        return RefinedEdgesResult(
            leftEdge = medLeft,
            rightEdge = medRight,
            confidence = confidence,
            coveragePercent = coveragePercent,
            widthSpreadPx = widthSpreadPx,
            rejectionReason = null
        )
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
        hsvLikelihood: FloatArray?,
        roi: Rect,
        expectedLeftLocal: Int?,
        expectedRightLocal: Int?
    ): Pair<Int, Int> {
        val rowOffset = roiRow * roiW

        // Get mask-guided search bounds (in ROI-local columns)
        val rawMaskBounds = if (mask != null) {
            maskBoundsForRowLocal(mask, roi, roiRow, expectedLeftLocal, expectedRightLocal)
        } else null
        val maskMargin = rawMaskBounds?.let { maxOf(2, ((it.second - it.first) * 0.08f).roundToInt()) } ?: 0
        val maskL = rawMaskBounds?.first?.minus(maskMargin)?.coerceAtLeast(0) ?: 0
        val maskR = rawMaskBounds?.second?.plus(maskMargin)?.coerceAtMost(roiW - 1) ?: (roiW - 1)

        val half = roiW / 2
        val expectedWidth = if (
            expectedLeftLocal != null && expectedRightLocal != null && expectedRightLocal > expectedLeftLocal
        ) expectedRightLocal - expectedLeftLocal else null
        val searchRadius = expectedWidth?.let {
            (it * if (mask != null) 0.10f else 0.22f).roundToInt().coerceAtLeast(if (mask != null) 4 else 8)
        }

        // Search near the detector/mask boundaries rather than selecting bark
        // texture or a background edge anywhere in the half-frame.
        var leftEdge = -1; var maxG = SOBEL_EDGE_THRESHOLD
        val lFrom = if (expectedLeftLocal != null && searchRadius != null) {
            maxOf(maskL, expectedLeftLocal - searchRadius, 1)
        } else maskL.coerceAtLeast(1)
        val lTo = if (expectedLeftLocal != null && searchRadius != null) {
            minOf(maskR, expectedLeftLocal + searchRadius, roiW - 2)
        } else minOf(maskR, half)
        for (x in lFrom until lTo) {
            val g = sobelX[rowOffset + x]
            val score = edgeScore(g, hsvLikelihood, rowOffset, x, roiW, insideOnRight = true)
            if (score > maxG) { maxG = score; leftEdge = x }
        }

        // Right edge: strongest Sobel gradient in right half of search range
        var rightEdge = -1; maxG = SOBEL_EDGE_THRESHOLD
        val rFrom = if (expectedRightLocal != null && searchRadius != null) {
            maxOf(maskL, expectedRightLocal - searchRadius, 1)
        } else maxOf(maskL, half)
        val rTo = if (expectedRightLocal != null && searchRadius != null) {
            minOf(maskR, expectedRightLocal + searchRadius, roiW - 2)
        } else maskR.coerceAtMost(roiW - 2)
        for (x in rTo downTo rFrom) {
            val g = sobelX[rowOffset + x]
            val score = edgeScore(g, hsvLikelihood, rowOffset, x, roiW, insideOnRight = false)
            if (score > maxG) { maxG = score; rightEdge = x }
        }

        if (leftEdge < 0 && rawMaskBounds != null) leftEdge = rawMaskBounds.first
        if (rightEdge < 0 && rawMaskBounds != null) rightEdge = rawMaskBounds.second
        return Pair(leftEdge, rightEdge)
    }

    private fun edgeScore(
        gradient: Float,
        hsvLikelihood: FloatArray?,
        rowOffset: Int,
        x: Int,
        width: Int,
        insideOnRight: Boolean
    ): Float {
        if (hsvLikelihood == null || gradient < SOBEL_EDGE_THRESHOLD) return gradient
        val insideX = (x + if (insideOnRight) 2 else -2).coerceIn(0, width - 1)
        val outsideX = (x + if (insideOnRight) -2 else 2).coerceIn(0, width - 1)
        val inside = hsvLikelihood[rowOffset + insideX]
        val outside = hsvLikelihood[rowOffset + outsideX]
        val transition = (inside - outside).coerceIn(-0.5f, 0.8f)
        return gradient * (0.72f + 0.28f * inside) + transition * SOBEL_EDGE_THRESHOLD
    }

    // Convert mask column indices to ROI-local column range
    private fun maskBoundsForRowLocal(
        mask: FloatArray,
        roi: Rect,
        roiRow: Int,
        expectedLeftLocal: Int?,
        expectedRightLocal: Int?
    ): Pair<Int, Int>? {
        val maskRow = (roiRow.toFloat() / roi.height() * modelInputSize).toInt()
            .coerceIn(0, modelInputSize - 1)
        val expectedCenter = if (expectedLeftLocal != null && expectedRightLocal != null) {
            ((expectedLeftLocal + expectedRightLocal) * 0.5f / roi.width()).coerceIn(0f, 1f)
        } else 0.5f
        val bounds = TrunkMaskAnalyzer.rowBounds(
            mask, modelInputSize, modelInputSize, maskRow, expectedCenter
        ) ?: return null
        val left = (bounds.left / modelInputSize * roi.width()).roundToInt().coerceIn(0, roi.width() - 2)
        val right = (bounds.right / modelInputSize * roi.width()).roundToInt().coerceIn(left + 1, roi.width() - 1)
        return Pair(left, right)
    }

    private fun computeMaskIou(mask: FloatArray, roi: Rect, leftPx: Int, rightPx: Int, centerY: Int): Float {
        val maskRow = ((centerY - roi.top).toFloat() / roi.height() * modelInputSize).toInt()
            .coerceIn(0, modelInputSize - 1)
        val slice = mask.slice(maskRow * modelInputSize until (maskRow + 1) * modelInputSize)
        val maskL = slice.indexOfFirst { it > 0.5f }
        val maskR = slice.indexOfLast  { it > 0.5f }
        if (maskL < 0 || maskR < maskL) return 0.55f

        val predL = roi.left + (maskL.toFloat() / modelInputSize * roi.width()).toInt()
        val predR = roi.left + (maskR.toFloat() / modelInputSize * roi.width()).toInt()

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
        return DbhGeometry.cylinderDiameterCm(rangeM, trunkWidthPx, fx)
    }

    private fun synthesizeTrunkMask(
        roi: Rect,
        leftPx: Int,
        rightPx: Int
    ): FloatArray {
        val mask = FloatArray(modelInputSize * modelInputSize)
        val leftNorm = ((leftPx - roi.left).toFloat() / roi.width().coerceAtLeast(1)).coerceIn(0f, 1f)
        val rightNorm = ((rightPx - roi.left).toFloat() / roi.width().coerceAtLeast(1)).coerceIn(0f, 1f)
        val lIdx = (leftNorm * modelInputSize).toInt()
        val rIdx = (rightNorm * modelInputSize).toInt()
        val span = (rIdx - lIdx).coerceAtLeast(1)
        for (y in 0 until modelInputSize) {
            val yOffset = y * modelInputSize
            for (x in 0 until modelInputSize) {
                if (x in lIdx..rIdx) {
                    val distToEdge = minOf(x - lIdx, rIdx - x)
                    val edgeFactor = (distToEdge.toFloat() / (span * 0.1f)).coerceIn(0.3f, 1f)
                    mask[yOffset + x] = 0.90f * edgeFactor
                } else {
                    mask[yOffset + x] = 0.05f
                }
            }
        }
        return mask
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
    /**
     * Draws rich visual overlay on the undistorted bitmap:
     *   - Translucent neon green/cyan mask (#4000FF66) over the detected trunk region
     *   - Measurement band dual horizontal marker lines
     *   - Green vertical calipers at left/right edges
     *   - Amber/gold horizontal span bar with alignment arrows
     *   - White crosshair dot at boresight
     *   - Top-Left HUD (Heads-Up Display) with DBH, Distance, Tilt, Confidence
     */
    private fun annotateEvidence(
        src: Bitmap,
        leftPx: Int,
        rightPx: Int,
        centerY: Int,
        roi: Rect,
        mask: FloatArray?,
        dbhCm: Float,
        rangeM: Float,
        pitchDeg: Float,
        rollDeg: Float,
        confidence: Int,
        isSensorDistance: Boolean
    ): Bitmap {
        val annotated = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas    = Canvas(annotated)
        val scale     = (src.width / 1080f).coerceIn(0.8f, 2.5f)

        // 1. Trunk Mask Overlay
        if (mask != null) {
            val maskBmp = Bitmap.createBitmap(modelInputSize, modelInputSize, Bitmap.Config.ARGB_8888)
            val maskPixels = IntArray(modelInputSize * modelInputSize)
            val tintColor = Color.argb(90, 0, 255, 102) // #5A00FF66 Neon translucent
            for (i in mask.indices) {
                if (mask[i] > 0.45f) {
                    maskPixels[i] = tintColor
                }
            }
            maskBmp.setPixels(maskPixels, 0, modelInputSize, 0, 0, modelInputSize, modelInputSize)
            canvas.drawBitmap(maskBmp, null, roi, null)
            maskBmp.recycle()
        } else {
            val paintTrunkFallback = Paint().apply {
                color = Color.argb(80, 0, 255, 102)
                style = Paint.Style.FILL
            }
            canvas.drawRect(leftPx.toFloat(), roi.top.toFloat(), rightPx.toFloat(), roi.bottom.toFloat(), paintTrunkFallback)
        }

        // 2. Measurement band region
        val bandTop    = (centerY - DBH_BAND_HALF_HEIGHT).coerceAtLeast(0)
        val bandBottom = (centerY + DBH_BAND_HALF_HEIGHT).coerceAtMost(src.height - 1)

        val paintCyanTranslucent = Paint().apply {
            color       = Color.argb(60, 0, 201, 167)    // ForestTeal translucent band fill
            style       = Paint.Style.FILL
            isAntiAlias = true
        }
        canvas.drawRect(leftPx.toFloat(), bandTop.toFloat(), rightPx.toFloat(), bandBottom.toFloat(), paintCyanTranslucent)

        val paintBandBoundary = Paint().apply {
            color       = Color.argb(180, 0, 201, 167)   // ForestTeal dual horizontal markers
            strokeWidth = 3f * scale
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        val extendX = 35f * scale
        canvas.drawLine(leftPx - extendX, bandTop.toFloat(), rightPx + extendX, bandTop.toFloat(), paintBandBoundary)
        canvas.drawLine(leftPx - extendX, bandBottom.toFloat(), rightPx + extendX, bandBottom.toFloat(), paintBandBoundary)

        // 3. Left and Right edge vertical calipers
        val paintGreen = Paint().apply {
            color       = Color.argb(240, 57, 224, 121)  // SensorGreen
            strokeWidth = 5f * scale
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        val calipExtend = 20f * scale
        canvas.drawLine(leftPx.toFloat(), (bandTop - calipExtend).coerceAtLeast(0f), leftPx.toFloat(), (bandBottom + calipExtend).coerceAtMost(src.height.toFloat()), paintGreen)
        canvas.drawLine(rightPx.toFloat(), (bandTop - calipExtend).coerceAtLeast(0f), rightPx.toFloat(), (bandBottom + calipExtend).coerceAtMost(src.height.toFloat()), paintGreen)

        // 4. Horizontal span bar at center
        val paintAmber = Paint().apply {
            color       = Color.argb(230, 255, 184, 48)   // SensorAmber
            strokeWidth = 4f * scale
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        canvas.drawLine(leftPx.toFloat(), centerY.toFloat(), rightPx.toFloat(), centerY.toFloat(), paintAmber)

        // Arrow ticks at edges
        val tick = 35f * scale
        canvas.drawLine(leftPx.toFloat(), centerY.toFloat(), leftPx + tick, centerY.toFloat() - tick * 0.35f, paintGreen)
        canvas.drawLine(leftPx.toFloat(), centerY.toFloat(), leftPx + tick, centerY.toFloat() + tick * 0.35f, paintGreen)
        canvas.drawLine(rightPx.toFloat(), centerY.toFloat(), rightPx - tick, centerY.toFloat() - tick * 0.35f, paintGreen)
        canvas.drawLine(rightPx.toFloat(), centerY.toFloat(), rightPx - tick, centerY.toFloat() + tick * 0.35f, paintGreen)

        // 5. Boresight crosshair dot
        val cx = ((leftPx + rightPx) / 2).toFloat()
        val paintWhite = Paint().apply {
            color       = Color.WHITE
            strokeWidth = 3f * scale
            isAntiAlias = true
        }
        canvas.drawCircle(cx, centerY.toFloat(), 10f * scale, paintWhite)
        canvas.drawLine(cx - 18f * scale, centerY.toFloat(), cx + 18f * scale, centerY.toFloat(), paintAmber)
        canvas.drawLine(cx, centerY.toFloat() - 18f * scale, cx, centerY.toFloat() + 18f * scale, paintAmber)

        // 6. Top-Left HUD Card Overlay
        val hudLeft   = 24f * scale
        val hudTop    = 24f * scale
        val hudWidth  = 340f * scale
        val hudHeight = 180f * scale
        val cornerRad = 14f * scale

        val hudBg = Paint().apply {
            color       = Color.argb(215, 16, 26, 22)
            style       = Paint.Style.FILL
            isAntiAlias = true
        }
        val hudBorder = Paint().apply {
            color       = Color.argb(190, 57, 224, 121)
            strokeWidth = 2.5f * scale
            style       = Paint.Style.STROKE
            isAntiAlias = true
        }
        val hudRect = RectF(hudLeft, hudTop, hudLeft + hudWidth, hudTop + hudHeight)
        canvas.drawRoundRect(hudRect, cornerRad, cornerRad, hudBg)
        canvas.drawRoundRect(hudRect, cornerRad, cornerRad, hudBorder)

        val textDbh = Paint().apply {
            color       = Color.argb(255, 57, 224, 121)
            textSize    = 28f * scale
            typeface    = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val textDist = Paint().apply {
            color       = Color.WHITE
            textSize    = 19f * scale
            typeface    = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            isAntiAlias = true
        }
        val textMeta = Paint().apply {
            color       = Color.argb(220, 200, 220, 210)
            textSize    = 17f * scale
            typeface    = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            isAntiAlias = true
        }

        val padX = hudLeft + 18f * scale
        canvas.drawText("DBH: %.1f cm".format(Locale.US, dbhCm), padX, hudTop + 42f * scale, textDbh)
        val sensorLabel = if (isSensorDistance) "(LiDAR)" else "(Optics)"
        canvas.drawText("Distance: %.2f m %s".format(Locale.US, rangeM, sensorLabel), padX, hudTop + 82f * scale, textDist)
        canvas.drawText("Tilt: P:%.1f°  R:%.1f°".format(Locale.US, pitchDeg, rollDeg), padX, hudTop + 120f * scale, textMeta)
        canvas.drawText("Confidence: %d%%".format(Locale.US, confidence), padX, hudTop + 155f * scale, textMeta)

        return annotated
    }

    private fun saveRawMaskJpeg(
        mask: FloatArray?,
        roi: Rect,
        imgW: Int,
        imgH: Int,
        leftPx: Int,
        rightPx: Int,
        measurementId: String
    ): String {
        val maskBmp = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(maskBmp)
        canvas.drawColor(Color.BLACK)

        if (mask != null) {
            val roiMaskBmp = Bitmap.createBitmap(modelInputSize, modelInputSize, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(modelInputSize * modelInputSize)
            val white = Color.WHITE
            for (i in mask.indices) {
                if (mask[i] > 0.45f) {
                    pixels[i] = white
                }
            }
            roiMaskBmp.setPixels(pixels, 0, modelInputSize, 0, 0, modelInputSize, modelInputSize)
            canvas.drawBitmap(roiMaskBmp, null, roi, null)
            roiMaskBmp.recycle()
        } else {
            val paintWhite = Paint().apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRect(leftPx.toFloat(), roi.top.toFloat(), rightPx.toFloat(), roi.bottom.toFloat(), paintWhite)
        }

        val dir = File(context.filesDir, "evidence").also { it.mkdirs() }
        val file = File(dir, "${measurementId}_mask.jpg")
        FileOutputStream(file).use { maskBmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }

        // Also save mask directly into phone's public Treepod_Capture folder
        TreepodStorageManager.saveCapturedBitmap(context, maskBmp, measurementId, "trunk_mask", 90)

        maskBmp.recycle()
        return file.absolutePath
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

        // Also save annotated DBH result directly into phone's public Treepod_Capture folder
        TreepodStorageManager.saveCapturedBitmap(context, bitmap, measurementId, "dbh_annotated", 92)

        return file.absolutePath
    }
}
