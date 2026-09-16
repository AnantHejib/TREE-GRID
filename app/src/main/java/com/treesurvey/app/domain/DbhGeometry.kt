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
        if (!calibratedFocalPx.isFinite() || calibratedFocalPx <= 0f || calibratedImageWidthPx <= 0 || actualImageWidthPx <= 0) return Float.NaN
        return calibratedFocalPx * actualImageWidthPx.toFloat() / calibratedImageWidthPx.toFloat()
    }

    /**
     * Converts a refined trunk pixel width into DBH using a range measured from
     * the camera lens to the nearest bark surface of an approximately circular trunk.
     */
    fun cylinderDiameterCm(rangeM: Float, trunkWidthPx: Float, focalLengthPx: Float): Float {
        return cylinderDiameterFromEdgesCm(rangeM, -trunkWidthPx / 2f, trunkWidthPx / 2f, focalLengthPx, 0f)
    }

    /** Angular separation of the measured edges about the actual principal point. */
    fun cylinderDiameterFromEdgesCm(
        rangeM: Float, leftPx: Float, rightPx: Float, focalLengthPx: Float, principalPointPx: Float
    ): Float {
        if (!rangeM.isFinite() || !leftPx.isFinite() || !rightPx.isFinite() ||
            !focalLengthPx.isFinite() || !principalPointPx.isFinite() ||
            rangeM <= 0f || rightPx <= leftPx || focalLengthPx <= 0f) return Float.NaN
        val halfAngle = angularWidthRad(leftPx, rightPx, focalLengthPx, principalPointPx) / 2f
        val sinHalfAngle = sin(halfAngle)
        return 2f * rangeM * sinHalfAngle / (1f - sinHalfAngle) * 100f
    }

    fun angularWidthRad(leftPx: Float, rightPx: Float, focalLengthPx: Float, principalPointPx: Float): Float =
        atan((rightPx - principalPointPx) / focalLengthPx) - atan((leftPx - principalPointPx) / focalLengthPx)

    /** Propagated uncertainty from supplied inputs, not a measured accuracy guarantee. */
    fun estimateFromEdges(
        rangeM: Float,
        leftPx: Float,
        rightPx: Float,
        focalLengthPx: Float,
        principalPointPx: Float,
        rangeStdM: Float,
        widthStdPx: Float,
        focalStdPx: Float
    ): Estimate {
        val diameter = cylinderDiameterFromEdgesCm(rangeM, leftPx, rightPx, focalLengthPx, principalPointPx)
        if (!diameter.isFinite() || listOf(rangeStdM, widthStdPx, focalStdPx).any { !it.isFinite() || it < 0f }) {
            return Estimate(Float.NaN, Float.NaN, Float.NaN)
        }
        val width = rightPx - leftPx
        val midpoint = (leftPx + rightPx) / 2f
        fun diameterAt(range: Float = rangeM, w: Float = width, focal: Float = focalLengthPx) =
            cylinderDiameterFromEdgesCm(range, midpoint - w / 2f, midpoint + w / 2f, focal, principalPointPx)
        fun derivative(value: Float, evaluate: (Float) -> Float): Float {
            val step = maxOf(value * 0.001f, 0.0001f)
            return (evaluate(value + step) - evaluate(value - step)) / (2f * step)
        }
        val dRange = derivative(rangeM) { diameterAt(range = it) }
        val dWidth = derivative(width) { diameterAt(w = it) }
        val dFocal = derivative(focalLengthPx) { diameterAt(focal = it) }
        return Estimate(
            diameter,
            sqrt((dRange * rangeStdM).pow(2) + (dWidth * widthStdPx).pow(2) + (dFocal * focalStdPx).pow(2)),
            Math.toDegrees(angularWidthRad(leftPx, rightPx, focalLengthPx, principalPointPx).toDouble()).toFloat()
        )
    }

    fun estimate(
        rangeM: Float,
        trunkWidthPx: Float,
        focalLengthPx: Float,
        rangeStdM: Float,
        widthStdPx: Float,
        focalStdPx: Float
    ): Estimate {
        return estimateFromEdges(rangeM, -trunkWidthPx / 2f, trunkWidthPx / 2f,
            focalLengthPx, 0f, rangeStdM, widthStdPx, focalStdPx)
    }
}
