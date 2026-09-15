package com.treesurvey.app.domain

import kotlin.math.abs

/** Pure validation shared by capture processing and regression tests. */
object DbhCaptureValidator {
    const val MIN_CAPTURE_CONFIDENCE = 0.48f
    const val MAX_WIDTH_DISAGREEMENT = 0.60f

    fun widthDisagreement(previewWidth: Float, capturedWidth: Float): Float {
        if (!previewWidth.isFinite() || previewWidth <= 0f || !capturedWidth.isFinite()) {
            return Float.POSITIVE_INFINITY
        }
        return abs(capturedWidth - previewWidth) / previewWidth
    }

    fun accepts(confidence: Float, previewWidth: Float, capturedWidth: Float): Boolean =
        confidence.isFinite() && confidence >= MIN_CAPTURE_CONFIDENCE &&
            widthDisagreement(previewWidth, capturedWidth) <= MAX_WIDTH_DISAGREEMENT
}
