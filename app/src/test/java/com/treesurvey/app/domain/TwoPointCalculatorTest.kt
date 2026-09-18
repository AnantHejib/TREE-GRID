package com.treesurvey.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

class TwoPointCalculatorTest {

    @Test
    fun widthMode_usesYawAndIgnoresPitch() {
        val halfAngleDeg = Math.toDegrees(atan(0.5 / 5.0)).toFloat()
        val slantDist = Math.sqrt(25.25).toFloat()
        val p1 = TwoPointCalculator.Point(slantDist, pitchDeg = -35f, yawDeg = -halfAngleDeg)
        val p2 = TwoPointCalculator.Point(slantDist, pitchDeg = 42f, yawDeg = halfAngleDeg)

        val result = TwoPointCalculator.calculate(
            p1,
            p2,
            axisMode = TwoPointCalculator.AxisMode.WIDTH_YAW
        )

        assertEquals(1.0f, result.directDistanceM, 0.015f)
        assertEquals(1.0f, result.horizontalDistanceM, 0.015f)
        assertEquals(0.0f, result.verticalHeightM, 0.001f)
    }

    @Test
    fun heightMode_usesPitchAndIgnoresYaw() {
        val halfAngleDeg = Math.toDegrees(atan(0.5 / 5.0)).toFloat()
        val slantDist = Math.sqrt(25.25).toFloat()
        val p1 = TwoPointCalculator.Point(slantDist, pitchDeg = -halfAngleDeg, yawDeg = -70f)
        val p2 = TwoPointCalculator.Point(slantDist, pitchDeg = halfAngleDeg, yawDeg = 55f)

        val result = TwoPointCalculator.calculate(
            p1,
            p2,
            axisMode = TwoPointCalculator.AxisMode.HEIGHT_PITCH
        )

        assertEquals(1.0f, result.directDistanceM, 0.015f)
        assertEquals(1.0f, result.verticalHeightM, 0.015f)
    }

    @Test
    fun orthogonalTargets_matchPythagoreanHypotenuse() {
        // Point 1: 3m directly ahead (pitch=0, yaw=0, roll=0)
        // Point 2: 4m directly above (pitch=90, yaw=0, roll=0)
        // Distance between them should be sqrt(3^2 + 4^2) = 5.0m
        val p1 = TwoPointCalculator.Point(distanceM = 3.0f, pitchDeg = 0f, rollDeg = 0f, yawDeg = 0f)
        val p2 = TwoPointCalculator.Point(distanceM = 4.0f, pitchDeg = 90f, rollDeg = 0f, yawDeg = 0f)

        val result = TwoPointCalculator.calculate(p1, p2)
        assertEquals(5.0f, result.directDistanceM, 0.01f)
        assertEquals(3.0f, result.horizontalDistanceM, 0.01f)
        assertEquals(4.0f, result.verticalHeightM, 0.01f)
        assertTrue(result.uncertaintyM > 0.02f)
    }

    @Test
    fun rollAngle_doesNotCorruptHorizontalDistanceOrAzimuth() {
        // Two points on a horizontal line 1.0m apart at 2.0m distance.
        // Even when device is rolled (banked) by -11°, yaw azimuth and 3D distance
        // MUST NOT be distorted by the roll angle.
        val halfSpan = 0.5
        val distCenter = 2.0
        val halfAngleDeg = Math.toDegrees(atan(halfSpan / distCenter)).toFloat()
        val slantDist = Math.sqrt(distCenter * distCenter + halfSpan * halfSpan).toFloat()

        val p1ZeroRoll = TwoPointCalculator.Point(distanceM = slantDist, pitchDeg = 0f, rollDeg = 0f, yawDeg = -halfAngleDeg)
        val p2ZeroRoll = TwoPointCalculator.Point(distanceM = slantDist, pitchDeg = 0f, rollDeg = 0f, yawDeg = halfAngleDeg)
        val resZeroRoll = TwoPointCalculator.calculate(p1ZeroRoll, p2ZeroRoll)

        val p1Rolled = TwoPointCalculator.Point(distanceM = slantDist, pitchDeg = 0f, rollDeg = -11f, yawDeg = -halfAngleDeg)
        val p2Rolled = TwoPointCalculator.Point(distanceM = slantDist, pitchDeg = 0f, rollDeg = -11f, yawDeg = halfAngleDeg)
        val resRolled = TwoPointCalculator.calculate(p1Rolled, p2Rolled)

        assertEquals(1.0f, resZeroRoll.directDistanceM, 0.01f)
        assertEquals(1.0f, resRolled.directDistanceM, 0.01f)
        assertEquals(resZeroRoll.directDistanceM, resRolled.directDistanceM, 0.001f)
    }

    @Test
    fun horizontalSpan1Meter_atFiveMeters_isAccurate() {
        // Known 1-meter target at 5.0m distance
        val halfSpan = 0.5
        val dist = 5.0
        val halfAngleDeg = Math.toDegrees(atan(halfSpan / dist)).toFloat()
        val slantDist = Math.sqrt(dist * dist + halfSpan * halfSpan).toFloat()

        val p1 = TwoPointCalculator.Point(distanceM = slantDist, pitchDeg = 0f, rollDeg = 0f, yawDeg = -halfAngleDeg)
        val p2 = TwoPointCalculator.Point(distanceM = slantDist, pitchDeg = 0f, rollDeg = 0f, yawDeg = halfAngleDeg)

        val result = TwoPointCalculator.calculate(p1, p2)
        assertEquals(1.0f, result.directDistanceM, 0.015f)
        assertEquals(1.0f, result.horizontalDistanceM, 0.015f)
        assertEquals(0.0f, result.verticalHeightM, 0.01f)
    }

    @Test
    fun affineCorrection_appliesScaleAndOffset() {
        val p1 = TwoPointCalculator.Point(distanceM = 1.0f, pitchDeg = 0f, yawDeg = 0f)
        val p2 = TwoPointCalculator.Point(distanceM = 2.0f, pitchDeg = 0f, yawDeg = 0f)

        // Scale = 1.05, Offset = -0.05
        val result = TwoPointCalculator.calculate(p1, p2, rangeScale = 1.05f, rangeOffsetM = -0.05f)

        // d1 corrected = 1.0 * 1.05 - 0.05 = 1.00m
        // d2 corrected = 2.0 * 1.05 - 0.05 = 2.05m
        // Difference along same line = 1.05m
        assertEquals(1.00f, result.point1DistanceM, 0.001f)
        assertEquals(2.05f, result.point2DistanceM, 0.001f)
        assertEquals(1.05f, result.directDistanceM, 0.01f)
    }
}
