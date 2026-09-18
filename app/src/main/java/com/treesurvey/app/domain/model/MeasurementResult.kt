package com.treesurvey.app.domain.model

/**
 * Sealed hierarchy for measurement computation results — V1.1
 */
sealed class MeasurementResult {

    /**
     * DBH result with annotated evidence image.
     *
     * @param dbhCm             Diameter at Breast Height in centimetres.
     * @param rangeM            Laser range to trunk in metres.
     * @param confidencePercent 0–100 confidence (row agreement × mask IoU).
     * @param leftEdgePx        Refined left trunk edge pixel column (original JPEG coords).
     * @param rightEdgePx       Refined right trunk edge pixel column.
     * @param trunkRowPx        Representative pixel row used for the measurement band.
     * @param processedJpegPath App-private path to the annotated undistorted JPEG.
     * @param qualityFlags      Bitmask: 0x01=edgeClip, 0x02=lowConf,
     *                          0x04=multiTrunk, 0x08=estimatedCameraOptics,
     *                          0x10=modelUnavailableOrRejected
     */
    data class Dbh(
        val dbhCm: Float,
        val rangeM: Float,
        val confidencePercent: Int,
        val uncertaintyCm: Float = 0f,
        val leftEdgePx: Int,
        val rightEdgePx: Int,
        val trunkRowPx: Int,
        val processedJpegPath: String,
        val qualityFlags: Int = 0,
        val rawMaskJpegPath: String? = null,
        val pitchDeg: Float = 0f,
        val rollDeg: Float = 0f,
        val bandRowCoveragePercent: Float = 100f,
        val widthSpreadPx: Float = 0f,
        val calibratedRangeUncertaintyM: Float = 0.01f,
        val focalUncertaintyPx: Float = 0f
    ) : MeasurementResult()

    /**
     * Tree height result — V1.1 adds uncertainty.
     *
     * @param heightM           Tree height in metres.
     * @param horizontalRangeM  Roll+pitch-corrected horizontal distance to trunk.
     * @param baseAngleDeg      Pitch angle to tree base (degrees).
     * @param topAngleDeg       Pitch angle to tree top (degrees).
     * @param uncertaintyM      ±1σ height uncertainty from IMU angle error propagation.
     */
    data class Height(
        val heightM: Float,
        val horizontalRangeM: Float,
        val baseAngleDeg: Float,
        val topAngleDeg: Float,
        val uncertaintyM: Float = 0f
    ) : MeasurementResult()

    /**
     * Crown width result — V1.1 adds uncertainty and corrected distance.
     *
     * @param crownWidthM   Crown chord width in metres (exact 2·D·sin(Δ/2) formula).
     * @param distanceM     Pitch-corrected horizontal distance to trunk.
     * @param leftAngleDeg  Horizontal angle to left crown edge (degrees).
     * @param rightAngleDeg Horizontal angle to right crown edge (degrees).
     * @param uncertaintyM  ±1σ width uncertainty from gyro integration drift.
     */
    data class Crown(
        val crownWidthM: Float,
        val distanceM: Float,
        val leftAngleDeg: Float,
        val rightAngleDeg: Float,
        val uncertaintyM: Float = 0f
    ) : MeasurementResult()

    /**
     * 2-Point 3D Distance result using Pythagoras theorem.
     *
     * @param directDistanceM      Direct 3D Euclidean distance (hypotenuse) in metres.
     * @param horizontalDistanceM  Horizontal distance between the two points in metres.
     * @param verticalHeightM      Vertical elevation / height difference in metres.
     * @param point1DistanceM      Point 1 range in metres.
     * @param point1PitchDeg       Point 1 pitch angle in degrees.
     * @param point1RollDeg        Point 1 roll angle in degrees.
     * @param point2DistanceM      Point 2 range in metres.
     * @param point2PitchDeg       Point 2 pitch angle in degrees.
     * @param point2RollDeg        Point 2 roll angle in degrees.
     * @param pitchDeltaDeg        Pitch angle difference in degrees.
     * @param uncertaintyM         Uncertainty estimate in metres.
     */
    data class TwoPoint(
        val directDistanceM: Float,
        val horizontalDistanceM: Float,
        val verticalHeightM: Float,
        val point1DistanceM: Float,
        val point1PitchDeg: Float,
        val point1RollDeg: Float = 0f,
        val point2DistanceM: Float,
        val point2PitchDeg: Float,
        val point2RollDeg: Float = 0f,
        val pitchDeltaDeg: Float = 0f,
        val uncertaintyM: Float = 0f
    ) : MeasurementResult()

    /** Processing failed — carries a human-readable reason. */
    data class Error(val reason: String) : MeasurementResult()
}
