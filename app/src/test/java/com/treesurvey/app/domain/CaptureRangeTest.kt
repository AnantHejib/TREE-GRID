package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class CaptureRangeTest {
    @Test fun manualDistanceRequiresExplicitFiniteError() {
        assertNotNull(CaptureRange.manual(3f, 2f))
        assertNull(CaptureRange.manual(3f, null))
        assertNull(CaptureRange.manual(3f, 0f))
        assertNull(CaptureRange.manual(Float.POSITIVE_INFINITY, 2f))
        assertNull(CaptureRange.manual(3f, Float.NaN))
    }
    @Test fun podAppliesSignedMountingOffsetAndRequiresFreshConfirmedReading() {
        val reading = CaptureRange.pod(3f, 0.95f, 1000, 1500, 12f, 2f, true)!!
        assertEquals(3.12f, reading.metres, 0.001f)
        assertNull(CaptureRange.pod(3f, 0.95f, 1000, 1500, 12f, 2f, false))
        assertNull(CaptureRange.pod(3f, 0.95f, 1000, 2500, 12f, 2f, true))
        assertNull(CaptureRange.pod(3f, 0.95f, 2000, 1500, 12f, 2f, true))
        assertNull(CaptureRange.pod(3f, 0.5f, 1000, 1500, 12f, 2f, true))
        assertFalse(CaptureRange.isFreshAtCapture(reading, 2200))
    }
}
