package com.treesurvey.app.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

private const val YOLO_TAG = "Yolo11SegModel"
const val YOLO11_SEG_ASSET = "yolo11s_trunk_seg.tflite"

/**
 * Post-processor for a custom, one-class Ultralytics YOLO11s-seg LiteRT model.
 * It selects the strongest centred trunk instance and reconstructs its mask
 * from the detection coefficients and prototype tensor.
 */
class Yolo11SegModel private constructor(private val interpreter: Interpreter) {
    private val inputTensor = interpreter.getInputTensor(0)
    private val inputShape = inputTensor.shape()
    private val inputNchw = inputShape.size == 4 && inputShape[1] == 3
    val inputSize: Int = if (inputNchw) inputShape[2] else inputShape[1]

    init {
        require(inputShape.size == 4 && inputShape[0] == 1)
        require(
            (inputNchw && inputShape[2] == inputShape[3]) ||
                (!inputNchw && inputShape[1] == inputShape[2] && inputShape[3] == 3)
        ) { "Expected YOLO input [1,3,N,N] or [1,N,N,3], got ${inputShape.contentToString()}" }
        require(interpreter.outputTensorCount >= 2) {
            "YOLO11 segmentation requires detection and mask-prototype outputs"
        }
    }

    data class Segmentation(val mask: FloatArray, val confidence: Float)

    fun segment(bitmap: Bitmap, confidenceThreshold: Float = 0.35f): FloatArray? =
        segmentDetailed(bitmap, confidenceThreshold)?.mask

    @Synchronized
    fun segmentDetailed(
        bitmap: Bitmap,
        confidenceThreshold: Float = 0.35f,
        measurementRowNormalized: Float = 0.5f
    ): Segmentation? {
        val letterbox = ModelLetterbox(bitmap.width, bitmap.height, inputSize)
        val input = createInput(bitmap, letterbox)
        val outputBuffers = mutableMapOf<Int, Any>()
        val decoded = mutableMapOf<Int, FloatArray>()

        for (index in 0 until interpreter.outputTensorCount) {
            val tensor = interpreter.getOutputTensor(index)
            val type = tensor.dataType()
            if (type !in setOf(DataType.FLOAT32, DataType.UINT8, DataType.INT8)) return null
            outputBuffers[index] = ByteBuffer.allocateDirect(
                tensor.numElements() * bytesPerElement(type)
            ).apply { order(ByteOrder.nativeOrder()) }
        }

        return try {
            interpreter.runForMultipleInputsOutputs(arrayOf(input), outputBuffers)
            for (index in outputBuffers.keys) {
                val tensor = interpreter.getOutputTensor(index)
                decoded[index] = decodeTensor(outputBuffers[index] as ByteBuffer, tensor.dataType(),
                    tensor.quantizationParams().scale, tensor.quantizationParams().zeroPoint,
                    tensor.numElements())
            }

            val detectionIndex = (0 until interpreter.outputTensorCount).firstOrNull {
                interpreter.getOutputTensor(it).shape().size == 3
            } ?: return null
            val prototypeIndex = (0 until interpreter.outputTensorCount).firstOrNull {
                interpreter.getOutputTensor(it).shape().size == 4
            } ?: return null

            reconstructBestMask(
                detection = decoded.getValue(detectionIndex),
                detectionShape = interpreter.getOutputTensor(detectionIndex).shape(),
                prototypes = decoded.getValue(prototypeIndex),
                prototypeShape = interpreter.getOutputTensor(prototypeIndex).shape(),
                confidenceThreshold = confidenceThreshold,
                measurementRowInModel = letterbox.modelY(measurementRowNormalized)
            )?.let { it.copy(mask = letterbox.restoreMask(it.mask)) }
        } catch (e: Exception) {
            Log.w(YOLO_TAG, "YOLO11s-seg inference failed: ${e.message}")
            null
        }
    }

