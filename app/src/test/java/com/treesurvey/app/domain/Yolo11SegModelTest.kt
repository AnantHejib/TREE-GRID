package com.treesurvey.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Yolo11SegModelTest {

    @Test
    fun `reconstructBestMask rejects when output dimensions mismatch`() {
        val detection = FloatArray(37 * 10)
        val prototypes = FloatArray(32 * 16 * 16)
        // Wrong detection shape (channels != 5 + maskDim)
        val invalidDetShape = intArrayOf(1, 20, 10)
        val protoShape = intArrayOf(1, 32, 16, 16)

        val result = Yolo11SegModel.reconstructBestMask(
            detection = detection,
            detectionShape = invalidDetShape,
            prototypes = prototypes,
            prototypeShape = protoShape,
            inputSize = 64
        )
        assertNull(result)
    }

    @Test
    fun `reconstructBestMask rejects when confidence below threshold`() {
        val numPredictions = 10
        val maskDim = 32
        val channels = 5 + maskDim
        val detection = FloatArray(channels * numPredictions)
        val protoW = 16
        val protoH = 16
        val prototypes = FloatArray(maskDim * protoH * protoW)

        // Set low confidence score for all predictions
        for (i in 0 until numPredictions) {
            detection[4 * numPredictions + i] = 0.20f // confidence score
        }

        val result = Yolo11SegModel.reconstructBestMask(
            detection = detection,
            detectionShape = intArrayOf(1, channels, numPredictions),
            prototypes = prototypes,
            prototypeShape = intArrayOf(1, maskDim, protoH, protoW),
            inputSize = 64,
            confidenceThreshold = 0.35f
        )
        assertNull(result)
    }

    @Test
    fun `reconstructBestMask produces cropped mask within bounding box`() {
        val numPredictions = 4
        val maskDim = 32
        val channels = 5 + maskDim
        val detection = FloatArray(channels * numPredictions)
        val protoW = 16
        val protoH = 16
        val prototypes = FloatArray(maskDim * protoH * protoW) { 0.5f }

        val bestIdx = 2
        // Prediction 2: cx=0.5, cy=0.5, w=0.4, h=0.6, conf=0.92
        detection[0 * numPredictions + bestIdx] = 0.50f
        detection[1 * numPredictions + bestIdx] = 0.50f
        detection[2 * numPredictions + bestIdx] = 0.40f
        detection[3 * numPredictions + bestIdx] = 0.60f
        detection[4 * numPredictions + bestIdx] = 0.92f

        // Set non-zero mask coefficients
        for (m in 0 until maskDim) {
            detection[(5 + m) * numPredictions + bestIdx] = 0.1f
        }

        val inputSize = 64
        val mask = Yolo11SegModel.reconstructBestMask(
            detection = detection,
            detectionShape = intArrayOf(1, channels, numPredictions),
            prototypes = prototypes,
            prototypeShape = intArrayOf(1, maskDim, protoH, protoW),
            inputSize = inputSize,
            confidenceThreshold = 0.35f
        )

        assertNotNull(mask)
        assertEquals(inputSize * inputSize, mask!!.size)

        // Bounding box: left = 0.5 - 0.2 = 0.3 (px 19), right = 0.5 + 0.2 = 0.7 (px 44)
        // top = 0.5 - 0.3 = 0.2 (px 12), bottom = 0.5 + 0.3 = 0.8 (px 51)
        val minX = (0.30f * inputSize).toInt()
        val maxX = (0.70f * inputSize).toInt()
        val minY = (0.20f * inputSize).toInt()
        val maxY = (0.80f * inputSize).toInt()

        // Outside bounding box must be 0.0f
        for (y in 0 until minY - 1) {
            for (x in 0 until inputSize) {
                assertEquals(0.0f, mask[y * inputSize + x], 1e-6f)
            }
        }
        for (y in (maxY + 1) until inputSize) {
            for (x in 0 until inputSize) {
                assertEquals(0.0f, mask[y * inputSize + x], 1e-6f)
            }
        }

        // Inside bounding box center must have valid probability > 0
        val centerVal = mask[(inputSize / 2) * inputSize + (inputSize / 2)]
        assertTrue(centerVal > 0.0f)
        assertTrue(centerVal <= 1.0f)
    }

    @Test
    fun `reconstructBestMask prefers centered trunk over off-center trunk`() {
        val numPredictions = 2
        val maskDim = 32
        val channels = 5 + maskDim
        val detection = FloatArray(channels * numPredictions)
        val protoW = 16
        val protoH = 16
        val prototypes = FloatArray(maskDim * protoH * protoW)

        // Prediction 0: off-center (cx = 0.15), score = 0.85 -> rank = 0.85 - |0.15 - 0.5|*0.2 = 0.78
        detection[0 * numPredictions + 0] = 0.15f
        detection[1 * numPredictions + 0] = 0.50f
        detection[2 * numPredictions + 0] = 0.20f
        detection[3 * numPredictions + 0] = 0.80f
        detection[4 * numPredictions + 0] = 0.85f

        // Prediction 1: centered (cx = 0.50), score = 0.80 -> rank = 0.80 - 0 = 0.80
        detection[0 * numPredictions + 1] = 0.50f
        detection[1 * numPredictions + 1] = 0.50f
        detection[2 * numPredictions + 1] = 0.20f
        detection[3 * numPredictions + 1] = 0.80f
        detection[4 * numPredictions + 1] = 0.80f

        for (m in 0 until maskDim) {
            detection[(5 + m) * numPredictions + 0] = 0.5f
            detection[(5 + m) * numPredictions + 1] = 1.0f
            for (p in 0 until protoH * protoW) {
                prototypes[m * protoH * protoW + p] = 0.2f
            }
        }

        val inputSize = 64
        val mask = Yolo11SegModel.reconstructBestMask(
            detection = detection,
            detectionShape = intArrayOf(1, channels, numPredictions),
            prototypes = prototypes,
            prototypeShape = intArrayOf(1, maskDim, protoH, protoW),
            inputSize = inputSize,
            confidenceThreshold = 0.35f
        )

        assertNotNull(mask)
        // Center of the image (x=32) must be inside the centered trunk (cx=0.50 -> x in 25..38)
        val centerVal = mask!![32 * inputSize + 32]
        assertTrue("Expected center to be inside trunk", centerVal > 0.0f)
        // Far left (x=9) is where off-center trunk would have been; it should be 0 since centered was chosen
        val offCenterVal = mask[32 * inputSize + 9]
        assertEquals(0.0f, offCenterVal, 1e-6f)
    }
}
