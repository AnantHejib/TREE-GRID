package com.treesurvey.app.domain

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/** Same centred, aspect-preserving resize used by fixed-size Ultralytics LetterBox. */
data class ModelLetterbox(val sourceWidth: Int, val sourceHeight: Int, val size: Int) {
    init { require(sourceWidth > 0 && sourceHeight > 0 && size > 0) }
    private val scale = min(size.toFloat() / sourceWidth, size.toFloat() / sourceHeight)
    val resizedWidth = (sourceWidth * scale).roundToInt().coerceIn(1, size)
    val resizedHeight = (sourceHeight * scale).roundToInt().coerceIn(1, size)
    val left = (size - resizedWidth) / 2
    val top = (size - resizedHeight) / 2

    fun modelX(sourceNormalizedX: Float): Float = (left + sourceNormalizedX * resizedWidth) / size
    fun modelY(sourceNormalizedY: Float): Float = (top + sourceNormalizedY * resizedHeight) / size

    /** Result stays square for existing processor callers, but its x/y now refer
     * to the original image, with all model padding removed. */
    fun restoreMask(modelMask: FloatArray): FloatArray {
        require(modelMask.size == size * size)
        return FloatArray(size * size) { index ->
            val sx = left + (index % size + 0.5f) * resizedWidth / size - 0.5f
            val sy = top + (index / size + 0.5f) * resizedHeight / size - 0.5f
            val x0 = floor(sx).toInt().coerceIn(0, size - 1)
            val y0 = floor(sy).toInt().coerceIn(0, size - 1)
            val x1 = (x0 + 1).coerceAtMost(size - 1)
            val y1 = (y0 + 1).coerceAtMost(size - 1)
            val dx = (sx - x0).coerceIn(0f, 1f)
            val dy = (sy - y0).coerceIn(0f, 1f)
            val upper = modelMask[y0 * size + x0] * (1 - dx) + modelMask[y0 * size + x1] * dx
            val lower = modelMask[y1 * size + x0] * (1 - dx) + modelMask[y1 * size + x1] * dx
            upper * (1 - dy) + lower * dy
        }
    }
}