    private fun createInput(bitmap: Bitmap, letterbox: ModelLetterbox): ByteBuffer {
        val type = inputTensor.dataType()
        require(type in setOf(DataType.FLOAT32, DataType.UINT8, DataType.INT8))
        val scaled = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
        Canvas(scaled).apply {
            drawColor(Color.rgb(114, 114, 114))
            drawBitmap(bitmap, null, Rect(letterbox.left, letterbox.top,
                letterbox.left + letterbox.resizedWidth, letterbox.top + letterbox.resizedHeight),
                Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val pixels = IntArray(inputSize * inputSize)
        scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        scaled.recycle()
        val buffer = ByteBuffer.allocateDirect(
            pixels.size * 3 * bytesPerElement(type)
        ).apply { order(ByteOrder.nativeOrder()) }
        val quant = inputTensor.quantizationParams()

        if (inputNchw) {
            for (channel in 0..2) {
                for (pixel in pixels) {
                    val value = when (channel) {
                        0 -> Color.red(pixel)
                        1 -> Color.green(pixel)
                        else -> Color.blue(pixel)
                    } / 255f
                    putValue(buffer, value, type, quant.scale, quant.zeroPoint)
                }
            }
        } else {
            for (pixel in pixels) {
                putValue(buffer, Color.red(pixel) / 255f, type, quant.scale, quant.zeroPoint)
                putValue(buffer, Color.green(pixel) / 255f, type, quant.scale, quant.zeroPoint)
                putValue(buffer, Color.blue(pixel) / 255f, type, quant.scale, quant.zeroPoint)
            }
        }
        return buffer.apply { rewind() }
    }

    private fun reconstructBestMask(
        detection: FloatArray,
        detectionShape: IntArray,
        prototypes: FloatArray,
        prototypeShape: IntArray,
        confidenceThreshold: Float,
        measurementRowInModel: Float
    ): Segmentation? {
        val detectionDims = detectionShape.drop(1)
        val protoDims = prototypeShape.drop(1)
        val maskDim = protoDims.firstOrNull { dim -> detectionDims.any { it == 5 + dim } }
            ?: return null
        val channelsFirst = detectionDims[0] == 5 + maskDim
        val channels = if (channelsFirst) detectionDims[0] else detectionDims[1]
        val predictionCount = if (channelsFirst) detectionDims[1] else detectionDims[0]
        if (channels != 5 + maskDim) return null // one class: xywh + score + mask coefficients

        fun predictionValue(prediction: Int, channel: Int): Float = if (channelsFirst) {
            detection[channel * predictionCount + prediction]
        } else {
            detection[prediction * channels + channel]
        }

        var bestPrediction = -1
        var bestRank = Float.NEGATIVE_INFINITY
        // Float exports use pixel xywh; some TFLite exports normalize all xywh.
        // Choose one convention for the tensor, never separately per coordinate.
        val coordinatesArePixels = (0 until predictionCount).any { prediction ->
            (0..3).any { predictionValue(prediction, it) > 2f }
        }
        fun coordinate(prediction: Int, channel: Int): Float =
            predictionValue(prediction, channel) / if (coordinatesArePixels) inputSize.toFloat() else 1f
        for (prediction in 0 until predictionCount) {
            val score = predictionValue(prediction, 4)
            if (!score.isFinite() || score < confidenceThreshold || score > 1f) continue
            val normalizedCenterX = coordinate(prediction, 0)
            val centerY = coordinate(prediction, 1)
            val boxWidth = coordinate(prediction, 2)
            val boxHeight = coordinate(prediction, 3)
            if (!normalizedCenterX.isFinite() || !centerY.isFinite() || !boxWidth.isFinite() ||
                !boxHeight.isFinite() || boxWidth <= 0f || boxHeight <= 0f ||
                measurementRowInModel !in (centerY - boxHeight / 2f)..(centerY + boxHeight / 2f)) continue
            val rank = score - kotlin.math.abs(normalizedCenterX - 0.5f) * 0.20f
            if (rank > bestRank) {
                bestRank = rank
                bestPrediction = prediction
            }
        }
        if (bestPrediction < 0) return null

        fun normalized(channel: Int): Float {
            return coordinate(bestPrediction, channel)
        }
        val centerX = normalized(0)
        val centerY = normalized(1)
        val width = normalized(2)
        val height = normalized(3)
        val left = (centerX - width / 2f).coerceIn(0f, 1f)
        val right = (centerX + width / 2f).coerceIn(0f, 1f)
        val top = (centerY - height / 2f).coerceIn(0f, 1f)
        val bottom = (centerY + height / 2f).coerceIn(0f, 1f)
        val coefficients = FloatArray(maskDim) { index ->
            predictionValue(bestPrediction, 5 + index)
        }

        val protoChannelsFirst = protoDims[0] == maskDim
        val protoHeight = if (protoChannelsFirst) protoDims[1] else protoDims[0]
        val protoWidth = if (protoChannelsFirst) protoDims[2] else protoDims[1]
        fun prototypeValue(channel: Int, y: Int, x: Int): Float = if (protoChannelsFirst) {
            prototypes[(channel * protoHeight + y) * protoWidth + x]
        } else {
            prototypes[(y * protoWidth + x) * maskDim + channel]
        }
        // Reconstruct once at prototype resolution, then interpolate logits.
        // Nearest-neighbour upsampling quantizes each edge to a whole prototype
        // cell (often four input pixels), which noticeably biases small trunks.
        val logits = FloatArray(protoWidth * protoHeight) { index ->
            var sum = 0f
            for (channel in 0 until maskDim) {
                sum += coefficients[channel] * prototypeValue(channel, index / protoWidth, index % protoWidth)
            }
            sum
        }

        val mask = FloatArray(inputSize * inputSize) { index ->
            val x = index % inputSize
            val y = index / inputSize
            val nx = (x + 0.5f) / inputSize
            val ny = (y + 0.5f) / inputSize
            if (nx !in left..right || ny !in top..bottom) {
                0f
            } else {
                val px = (nx * protoWidth - 0.5f).coerceIn(0f, (protoWidth - 1).toFloat())
                val py = (ny * protoHeight - 0.5f).coerceIn(0f, (protoHeight - 1).toFloat())
                val x0 = floor(px).toInt()
                val y0 = floor(py).toInt()
                val x1 = (x0 + 1).coerceAtMost(protoWidth - 1)
                val y1 = (y0 + 1).coerceAtMost(protoHeight - 1)
                val dx = px - x0
                val dy = py - y0
                val upper = logits[y0 * protoWidth + x0] * (1 - dx) + logits[y0 * protoWidth + x1] * dx
                val lower = logits[y1 * protoWidth + x0] * (1 - dx) + logits[y1 * protoWidth + x1] * dx
                val logit = upper * (1 - dy) + lower * dy
                1f / (1f + exp(-logit))
            }
        }
        return Segmentation(mask, predictionValue(bestPrediction, 4))
    }

    @Synchronized
    fun close() = interpreter.close()

    companion object {
        fun load(context: Context): Yolo11SegModel? {
            if (context.assets.list("")?.contains(YOLO11_SEG_ASSET) != true) return null
            return try {
                val modelFile = File(context.filesDir, YOLO11_SEG_ASSET)
                context.assets.open(YOLO11_SEG_ASSET).use { input ->
                    FileOutputStream(modelFile).use { output -> input.copyTo(output) }
                }
                Yolo11SegModel(
                    Interpreter(modelFile, Interpreter.Options().apply { numThreads = 4 })
                )
            } catch (e: Exception) {
                Log.w(YOLO_TAG, "Unable to load $YOLO11_SEG_ASSET: ${e.message}")
                null
            }
        }
    }
}

private fun bytesPerElement(type: DataType): Int = if (type == DataType.FLOAT32) 4 else 1

private fun putValue(buffer: ByteBuffer, value: Float, type: DataType, scale: Float, zeroPoint: Int) {
    when (type) {
        DataType.FLOAT32 -> buffer.putFloat(value)
        DataType.UINT8 -> buffer.put(
            (if (scale > 0f) (value / scale + zeroPoint).roundToInt() else 0)
                .coerceIn(0, 255).toByte()
        )
        DataType.INT8 -> buffer.put(
            (if (scale > 0f) (value / scale + zeroPoint).roundToInt() else 0)
                .coerceIn(-128, 127).toByte()
        )
        else -> error("Unsupported tensor type $type")
    }
}

private fun decodeTensor(
    buffer: ByteBuffer,
    type: DataType,
    scale: Float,
    zeroPoint: Int,
    count: Int
): FloatArray {
    buffer.rewind()
    return FloatArray(count) {
        when (type) {
            DataType.FLOAT32 -> buffer.float
            DataType.UINT8 -> ((buffer.get().toInt() and 0xFF) - zeroPoint) * scale
            DataType.INT8 -> (buffer.get().toInt() - zeroPoint) * scale
            else -> error("Unsupported tensor type $type")
        }
    }
}
