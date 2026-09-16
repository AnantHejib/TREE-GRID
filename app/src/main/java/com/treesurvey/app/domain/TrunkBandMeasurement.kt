package com.treesurvey.app.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Boundaries in image-normalized coordinates, independent of the whole-trunk box. */
object TrunkBandMeasurement {
    data class Row(val y: Float, val left: Float, val right: Float)
    data class Band(val left: Float, val right: Float, val row: Float, val rows: List<Row>) {
        val width: Float get() = right - left
    }

    fun fromRows(rows: List<Row>, measurementRow: Float = 0.5f, expectedRows: Int = 9): Band? {
        if (!measurementRow.isFinite() || measurementRow !in 0.12f..0.88f || expectedRows < 5) return null
        val valid = rows.filter {
            it.y.isFinite() && it.left.isFinite() && it.right.isFinite() &&
                it.left > 0.005f && it.right < 0.995f && it.right > it.left &&
                abs(it.y - measurementRow) <= 0.105f
        }.distinctBy { it.y }.sortedBy { it.y }
        if (valid.size < (expectedRows * 0.75f).roundToInt()) return null
        // Never infer the band from a contour observed only above/below it.
        if (valid.first().y > measurementRow - 0.025f || valid.last().y < measurementRow + 0.025f ||
            valid.minOf { abs(it.y - measurementRow) } > 0.016f) return null
        val widths = valid.map { it.right - it.left }.sorted()
        val medianWidth = widths[widths.size / 2]
        val deviations = widths.map { abs(it - medianWidth) }.sorted()
        if (deviations[deviations.size / 2] > medianWidth * 0.10f ||
            deviations.last() > medianWidth * 0.22f) return null
        // Interpolate measured edges at the guide itself. Median width alone
        // would move the measurement to a different part of a tapered trunk.
        val above = valid.lastOrNull { it.y <= measurementRow } ?: return null
        val below = valid.firstOrNull { it.y >= measurementRow } ?: return null
        val t = if (below.y == above.y) 0f else (measurementRow - above.y) / (below.y - above.y)
        val left = above.left + (below.left - above.left) * t
        val right = above.right + (below.right - above.right) * t
        return Band(left, right, measurementRow, valid)
    }

    fun fromMask(mask: FloatArray, width: Int, height: Int, measurementRow: Float = 0.5f): Band? {
        if (width < 16 || height < 16 || mask.size != width * height || !measurementRow.isFinite()) return null
        val rows = (-4..4).mapNotNull { offset ->
            val y = ((measurementRow + offset * 0.018f) * height).roundToInt().coerceIn(0, height - 1)
            val runs = mutableListOf<Pair<Int, Int>>()
            var start = -1
            for (x in 0..width) {
                val inside = x < width && mask[y * width + x].isFinite() && mask[y * width + x] >= 0.5f
                if (inside && start < 0) start = x
                if (!inside && start >= 0) {
                    if (x - start >= max(3, width / 100)) runs += start to x
                    start = -1
                }
            }
            val selected = runs.minByOrNull { abs((it.first + it.second) * 0.5f / width - 0.5f) }
                ?: return@mapNotNull null
            // Two separated stems or a split mask at the measurement line are ambiguous.
            if (runs.any { it != selected && it.second - it.first > max(3f, (selected.second - selected.first) * 0.12f) })
                return@mapNotNull null
            Row(y.toFloat() / height, selected.first.toFloat() / width, selected.second.toFloat() / width)
        }
        return fromRows(rows, measurementRow)
    }
}

/** Consecutive fresh evidence only: a gap, missing boundary or camera movement resets readiness. */
class TrunkFrameStability {
    private var previous: TrunkBandMeasurement.Band? = null
    private var lastTimeMs = 0L
    private var count = 0

    fun reset() { previous = null; lastTimeMs = 0L; count = 0 }

    fun update(band: TrunkBandMeasurement.Band?, nowMs: Long): Int {
        if (band == null) { reset(); return 0 }
        val old = previous
        val matches = old != null && nowMs > lastTimeMs && nowMs - lastTimeMs <= 500L &&
            abs(band.left - old.left) <= 0.025f && abs(band.right - old.right) <= 0.025f &&
            abs(band.width - old.width) <= old.width * 0.08f && abs(band.row - old.row) < 0.005f
        count = if (matches) (count + 1).coerceAtMost(100) else 1
        previous = band
        lastTimeMs = nowMs
        return count
    }
}
