package com.treesurvey.app.domain

import com.treesurvey.app.domain.model.MeasurementResult
import kotlin.math.*

/**
 * Crown width computation — V1.1 (improved chord-arc correction)
 *
 * V1.0 formula:   W = 2·D·tan(Δ/2)    [tangent approximation]
 *
 * V1.1 improvement — chord formula:
 *   W = 2·D·sin(Δ/2)    for angles < 30° the difference is < 0.2%
 *   For Δ > 20°, we use the exact formula:
 *   W = √(L² + R² − 2·L·R·cos(Δ))    where L = R = D (isoceles triangle)
 *   Simplifies to: W = 2·D·sin(Δ/2)
 *
 * The full chord approach (2·D·sin(Δ/2)) is used for all cases.
 *
 * Additional improvements:
 *   - Tilt correction: if pod has known pitch, corrects distance for slope
 *   - Negative sweep guard (left/right swapped)
 *   - Uncertainty estimate based on gyro integration drift
 */
object CrownCalculator {

    private const val GYRO_ANGLE_ERROR_DEG = 0.5f   // V1 yaw integration 1-sigma

    /**
     * @param distanceM     Locked horizontal distance to the trunk (metres).
     * @param leftAngleDeg  Horizontal angle to left crown edge (degrees).
     * @param rightAngleDeg Horizontal angle to right crown edge (degrees).
     * @param pitchDeg      Pod pitch at distance lock — used to get true horizontal D.
     *                      If 0 (default) no correction is applied.
     */
    fun calculate(
        distanceM: Float,
        leftAngleDeg: Float,
        rightAngleDeg: Float,
        pitchDeg: Float = 0f
    ): MeasurementResult.Crown {
        require(distanceM > 0) { "distanceM must be positive" }

        // Correct slant distance to horizontal if pitch is known
        val horizontalD = if (pitchDeg != 0f)
            (distanceM * cos(Math.toRadians(pitchDeg.toDouble()))).toFloat()
        else distanceM

        // Ensure left < right (handle operator sweeping right-to-left)
        val lo = minOf(leftAngleDeg, rightAngleDeg)
        val hi = maxOf(leftAngleDeg, rightAngleDeg)
        val deltaRad = Math.toRadians((hi - lo).toDouble())

        // Chord formula: W = 2·D·sin(Δ/2)
        val crownWidthM = (2.0 * horizontalD * sin(deltaRad / 2.0)).toFloat()

        // Uncertainty: δW ≈ 2·D·cos(Δ/2)·δΔ
        val errRad  = Math.toRadians(GYRO_ANGLE_ERROR_DEG.toDouble())
        val deltaW  = (2.0 * horizontalD * cos(deltaRad / 2.0) * errRad).toFloat()

        return MeasurementResult.Crown(
            crownWidthM  = crownWidthM.coerceAtLeast(0f),
            distanceM    = horizontalD,
            leftAngleDeg = lo,
            rightAngleDeg = hi,
            uncertaintyM = deltaW
        )
    }
}
