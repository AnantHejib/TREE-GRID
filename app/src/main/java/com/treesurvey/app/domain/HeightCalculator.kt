package com.treesurvey.app.domain

import com.treesurvey.app.domain.model.MeasurementResult
import kotlin.math.*

/**
 * Tree height computation — V1.1 (improved tilt compensation)
 *
 * Formula (V1 spec §4.2):
 *   H = D_h × [tan(θ_top) − tan(θ_base)]
 *
 * Improvements over V1.0:
 *   - Roll compensation: corrects horizontal distance when pod is tilted sideways
 *   - IMU offset compensation: applies imuToLaserOffsetDeg from calibration
 *   - Returns uncertainty estimate (±ΔH) based on typical IMU angle error (0.3°)
 *   - Guards against negative height (swapped top/base angles)
 */
object HeightCalculator {

    private const val IMU_ANGLE_ERROR_DEG = 0.3f   // typical ICM-42688-P 1-sigma error

    /**
     * @param slantRangeM       Laser slant range to a clear trunk point (metres).
     * @param rangePitchDeg     Pitch angle at range shot (degrees, +ve = nose up).
     * @param baseAngleDeg      Pitch to tree base (degrees).
     * @param topAngleDeg       Pitch to tree top (degrees).
     * @param rollDeg           Pod roll at range shot — used for horizontal range correction.
     * @param imuOffsetDeg      IMU-to-laser pitch offset from calibration (default 0).
     */
    fun calculate(
        slantRangeM: Float,
        rangePitchDeg: Float,
        baseAngleDeg: Float,
        topAngleDeg: Float,
        rollDeg: Float = 0f,
        imuOffsetDeg: Float = 0f
    ): MeasurementResult.Height {
        require(slantRangeM > 0) { "slantRangeM must be positive" }

        // Apply IMU-to-laser offset to all angles
        val pitchAdj     = rangePitchDeg - imuOffsetDeg
        val baseAdj      = baseAngleDeg  - imuOffsetDeg
        val topAdj       = topAngleDeg   - imuOffsetDeg

        // Horizontal distance: corrected for both pitch and roll
        val pitchRad = Math.toRadians(pitchAdj.toDouble())
        val rollRad  = Math.toRadians(rollDeg.toDouble())
        val horizontalRangeM = (slantRangeM * cos(pitchRad) * cos(rollRad)).toFloat()

        val baseRad = Math.toRadians(baseAdj.toDouble())
        val topRad  = Math.toRadians(topAdj.toDouble())

        val heightM = (horizontalRangeM * (tan(topRad) - tan(baseRad))).toFloat()
            .coerceAtLeast(0f)   // guard against swapped angles

        // Uncertainty propagation: δH ≈ D_h × sec²(θ_top)·δθ + sec²(θ_base)·δθ
        val errRad    = Math.toRadians(IMU_ANGLE_ERROR_DEG.toDouble())
        val secTop    = 1.0 / cos(topRad)
        val secBase   = 1.0 / cos(baseRad)
        val deltaH    = (horizontalRangeM * (secTop * secTop + secBase * secBase) * errRad).toFloat()

        return MeasurementResult.Height(
            heightM          = heightM,
            horizontalRangeM = horizontalRangeM,
            baseAngleDeg     = baseAngleDeg,
            topAngleDeg      = topAngleDeg,
            uncertaintyM     = deltaH
        )
    }
}
