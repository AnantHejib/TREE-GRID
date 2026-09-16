package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class DbhBandEstimatorTest {
    private fun rows(width: (Int) -> Float = { 100f }, center: (Int) -> Float = { 200f }) = (70..130).map {
        DbhBandEstimator.Row(it, center(it) - width(it) / 2, center(it) + width(it) / 2)
    }

    @Test fun straightTrunkMeasuresAtMarkedRow() {
        val result = DbhBandEstimator.estimate(rows(center = { 200f + (it - 100) * 0.1f }), 70, 130, 100)!!
        assertEquals(150f, result.left, 0.001f)
        assertEquals(250f, result.right, 0.001f)
        assertEquals(61, result.validRows)
        assertEquals(1f, result.widthStdPx, 0f)
    }

    @Test fun rejectsSparsePatchEvenIfRowsAgree() {
        assertNull(DbhBandEstimator.estimate(rows().filter { it.y in 80..120 }, 70, 130, 100))
        assertNull(DbhBandEstimator.estimate(rows().filter { it.y % 3 == 0 }, 70, 130, 100))
    }

    @Test fun rejectsLeaningAndForkingBand() {
        assertNull(DbhBandEstimator.estimate(rows(center = { 200f + (it - 100) * 0.3f }), 70, 130, 100))
        assertNull(DbhBandEstimator.estimate(rows(width = { 100f + (it - 100) * 0.5f }), 70, 130, 100))
    }

    @Test fun rejectsUnstableEdgesWithoutReportingConfidenceAsPrecision() {
        assertNull(DbhBandEstimator.estimate(rows(width = { if (it % 2 == 0) 80f else 120f }), 70, 130, 100))
    }

    @Test fun measuredSpreadSurvivesManyCorrelatedRows() {
        val result = DbhBandEstimator.estimate(rows(width = { if (it % 2 == 0) 99f else 102f }), 70, 130, 100)!!
        assertTrue(result.widthStdPx >= 1.4f)
    }

    @Test fun rejectsSingleBoundaryAndDuplicateEvidence() {
        assertNull(DbhBandEstimator.estimate(rows(width = { -10f }), 70, 130, 100))
        assertNull(DbhBandEstimator.estimate(List(61) { DbhBandEstimator.Row(100, 150f, 250f) }, 70, 130, 100))
    }

    @Test fun smallNumberOfOutlierRowsDoesNotMoveAcceptedEdges() {
        val values = rows().map { if (it.y in 90..94) it.copy(right = 290f) else it }
        val result = DbhBandEstimator.estimate(values, 70, 130, 100)!!
        assertEquals(100f, result.right - result.left, 0.001f)
        assertEquals(56, result.validRows)
    }
}
