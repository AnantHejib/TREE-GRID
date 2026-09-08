package com.treesurvey.app.domain

import kotlin.math.atan
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure DBH geometry shared by preview and captured-image processing. */
object DbhGeometry {
    data class Estimate(
        val diameterCm: Float,
        val uncertaintyCm: Float,
        val angularWidthDeg: Float
    )

    fun scaledFocalLengthPx(
        calibratedFocalPx: Float,
        calibratedImageWidthPx: Int,
        actualImageWidthPx: Int
    ): Float {
        if (calibratedFocalPx <= 0f || calibratedImageWidthPx <= 0 || actualImageWidthPx <= 0) return Float.NaN
        return calibratedFocalPx * actualImageWidthPx.toFloat() / calibratedImageWidthPx.toFloat()
    }

    /**
     * Converts a refined trunk pixel width into DBH using a range measured from
     * the camera lens to the nearest bark surface of an approximately circular trunk.
     */
    fun cylinderDiameterCm(rangeM: Float, trunkWidthPx: Float, focalLengthPx: Float): Float {
        if (rangeM <= 0f || trunkWidthPx <= 0f || focalLengthPx <= 0f) return Float.NaN
        val halfAngle = atan((trunkWidthPx / 2f) / focalLengthPx)
        val sinHalfAngle = sin(halfAngle)
        return 2f * rangeM * sinHalfAngle / (1f - sinHalfAngle) * 100f
    }

    fun estimate(
        rangeM: Float,
        trunkWidthPx: Float,
        focalLengthPx: Float,
        rangeStdM: Float,
        widthStdPx: Float,
        focalStdPx: Float
    ): Estimate {
        val diameter = cylinderDiameterCm(rangeM, trunkWidthPx, focalLengthPx)
        if (!diameter.isFinite()) return Estimate(Float.NaN, Float.NaN, Float.NaN)

        fun derivative(value: Float, step: Float, evaluate: (Float) -> Float): Float {
            val safeStep = step.coerceAtLeast(1e-4f)
            return (evaluate(value + safeStep) - evaluate((value - safeStep).coerceAtLeast(1e-4f))) / (2f * safeStep)
        }
        val dRange = derivative(rangeM, maxOf(rangeM * 0.001f, 0.001f)) {
            cylinderDiameterCm(it, trunkWidthPx, focalLengthPx)
        }
        val dWidth = derivative(trunkWidthPx, maxOf(trunkWidthPx * 0.001f, 0.05f)) {
            cylinderDiameterCm(rangeM, it, focalLengthPx)
        }
        val dFocal = derivative(focalLengthPx, maxOf(focalLengthPx * 0.001f, 0.1f)) {
            cylinderDiameterCm(rangeM, trunkWidthPx, it)
        }
        val uncertainty = sqrt(
            (dRange * rangeStdM.coerceAtLeast(0f)).pow(2) +
                (dWidth * widthStdPx.coerceAtLeast(0f)).pow(2) +
                (dFocal * focalStdPx.coerceAtLeast(0f)).pow(2)
        )
        val angularWidth = Math.toDegrees(2.0 * atan((trunkWidthPx / 2f / focalLengthPx).toDouble())).toFloat()
        return Estimate(diameter, uncertainty, angularWidth)
    }
}
