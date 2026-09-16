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
import kotlin.math.*

private const val TAG = "DbhProcessor"
private const val MODEL_ASSET = "dbh_segmenter.tflite"
private const val MODEL_INPUT_SIZE = 256
private const val DBH_BAND_HALF_HEIGHT = 30
private const val SOBEL_EDGE_THRESHOLD = 25f  // Sobel gradient threshold (was 20 flat diff)

/**
 * Measures a fixed, operator-confirmed breast-height band in a calibrated image.
 * An optional segmenter and adaptive HSV guide full-resolution Sobel edges.
 * [DbhBandEstimator] rejects sparse, unstable, leaning and tapering boundaries.
 * Geometry uses actual edge rays; uncertainty propagates observed width spread
 * and explicitly supplied range/optics assumptions, not detector confidence.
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
        rangeStdM: Float,
        measurementRowNormalized: Float = 0.5f,
        heightConfirmed: Boolean = false,
        focalRelativeStd: Float = 0.02f
    ): MeasurementResult = withContext(Dispatchers.Default) {

        val startMs = System.currentTimeMillis()
        val temporaryBitmaps = mutableListOf<Bitmap>()

        try {
            if (!heightConfirmed) return@withContext MeasurementResult.Error(
                "Confirm the measurement line is at the marked breast height before capturing"
            )
            if (!rangeM.isFinite() || rangeM !in 0.5f..30f ||
                !rangeStdM.isFinite() || rangeStdM <= 0f || rangeStdM > rangeM * 0.10f) {
                return@withContext MeasurementResult.Error("Provide a valid lens-to-bark distance and its uncertainty")
            }
            if (!measurementRowNormalized.isFinite() || measurementRowNormalized !in 0.1f..0.9f ||
                !focalRelativeStd.isFinite() || focalRelativeStd <= 0f) {
                return@withContext MeasurementResult.Error("Invalid measurement band or camera calibration")
            }
            // Step 1 — Decode JPEG
            val rawBitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return@withContext MeasurementResult.Error("Failed to decode JPEG")
            temporaryBitmaps.add(rawBitmap)
            if (calibration.imageWidthPx <= 0 || calibration.imageHeightPx <= 0 ||
                abs(rawBitmap.width.toFloat() / rawBitmap.height -
                    calibration.imageWidthPx.toFloat() / calibration.imageHeightPx) > 0.002f) {
                return@withContext MeasurementResult.Error("Image crop does not match its camera calibration")
            }

            // Step 2 — Full Brown-Conrady undistortion (k1, k2, p1, p2)
            val captureCalibration = scaleCalibration(calibration, rawBitmap.width, rawBitmap.height)
            if (!captureCalibration.fx.isFinite() || !captureCalibration.fy.isFinite() ||
                captureCalibration.fx <= 0f || captureCalibration.fy <= 0f ||
                !captureCalibration.cx.isFinite() || !captureCalibration.cy.isFinite()) {
                return@withContext MeasurementResult.Error("Camera calibration is invalid")
            }
            val undistorted = undistortFull(rawBitmap, captureCalibration)
            if (undistorted !== rawBitmap) temporaryBitmaps.add(undistorted)

            // Step 3 — Use the detected phone-camera trunk when available; otherwise
            // retain the calibrated TreePod boresight workflow.
            val boresightX = trunkHintNormalized?.centerX()?.times(undistorted.width)?.toInt()
                ?: captureCalibration.laserBoresightX.toInt()
            val boresightY = (measurementRowNormalized * undistorted.height).roundToInt()
            val safeBoresightX = boresightX.coerceIn(0, undistorted.width - 1)
            val safeBoresightY = boresightY.coerceIn(0, undistorted.height - 1)
            val roiRect = trunkHintNormalized?.let {
                computeDetectedTrunkRoi(it, safeBoresightY, undistorted.width, undistorted.height)
            } ?: computeRoi(safeBoresightX, safeBoresightY, undistorted.width, undistorted.height)
            val roi = Bitmap.createBitmap(undistorted, roiRect.left, roiRect.top, roiRect.width(), roiRect.height())
            if (roi !== undistorted) temporaryBitmaps.add(roi)

            // Step 4 — AI segmenter (with fallback)
            val hasModel = ensureModelLoaded()
            val maskResult = if (yolo11Segmenter != null) {
                // Preserve full-frame context, as in live acquisition.
                yolo11Segmenter!!.segmentDetailed(undistorted, measurementRowNormalized = measurementRowNormalized)?.mask?.let { full ->
                    FloatArray(modelInputSize * modelInputSize) { index ->
                        val x = roiRect.left + ((index % modelInputSize + 0.5f) / modelInputSize) * roiRect.width()
                        val y = roiRect.top + ((index / modelInputSize + 0.5f) / modelInputSize) * roiRect.height()
                        val mx = (x / undistorted.width * modelInputSize).toInt().coerceIn(0, modelInputSize - 1)
                        val my = (y / undistorted.height * modelInputSize).toInt().coerceIn(0, modelInputSize - 1)
                        full[my * modelInputSize + mx]
                    }
                }
            } else if (hasModel) runSegmenter(roi,
                (safeBoresightY - roiRect.top).toFloat() / roiRect.height()) else null
            if (hasModel && maskResult == null) return@withContext MeasurementResult.Error(
                "Trained model could not confirm this capture. Show one clear trunk and retake"
            )
            val modelFallbackFlag = if (maskResult == null) 0x10 else 0

            // Step 5-6 — bounded Sobel search and robust band evidence
            val expectedLeftPx = trunkHintNormalized?.left?.times(undistorted.width)?.toInt()
            val expectedRightPx = trunkHintNormalized?.right?.times(undistorted.width)?.toInt()
            val edges = refineEdges(
                undistorted,
                roiRect,
                maskResult,
                safeBoresightY,
                expectedLeftPx,
                expectedRightPx
            ) ?: return@withContext MeasurementResult.Error(
                "Trunk edges are not consistent across the height mark. Hold level, show both edges and retake"
            )
            val leftEdge = edges.left.roundToInt()
            val rightEdge = edges.right.roundToInt()
            val confidence = (edges.coverage * 100f).toInt()
            val midpointAngle = (atan((edges.left - captureCalibration.cx) / captureCalibration.fx) +
                atan((edges.right - captureCalibration.cx) / captureCalibration.fx)) / 2f
            if (abs(midpointAngle) > Math.toRadians(5.0).toFloat() || leftEdge < 4 || rightEdge >= undistorted.width - 4) {
                return@withContext MeasurementResult.Error("Centre the trunk and show both bark edges before measuring")
            }

            // Step 7 — Cylinder-corrected DBH formula
            val estimate = DbhGeometry.estimateFromEdges(
                rangeM = rangeM,
                leftPx = edges.left,
                rightPx = edges.right,
                focalLengthPx = captureCalibration.fx,
                principalPointPx = captureCalibration.cx,
                rangeStdM = rangeStdM,
                widthStdPx = edges.widthStdPx,
                focalStdPx = captureCalibration.fx * focalRelativeStd
            )
            val dbhCm = estimate.diameterCm
            if (!dbhCm.isFinite() || dbhCm !in 1f..500f) {
                return@withContext MeasurementResult.Error(
                    "DBH geometry is outside the measurable range — verify distance and camera calibration"
                )
            }

            // Step 8 — Annotate evidence JPEG and save
            val evidenceNotes = listOf(
                "DBH %.1f cm | marked breast height confirmed".format(java.util.Locale.US, dbhCm),
                "Propagated estimate +/- %.1f cm; field accuracy unverified".format(java.util.Locale.US, estimate.uncertaintyCm),
                "Assumed range std %.3f m | optics %.1f%% | rows %d/%d".format(java.util.Locale.US,
                    rangeStdM, focalRelativeStd * 100f, edges.validRows, edges.sampledRows)
            )
            val annotated = annotateEvidence(undistorted, leftEdge, rightEdge, safeBoresightY, evidenceNotes)
            temporaryBitmaps.add(annotated)
            val evidencePath = saveEvidenceJpeg(annotated, measurementId)

            val durationMs = System.currentTimeMillis() - startMs
            Log.i(TAG, "DBH processed in ${durationMs}ms — DBH=${String.format("%.1f", dbhCm)}cm conf=${confidence}%")

            MeasurementResult.Dbh(
                dbhCm            = dbhCm,
                rangeM           = rangeM,
                confidencePercent = confidence,
                uncertaintyCm    = estimate.uncertaintyCm,
                leftEdgePx       = leftEdge,
                rightEdgePx      = rightEdge,
                trunkRowPx       = safeBoresightY,
                processedJpegPath = evidencePath,
                validEdgeRows = edges.validRows,
                sampledEdgeRows = edges.sampledRows,
                widthSpreadPx = edges.widthStdPx,
                assumedRangeStdM = rangeStdM,
                assumedFocalRelativeStd = focalRelativeStd,
                measurementHeightConfirmed = heightConfirmed,
                qualityFlags     = buildQualityFlags(confidence, leftEdge, rightEdge, undistorted.width) or
                    additionalQualityFlags or modelFallbackFlag or
                    (if (estimate.uncertaintyCm > max(1.0f, dbhCm * 0.05f)) 0x20 else 0)
            )

        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "DBH processing error", e)
            MeasurementResult.Error("Processing error: ${e.message}")
        } finally {
            temporaryBitmaps.forEach { if (!it.isRecycled) it.recycle() }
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
                val srcX = (xn * radial + dx) * cal.fx + cal.cx
                val srcY = (yn * radial + dy) * cal.fy + cal.cy
                if (srcX >= 0f && srcX <= w - 1f && srcY >= 0f && srcY <= h - 1f) {
                    val x0 = floor(srcX).toInt()
                    val y0 = floor(srcY).toInt()
                    val x1 = (x0 + 1).coerceAtMost(w - 1)
                    val y1 = (y0 + 1).coerceAtMost(h - 1)
                    val tx = srcX - x0
                    val ty = srcY - y0
                    fun channel(shift: Int): Int {
                        val a = ((pixels[y0 * w + x0] shr shift) and 255) * (1f - tx) +
                            ((pixels[y0 * w + x1] shr shift) and 255) * tx
                        val b = ((pixels[y1 * w + x0] shr shift) and 255) * (1f - tx) +
                            ((pixels[y1 * w + x1] shr shift) and 255) * tx
                        return (a * (1f - ty) + b * ty).roundToInt().coerceIn(0, 255)
                    }
                    out[y * w + x] = Color.rgb(channel(16), channel(8), channel(0))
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
            interpreter?.close()
            interpreter = null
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
    private fun runSegmenter(roi: Bitmap, measurementRowNormalized: Float): FloatArray? {
        yolo11Segmenter?.let {
            return it.segmentDetailed(roi, measurementRowNormalized = measurementRowNormalized)?.mask
        }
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
        if (scaled !== roi) scaled.recycle()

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

    private fun refineEdges(
        img: Bitmap,
        roi: Rect,
        mask: FloatArray?,
        centerY: Int,
        expectedLeftPx: Int?,
        expectedRightPx: Int?
    ): DbhBandEstimator.Evidence? {
        val roiW = roi.width()
        val roiH = roi.height()
        val roiPixels = IntArray(roiW * roiH)
        img.getPixels(roiPixels, 0, roiW, roi.left, roi.top, roiW, roiH)
        val luma = FloatArray(roiW * roiH) { i ->
            val c = roiPixels[i]
            0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)
        }
        val sobelX = sobelGradientX(gaussianBlur5(luma, roiW, roiH), roiW, roiH)
        val bandTop = (centerY - DBH_BAND_HALF_HEIGHT).coerceAtLeast(roi.top + 3)
        val bandBottom = (centerY + DBH_BAND_HALF_HEIGHT).coerceAtMost(roi.bottom - 4)
        val expectedLeftLocal = expectedLeftPx?.minus(roi.left)
        val expectedRightLocal = expectedRightPx?.minus(roi.left)
        val expectedWidth = if (expectedLeftLocal != null && expectedRightLocal != null) {
            (expectedRightLocal - expectedLeftLocal).toFloat().takeIf { it > 0f }
        } else null
        val hsvEvidence = if (expectedLeftLocal != null && expectedRightLocal != null) {
            HsvTrunkRefiner.buildEvidence(
                roiPixels, roiW, roiH,
                expectedLeftLocal.coerceIn(0, roiW - 1),
                expectedRightLocal.coerceIn(1, roiW),
                bandTop - roi.top, bandBottom - roi.top + 1
            )
        } else null
        // Colour supports the edge search. It never supplies a width when edge
        // evidence is missing, and grey/lichen-covered bark need not be brown.
        val usableHsvEvidence = hsvEvidence?.takeIf { it.profile.reliability >= 0.20f }
        val rows = mutableListOf<DbhBandEstimator.Row>()
        for (row in bandTop..bandBottom) {
            val (left, right) = findEdgesInRowSobel(
                sobelX, roiW, row - roi.top, mask, usableHsvEvidence?.likelihood,
                roi, expectedLeftLocal, expectedRightLocal
            )
            if (left < 2 || right >= roiW - 2 || right <= left) continue
            val width = right - left
            if (expectedWidth != null && abs(width - expectedWidth) > expectedWidth * 0.15f) continue
            rows.add(DbhBandEstimator.Row(row, (left + roi.left).toFloat(), (right + roi.left).toFloat()))
        }
        return DbhBandEstimator.estimate(rows, bandTop, bandBottom, centerY)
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
        val (maskL, maskR) = if (mask != null) {
            maskBoundsForRowLocal(mask, roi, roiRow)
        } else Pair(0, roiW - 1)

        if (mask != null && maskL < 0) return Pair(-1, -1)
        val half = roiW / 2
        val expectedWidth = if (
            expectedLeftLocal != null && expectedRightLocal != null && expectedRightLocal > expectedLeftLocal
        ) expectedRightLocal - expectedLeftLocal else null
        val searchRadius = expectedWidth?.let { (it * 0.12f).toInt().coerceAtLeast(6) }

        // Search near the detector/mask boundaries rather than selecting bark
        // texture or a background edge anywhere in the half-frame.
        var leftEdge = -1; var bestScore = Float.NEGATIVE_INFINITY
        val lFrom = if (expectedLeftLocal != null && searchRadius != null) {
            maxOf(maskL, expectedLeftLocal - searchRadius, 1)
        } else maskL.coerceAtLeast(1)
        val lTo = if (expectedLeftLocal != null && searchRadius != null) {
            minOf(maskR, expectedLeftLocal + searchRadius, roiW - 2)
        } else minOf(maskR, half)
        for (x in lFrom until lTo) {
            val g = sobelX[rowOffset + x]
            if (g < SOBEL_EDGE_THRESHOLD) continue
            val proximity = expectedLeftLocal?.let {
                1f - (abs(x - it).toFloat() / searchRadius!!.coerceAtLeast(1)).coerceIn(0f, 1f)
            } ?: 0.5f
            val score = edgeScore(g, hsvLikelihood, rowOffset, x, roiW, insideOnRight = true) *
                (0.78f + 0.22f * proximity)
            if (score > bestScore) { bestScore = score; leftEdge = x }
        }

        // Right edge: strongest Sobel gradient in right half of search range
        var rightEdge = -1; bestScore = Float.NEGATIVE_INFINITY
        val rFrom = if (expectedRightLocal != null && searchRadius != null) {
            maxOf(maskL, expectedRightLocal - searchRadius, 1)
        } else maxOf(maskL, half)
        val rTo = if (expectedRightLocal != null && searchRadius != null) {
            minOf(maskR, expectedRightLocal + searchRadius, roiW - 2)
        } else maskR.coerceAtMost(roiW - 2)
        for (x in rTo downTo rFrom) {
            val g = sobelX[rowOffset + x]
            if (g < SOBEL_EDGE_THRESHOLD) continue
            val proximity = expectedRightLocal?.let {
                1f - (abs(x - it).toFloat() / searchRadius!!.coerceAtLeast(1)).coerceIn(0f, 1f)
            } ?: 0.5f
            val score = edgeScore(g, hsvLikelihood, rowOffset, x, roiW, insideOnRight = false) *
                (0.78f + 0.22f * proximity)
            if (score > bestScore) { bestScore = score; rightEdge = x }
        }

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
    private fun maskBoundsForRowLocal(mask: FloatArray, roi: Rect, roiRow: Int): Pair<Int, Int> {
        val maskRow = (roiRow.toFloat() / roi.height() * modelInputSize).toInt()
            .coerceIn(0, modelInputSize - 1)
        var first = -1; var last = -1
        for (col in 0 until modelInputSize) {
            if (mask[maskRow * modelInputSize + col] > 0.5f) {
                if (first < 0) first = col; last = col
            }
        }
        if (first < 0) return Pair(-1, -1)
        val margin = (roi.width() * 0.1f).toInt()
        val left  = (first.toFloat() / modelInputSize * roi.width()).toInt()
            .minus(margin).coerceAtLeast(0)
        val right = (last.toFloat()  / modelInputSize * roi.width()).toInt()
            .plus(margin).coerceAtMost(roi.width() - 1)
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
        notes: List<String>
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

        val textSize = (src.width / 52f).coerceAtLeast(12f)
        val padding = textSize * 0.6f
        val lineHeight = textSize * 1.5f
        val panel = Paint().apply { color = Color.argb(210, 10, 18, 14) }
        canvas.drawRect(0f, 0f, src.width.toFloat(), padding * 2 + lineHeight * notes.size, panel)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; this.textSize = textSize }
        notes.forEachIndexed { i, text ->
            canvas.drawText(text, padding, padding + lineHeight * (i + 1), textPaint)
        }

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
