package com.treesurvey.app.domain

import com.treesurvey.app.domain.model.MeasurementResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.tan

class DbhRejectionGatesTest {

    object DbhGateChecker {
        /**
         * Checks whether pitch and roll are within allowable laser zero tolerances.
         */
        fun isPoseAcceptable(pitchDeg: Float, rollDeg: Float): Boolean {
            return Math.abs(pitchDeg) <= 12f && Math.abs(rollDeg) <= 8f
        }

        /**
         * Checks whether the full 3.4° TSD20 beam cone lies entirely inside the trunk edges.
         */
        fun isBeamFootprintInsideTrunk(
            boresightX: Float,
            focalLengthPx: Float,
            leftEdgePx: Int,
            rightEdgePx: Int
        ): Boolean {
            val beamHalfAngleRad = Math.toRadians(1.7)
            val beamRadiusPx = (focalLengthPx * tan(beamHalfAngleRad)).toFloat()
            val beamLeft = boresightX - beamRadiusPx
            val beamRight = boresightX + beamRadiusPx
            return beamLeft >= leftEdgePx && beamRight <= rightEdgePx
        }

        /**
         * Validates measurement band width consistency across rows.
         */
        fun isWidthConsistent(medianWidthPx: Float, stdDevPx: Float): Boolean {
            if (medianWidthPx <= 0f) return false
            return (stdDevPx / medianWidthPx) <= 0.22f
        }
    }

    @Test
    fun extremePoseFromFieldCapture_isRejected() {
        // Field capture evidence reported pitch near 74.7° and roll near -10.7°
        assertFalse(DbhGateChecker.isPoseAcceptable(74.7f, -10.7f))
        assertFalse(DbhGateChecker.isPoseAcceptable(15.0f, 0.0f))
        assertFalse(DbhGateChecker.isPoseAcceptable(0.0f, -9.5f))

        // Normal level poses must pass
        assertTrue(DbhGateChecker.isPoseAcceptable(0.0f, 0.0f))
        assertTrue(DbhGateChecker.isPoseAcceptable(11.8f, 7.5f))
        assertTrue(DbhGateChecker.isPoseAcceptable(-11.5f, -7.8f))
    }

    @Test
    fun beamFootprint_spillingPastBarkEdge_isRejected() {
        val focalLengthPx = 1000f
        // 3.4° full cone -> 1.7° half cone -> tan(1.7°) ≈ 0.02968 -> beamRadius ≈ 29.7 px
        val boresightX = 500f

        // Trunk 1: Left=485, Right=550. Beam left is 500 - 29.7 = 470.3 < 485 (spills past left edge onto background)
        assertFalse(
            DbhGateChecker.isBeamFootprintInsideTrunk(
                boresightX = boresightX,
                focalLengthPx = focalLengthPx,
                leftEdgePx = 485,
                rightEdgePx = 550
            )
        )

        // Trunk 2: Left=420, Right=580. Beam is [470.3, 529.7] strictly inside [420, 580]
        assertTrue(
            DbhGateChecker.isBeamFootprintInsideTrunk(
                boresightX = boresightX,
                focalLengthPx = focalLengthPx,
                leftEdgePx = 420,
                rightEdgePx = 580
            )
        )
    }

    @Test
    fun widthConsistency_rejectsSplitStemsAndWallLeakage() {
        // Stable trunk: median 120px, stdDev 6px (ratio 0.05) -> Accept
        assertTrue(DbhGateChecker.isWidthConsistent(120f, 6f))

        // Fork / Wall leakage: median 120px, stdDev 35px (ratio 0.29 > 0.22) -> Reject
        assertFalse(DbhGateChecker.isWidthConsistent(120f, 35f))
    }
}
