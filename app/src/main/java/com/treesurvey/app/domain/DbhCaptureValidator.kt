package com.treesurvey.app.domain

import kotlin.math.abs

/** Pure validation shared by capture processing and regression tests. */
object DbhCaptureValidator {
    const val MIN_CAPTURE_CONFIDENCE = 0.48f
    // Both images must describe the same CameraX viewport and measurement row.
    // These limits detect scene changes; they must not compensate for crop bugs.
    const val MAX_WIDTH_DISAGREEMENT = 0.15f
    const val MAX_CENTER_DISAGREEMENT = 0.05f

    fun widthDisagreement(previewWidth: Float, capturedWidth: Float): Float {
        if (!previewWidth.isFinite() || previewWidth <= 0f || !capturedWidth.isFinite()) {
            return Float.POSITIVE_INFINITY
        }
        return abs(capturedWidth - previewWidth) / previewWidth
    }

    fun accepts(
        confidence: Float,
        previewWidth: Float,
        capturedWidth: Float,
        previewCenter: Float = 0.5f,
        capturedCenter: Float = 0.5f
    ): Boolean =
        confidence.isFinite() && confidence >= MIN_CAPTURE_CONFIDENCE &&
            previewWidth in 0.03f..0.85f && capturedWidth in 0.03f..0.85f &&
            previewCenter.isFinite() && capturedCenter.isFinite() &&
            abs(previewCenter - capturedCenter) <= MAX_CENTER_DISAGREEMENT &&
            widthDisagreement(previewWidth, capturedWidth) <= MAX_WIDTH_DISAGREEMENT
}
