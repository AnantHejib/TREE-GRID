package com.treesurvey.app.domain

/** Explicit distance and uncertainty, frozen at the trigger; no invented sensor accuracy. */
object CaptureRange {
    data class Reading(val metres: Float, val uncertaintyM: Float, val fromPod: Boolean,
        val receivedAtMs: Long = 0L)

    fun manual(metres: Float?, uncertaintyCm: Float?): Reading? =
        validated(metres, uncertaintyCm)?.let { Reading(it.first, it.second, false) }

    fun pod(metres: Float, quality: Float, receivedAtMs: Long, nowMs: Long,
        offsetCm: Float?, uncertaintyCm: Float?, mountingConfirmed: Boolean): Reading? {
        if (!mountingConfirmed || offsetCm == null || !offsetCm.isFinite() ||
            !quality.isFinite() || quality !in 0.8f..1f || nowMs - receivedAtMs !in 0L..1000L) return null
        return validated(metres + offsetCm / 100f, uncertaintyCm)?.let {
            Reading(it.first, it.second, true, receivedAtMs)
        }
    }

    fun isFreshAtCapture(reading: Reading, nowMs: Long): Boolean =
        !reading.fromPod || nowMs - reading.receivedAtMs in 0L..1000L

    private fun validated(metres: Float?, uncertaintyCm: Float?): Pair<Float, Float>? {
        if (metres == null || !metres.isFinite() || metres !in 0.5f..30f ||
            uncertaintyCm == null || !uncertaintyCm.isFinite() || uncertaintyCm <= 0f ||
            uncertaintyCm / 100f > metres * 0.1f) return null
        return metres to uncertaintyCm / 100f
    }
}
