package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class TrunkBandMeasurementTest {
    @Test fun measuresGuideCrossSectionInsteadOfWholeTrunkOrMedianWidth() {
        val rows = (-4..4).map { index ->
            val y = 0.5f + index * 0.02f
            val width = if (index >= 0) 0.3f + index * 0.012f else 0.3f
            TrunkBandMeasurement.Row(y, 0.5f - width / 2f, 0.5f + width / 2f)
        }
        val band = TrunkBandMeasurement.fromRows(rows)!!
        assertEquals(0.3f, band.width, 0.0001f)
        assertEquals(0.35f, band.left, 0.0001f)
        assertEquals(0.5f, band.row, 0f)
    }

    @Test fun rejectsMissingMeasurementRowsAndAbruptForkWidth() {
        val rows = (-4..4).map { TrunkBandMeasurement.Row(0.5f + it * 0.02f, 0.35f, 0.65f) }
        assertNull(TrunkBandMeasurement.fromRows(rows.filter { it.y < 0.5f }))
        assertNull(TrunkBandMeasurement.fromRows(rows.map { if (it.y > 0.54f) it.copy(right = 0.86f) else it }))
        assertNull(TrunkBandMeasurement.fromRows(rows.map { it.copy(left = 0f) }))
    }

    @Test fun selectedBandMovesToExplicitUserGuide() {
        val mask = FloatArray(200 * 200) { index ->
            val x = index % 200
            val y = index / 200
            val halfWidth = if (y < 100) 25 else 40
            if (x in (100 - halfWidth) until (100 + halfWidth)) 1f else 0f
        }
        assertEquals(0.25f, TrunkBandMeasurement.fromMask(mask, 200, 200, 0.3f)!!.width, 0.005f)
        assertEquals(0.40f, TrunkBandMeasurement.fromMask(mask, 200, 200, 0.7f)!!.width, 0.005f)
        assertNull(TrunkBandMeasurement.fromMask(mask, 200, 200, 0.5f))
    }

    @Test fun rejectsSeparatedStemsInsteadOfJoiningTheirExteriorEdges() {
        val mask = FloatArray(200 * 200) { index ->
            if (index % 200 in 35..75 || index % 200 in 110..150) 1f else 0f
        }
        assertNull(TrunkBandMeasurement.fromMask(mask, 200, 200))
    }

    @Test fun evidenceMustBeConsecutiveFreshAndStable() {
        val tracker = TrunkFrameStability()
        val band = TrunkBandMeasurement.Band(0.35f, 0.65f, 0.5f, emptyList())
        assertEquals(1, tracker.update(band, 100))
        assertEquals(2, tracker.update(band, 150))
        assertEquals(3, tracker.update(band, 200))
        assertEquals(0, tracker.update(null, 250))
        assertEquals(1, tracker.update(band, 300))
        assertEquals(1, tracker.update(band, 901))
        assertEquals(1, tracker.update(band.copy(right = 0.72f), 950))
        tracker.reset()
        assertEquals(1, tracker.update(band, 1000))
    }
}
