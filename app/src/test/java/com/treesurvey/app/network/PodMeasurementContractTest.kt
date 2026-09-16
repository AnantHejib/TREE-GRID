package com.treesurvey.app.network

import com.treesurvey.app.network.model.CalibrationData
import com.treesurvey.app.network.model.TelemetryFrame
import org.junit.Assert.*
import org.junit.Test

class PodMeasurementContractTest {
    @Test fun invalidOrUnknownCalibrationCannotPassPreflight() {
        val good = CalibrationData.DEMO.copy(calibrationId = "MEASURED-001")
        assertTrue(good.isUsable)
        assertFalse(good.copy(calibrationId = "UNCONFIGURED").isUsable)
        assertFalse(good.copy(fx = Float.NaN).isUsable)
        assertFalse(good.copy(fy = 0f).isUsable)
        assertFalse(good.copy(laserBoresightX = 5000f).isUsable)
        assertFalse(good.copy(k1 = Float.POSITIVE_INFINITY).isUsable)
    }
    @Test fun rangeNeedsFiniteHighQualityEvidence() {
        val reading = TelemetryFrame(rangeM = 2f, rangeQuality = 0.9f)
        assertTrue(reading.rangeValid)
        assertFalse(reading.copy(rangeM = Float.POSITIVE_INFINITY).rangeValid)
        assertFalse(reading.copy(rangeM = -1f).rangeValid)
        assertFalse(reading.copy(rangeQuality = 0.79f).rangeValid)
        assertFalse(reading.copy(rangeQuality = 2f).rangeValid)
    }
    @Test fun oldAndFutureSamplesCannotBeUsed() {
        val now = System.currentTimeMillis()
        assertFalse(TelemetryFrame(timestampMs = now).isStale)
        assertTrue(TelemetryFrame(timestampMs = now - 2000).isStale)
        assertTrue(TelemetryFrame(timestampMs = now + 10000).isStale)
    }
}
