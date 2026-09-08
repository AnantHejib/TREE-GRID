package com.treesurvey.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DbhGeometryTest {
    @Test
    fun cylinderDiameter_matchesKnownGeometry() {
        val result = DbhGeometry.cylinderDiameterCm(
            rangeM = 3f,
            trunkWidthPx = 100f,
            focalLengthPx = 1000f
        )

        assertEquals(31.54f, result, 0.01f)
    }

    @Test
    fun cylinderDiameter_rejectsMissingScaleInputs() {
        assertTrue(DbhGeometry.cylinderDiameterCm(0f, 100f, 1000f).isNaN())
        assertTrue(DbhGeometry.cylinderDiameterCm(3f, 0f, 1000f).isNaN())
        assertTrue(DbhGeometry.cylinderDiameterCm(3f, 100f, 0f).isNaN())
    }

    @Test
    fun focalLength_scalesWithCaptureResolution() {
        assertEquals(1400f, DbhGeometry.scaledFocalLengthPx(2800f, 2592, 1296), 0.001f)
    }

    @Test
    fun estimate_propagatesCameraDistanceAndEdgeUncertainty() {
        val result = DbhGeometry.estimate(
            rangeM = 3f,
            trunkWidthPx = 100f,
            focalLengthPx = 1000f,
            rangeStdM = 0.03f,
            widthStdPx = 1.5f,
            focalStdPx = 5f
        )
        assertEquals(31.54f, result.diameterCm, 0.01f)
        assertTrue(result.uncertaintyCm in 0.3f..1.0f)
        assertTrue(result.angularWidthDeg in 5f..6f)
    }
}
