package com.treesurvey.app.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** Measured evidence across the fixed DBH band, independent of detector confidence. */
object DbhBandEstimator {
    data class Row(val y: Int, val left: Float, val right: Float) {
        val width get() = right - left
        val center get() = (left + right) / 2f
    }

    data class Evidence(
        val left: Float,
        val right: Float,
        /** Across-row spread, not divided by sqrt(n): neighbouring rows are correlated. */
        val widthStdPx: Float,
        val validRows: Int,
        val sampledRows: Int,
        val coverage: Float
    )

    fun estimate(rows: List<Row>, bandTop: Int, bandBottom: Int, measurementRow: Int): Evidence? {
        val totalRows = bandBottom - bandTop + 1
        if (totalRows < 11 || measurementRow !in bandTop..bandBottom) return null
        val minimumRows = maxOf(11, ceil(totalRows * 0.65f).toInt())
        val valid = rows.filter {
            it.y in bandTop..bandBottom && it.left.isFinite() && it.right.isFinite() && it.width >= 12f
        }.distinctBy { it.y }
        if (valid.size < minimumRows) return null
        val medianWidth = median(valid.map { it.width })
        val mad = median(valid.map { abs(it.width - medianWidth) })
        val inliers = valid.filter { abs(it.width - medianWidth) <= maxOf(3f, 3f * 1.4826f * mad) }
        if (inliers.size < minimumRows || inliers.size < valid.size * 0.8f) return null
        // Samples from one tiny patch cannot establish that the whole band is usable.
        val span = inliers.maxOf { it.y } - inliers.minOf { it.y }
        if (span < (bandBottom - bandTop) * 0.8f) return null
        if (inliers.count { it.y < measurementRow } < 3 || inliers.count { it.y > measurementRow } < 3) return null

        val meanY = inliers.map { it.y.toFloat() }.average().toFloat()
        val meanLeft = inliers.map { it.left }.average().toFloat()
        val meanRight = inliers.map { it.right }.average().toFloat()
        val denominator = inliers.sumOf { ((it.y - meanY) * (it.y - meanY)).toDouble() }.toFloat()
        if (denominator <= 0f) return null
        fun slope(value: (Row) -> Float, mean: Float): Float = inliers.sumOf {
            ((it.y - meanY) * (value(it) - mean)).toDouble()
        }.toFloat() / denominator
        val leftSlope = slope({ it.left }, meanLeft)
        val rightSlope = slope({ it.right }, meanRight)
        // A tilted/leaning stem makes a horizontal image slice too wide. Retake level.
        if (abs((leftSlope + rightSlope) / 2f) > 0.1763f) return null // tan(10 degrees)
        if (abs(rightSlope - leftSlope) * span > medianWidth * 0.08f) return null
        val spread = sqrt(inliers.map { (it.width - medianWidth) * (it.width - medianWidth) }.average()).toFloat()
        if (spread > maxOf(1.5f, medianWidth * 0.05f)) return null

        val offsetY = measurementRow - meanY
        return Evidence(
            meanLeft + leftSlope * offsetY,
            meanRight + rightSlope * offsetY,
            maxOf(1f, spread), // Explicit one-pixel sampling floor; not field accuracy.
            inliers.size,
            totalRows,
            inliers.size.toFloat() / totalRows
        )
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2f
    }
}
