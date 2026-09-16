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
        assertTrue(DbhGeometry.cylinderDiameterCm(Float.POSITIVE_INFINITY, 100f, 1000f).isNaN())
        assertTrue(DbhGeometry.cylinderDiameterFromEdgesCm(3f, 100f, 50f, 1000f, 0f).isNaN())
    }

    @Test fun actualPrincipalPointGivesCorrectOffAxisAngularDiameter() {
        // Tangent rays from a 30 cm circle whose centre is 3.15 m from the lens.
        val halfAngle = kotlin.math.asin(0.15 / 3.15)
        val bearing = 0.08
        val left = (700.0 + 1000.0 * kotlin.math.tan(bearing - halfAngle)).toFloat()
        val right = (700.0 + 1000.0 * kotlin.math.tan(bearing + halfAngle)).toFloat()
        assertEquals(30f, DbhGeometry.cylinderDiameterFromEdgesCm(3f, left, right, 1000f, 700f), 0.001f)
    }

    @Test fun cropAndResizeLeaveDiameterUnchangedWhenIntrinsicsAreTransformed() {
        val original = DbhGeometry.cylinderDiameterFromEdgesCm(3f, 410f, 610f, 1500f, 512f)
        val croppedAndScaled = DbhGeometry.cylinderDiameterFromEdgesCm(
            3f, (410f - 100f) * 0.5f, (610f - 100f) * 0.5f, 750f, (512f - 100f) * 0.5f
        )
        assertEquals(original, croppedAndScaled, 0.0001f)
    }

    @Test fun rangeScaleErrorScalesDiameterByTheSameFraction() {
        val expected = DbhGeometry.cylinderDiameterCm(3f, 100f, 1000f)
        assertEquals(expected * 1.05f, DbhGeometry.cylinderDiameterCm(3.15f, 100f, 1000f), 0.0001f)
    }

    @Test fun uncertaintyRejectsMissingInputs() {
        assertTrue(DbhGeometry.estimate(3f, 100f, 1000f, Float.NaN, 1f, 5f).uncertaintyCm.isNaN())
        assertTrue(DbhGeometry.estimate(3f, 100f, 1000f, -1f, 1f, 5f).uncertaintyCm.isNaN())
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
