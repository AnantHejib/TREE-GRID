package com.treesurvey.app.domain

import com.treesurvey.app.domain.model.MeasurementResult
import kotlin.math.*

/**
 * 2-Point 3D Distance Calculator based on Pythagoras' theorem in 3D Euclidean space.
 *
 * Converts spherical LiDAR range (d), pitch elevation angle (theta), and roll lateral tilt (phi)
 * into Cartesian coordinates:
 *   X = d * cos(pitch) * sin(roll)
 *   Y = d * cos(pitch) * cos(roll)
 *   Z = d * sin(pitch)
 *
 * Direct Distance:
 *   D_3D = sqrt( (X2 - X1)^2 + (Y2 - Y1)^2 + (Z2 - Z1)^2 )
 *
 * Horizontal Distance:
 *   D_H = sqrt( (X2 - X1)^2 + (Y2 - Y1)^2 )
 *
 * Vertical Height difference:
 *   deltaZ = |Z2 - Z1|
 *
 * Pythagorean verification:
 *   D_3D = sqrt( D_H^2 + deltaZ^2 )
 */
object TwoPointCalculator {

    enum class AxisMode {
        FULL_3D,
        WIDTH_YAW,
        HEIGHT_PITCH
    }

    data class Point(
        val distanceM: Float,
        val pitchDeg: Float,
        val rollDeg: Float = 0f,
        val yawDeg: Float = 0f
    )

    fun calculate(
        p1: Point,
        p2: Point,
        rangeScale: Float = 1.0f,
        rangeOffsetM: Float = 0.0f,
        axisMode: AxisMode = AxisMode.FULL_3D
    ): MeasurementResult.TwoPoint {
        require(p1.distanceM > 0f) { "Point 1 distance must be positive" }
        require(p2.distanceM > 0f) { "Point 2 distance must be positive" }

        // Apply affine range calibration: d_corrected = d_raw * scale + offset
        val d1 = (p1.distanceM * rangeScale + rangeOffsetM).toDouble().coerceAtLeast(0.05)
        val d2 = (p2.distanceM * rangeScale + rangeOffsetM).toDouble().coerceAtLeast(0.05)

        // Width is a horizontal yaw sweep; Height is a vertical pitch sweep.
        // Zeroing the unused axis prevents tilt from changing a width result and
        // horizontal rotation from changing a height result.
        val effectivePitch1 = if (axisMode == AxisMode.WIDTH_YAW) 0f else p1.pitchDeg
        val effectivePitch2 = if (axisMode == AxisMode.WIDTH_YAW) 0f else p2.pitchDeg
        val effectiveYaw1 = if (axisMode == AxisMode.HEIGHT_PITCH) 0f else p1.yawDeg
        val effectiveYaw2 = if (axisMode == AxisMode.HEIGHT_PITCH) 0f else p2.yawDeg

        val p1PitchRad = Math.toRadians(effectivePitch1.toDouble())
        val p2PitchRad = Math.toRadians(effectivePitch2.toDouble())

        // Azimuth is purely yaw (horizontal compass/azimuth angle).
        // Roll is body lateral bank and MUST NOT be added to azimuth.
        val az1Rad = Math.toRadians(effectiveYaw1.toDouble())
        val az2Rad = Math.toRadians(effectiveYaw2.toDouble())

        // 3D Cartesian coordinates from sensor origin:
        // Lateral East (X), Depth North (Y), Vertical elevation (Z)
        val x1 = d1 * cos(p1PitchRad) * sin(az1Rad)
        val y1 = d1 * cos(p1PitchRad) * cos(az1Rad)
        val z1 = d1 * sin(p1PitchRad)

        val x2 = d2 * cos(p2PitchRad) * sin(az2Rad)
        val y2 = d2 * cos(p2PitchRad) * cos(az2Rad)
        val z2 = d2 * sin(p2PitchRad)

        val dx = x2 - x1
        val dy = y2 - y1
        val dz = z2 - z1

        // Horizontal ground displacement
        val dHoriz = sqrt(dx * dx + dy * dy).toFloat()
        // Vertical height difference
        val dZ = abs(dz).toFloat()
        // Pythagorean 3D Euclidean distance
        val d3DCartesian = sqrt(dx * dx + dy * dy + dz * dz)

        // Spherical Law of Cosines cross-verification:
        // cos(gamma) = sin(p1)*sin(p2) + cos(p1)*cos(p2)*cos(az2 - az1)
        val cosGamma = (sin(p1PitchRad) * sin(p2PitchRad) +
            cos(p1PitchRad) * cos(p2PitchRad) * cos(az2Rad - az1Rad)).coerceIn(-1.0, 1.0)
        val gammaRad = acos(cosGamma)
        val d3DSpherical = sqrt(max(0.0, d1 * d1 + d2 * d2 - 2.0 * d1 * d2 * cosGamma))

        val d3DFinal = ((d3DCartesian + d3DSpherical) / 2.0).toFloat()
        val pitchDelta = abs(effectivePitch2 - effectivePitch1)

        // Rigorous Gaussian Uncertainty Propagation:
        // TSD20 published 1-sigma: at least 0.05m below 5m, 1% from 5-20m.
        val sigmaD1 = maxOf(0.05, d1 * 0.01)
        val sigmaD2 = maxOf(0.05, d2 * 0.01)
        // MPU6886 calibrated angular uncertainty ~0.4 deg = 0.007 rad
        val sigmaAngleRad = Math.toRadians(0.4)
        val sigmaGamma = sqrt(2.0) * sigmaAngleRad

        val dSafe = max(d3DFinal.toDouble(), 0.01)
        val dD_dd1 = (d1 - d2 * cosGamma) / dSafe
        val dD_dd2 = (d2 - d1 * cosGamma) / dSafe
        val dD_dGamma = (d1 * d2 * sin(gammaRad)) / dSafe

        val varD = (dD_dd1 * dD_dd1 * sigmaD1 * sigmaD1) +
                   (dD_dd2 * dD_dd2 * sigmaD2 * sigmaD2) +
                   (dD_dGamma * dD_dGamma * sigmaGamma * sigmaGamma)
        val propagatedUncertaintyM = sqrt(max(0.0001, varD)).toFloat()

        return MeasurementResult.TwoPoint(
            directDistanceM = d3DFinal,
            horizontalDistanceM = dHoriz,
            verticalHeightM = dZ,
            point1DistanceM = d1.toFloat(),
            point1PitchDeg = p1.pitchDeg,
            point1RollDeg = p1.rollDeg,
            point2DistanceM = d2.toFloat(),
            point2PitchDeg = p2.pitchDeg,
            point2RollDeg = p2.rollDeg,
            pitchDeltaDeg = pitchDelta,
            uncertaintyM = propagatedUncertaintyM
        )
    }
}
