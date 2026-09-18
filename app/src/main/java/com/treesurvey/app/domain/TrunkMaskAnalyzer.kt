package com.treesurvey.app.domain

import kotlin.math.abs
import kotlin.math.max

/** Robust, model-space trunk cross-section extraction for DBH metrology. */
object TrunkMaskAnalyzer {
    data class RowBounds(val left: Float, val right: Float) {
        val width: Float get() = right - left
        val center: Float get() = (left + right) * 0.5f
    }

    data class BandEdges(
        val leftNormalized: Float,
        val rightNormalized: Float,
        val widthStdNormalized: Float,
        val coverage: Float
    )

    fun analyzeBand(
        mask: FloatArray,
        width: Int,
        height: Int,
        centerYNormalized: Float,
        halfBandNormalized: Float,
        expectedCenterNormalized: Float = 0.5f,
        threshold: Float = 0.5f
    ): BandEdges? {
        if (width < 3 || height < 3 || mask.size != width * height) return null
        val firstRow = ((centerYNormalized - halfBandNormalized) * height).toInt().coerceIn(0, height - 1)
        val lastRow = ((centerYNormalized + halfBandNormalized) * height).toInt().coerceIn(firstRow, height - 1)
        val rows = (firstRow..lastRow).mapNotNull { row ->
            rowBounds(mask, width, height, row, expectedCenterNormalized, threshold)
        }
        val requestedRows = lastRow - firstRow + 1
        if (rows.size < max(5, requestedRows / 3)) return null

        val medianWidth = median(rows.map { it.width })
        val medianCenter = median(rows.map { it.center })
        val widthMad = median(rows.map { abs(it.width - medianWidth) })
        val centerMad = median(rows.map { abs(it.center - medianCenter) })
        val widthLimit = max(2f, widthMad * 3.5f)
        val centerLimit = max(2f, centerMad * 3.5f)
        val stable = rows.filter {
            abs(it.width - medianWidth) <= widthLimit && abs(it.center - medianCenter) <= centerLimit
        }
        if (stable.size < max(5, requestedRows / 3)) return null

        val left = median(stable.map { it.left })
        val right = median(stable.map { it.right })
        if (right - left < 2f) return null
        val stableWidths = stable.map { it.width }
        val meanWidth = stableWidths.average().toFloat()
        val widthStd = kotlin.math.sqrt(
            stableWidths.map { (it - meanWidth) * (it - meanWidth) }.average()
        ).toFloat()
        return BandEdges(
            leftNormalized = (left / width).coerceIn(0f, 1f),
            rightNormalized = (right / width).coerceIn(0f, 1f),
            widthStdNormalized = widthStd / width,
            coverage = stable.size.toFloat() / requestedRows
        )
    }

    fun rowBounds(
        mask: FloatArray,
        width: Int,
        height: Int,
        row: Int,
        expectedCenterNormalized: Float = 0.5f,
        threshold: Float = 0.5f
    ): RowBounds? {
        if (mask.size != width * height || row !in 0 until height) return null
        val expectedCenter = expectedCenterNormalized.coerceIn(0f, 1f) * width
        val offset = row * width
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (x in 0 until width) {
            val foreground = mask[offset + x] >= threshold
            if (foreground && start < 0) start = x
            if ((!foreground || x == width - 1) && start >= 0) {
                val end = if (foreground && x == width - 1) x else x - 1
                if (end - start >= 1) runs += start..end
                start = -1
            }
        }
        if (runs.isEmpty()) return null
        val selected = runs.maxByOrNull { run ->
            var probability = 0f
            for (x in run) probability += mask[offset + x]
            probability /= run.count()
            val runCenter = (run.first + run.last) * 0.5f
            val containsBonus = if (expectedCenter in run.first.toFloat()..run.last.toFloat()) 2f else 0f
            containsBonus + probability + run.count().toFloat() / width - abs(runCenter - expectedCenter) / width
        } ?: return null

        val left = thresholdCrossing(
            outsideIndex = selected.first - 1,
            insideIndex = selected.first,
            offset = offset,
            mask = mask,
            width = width,
            threshold = threshold
        )
        val right = thresholdCrossing(
            outsideIndex = selected.last + 1,
            insideIndex = selected.last,
            offset = offset,
            mask = mask,
            width = width,
            threshold = threshold
        )
        return RowBounds(minOf(left, right), maxOf(left, right))
    }

    private fun thresholdCrossing(
        outsideIndex: Int,
        insideIndex: Int,
        offset: Int,
        mask: FloatArray,
        width: Int,
        threshold: Float
    ): Float {
        if (outsideIndex !in 0 until width) return insideIndex.toFloat()
        val outside = mask[offset + outsideIndex]
        val inside = mask[offset + insideIndex]
        val fraction = if (inside != outside) {
            ((threshold - outside) / (inside - outside)).coerceIn(0f, 1f)
        } else 0.5f
        return outsideIndex + (insideIndex - outsideIndex) * fraction
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) * 0.5f else sorted[middle]
    }
}
