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
     * @param confidencePercent Percentage of band rows with consistent boundaries, not accuracy probability.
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
        val validEdgeRows: Int = 0,
        val sampledEdgeRows: Int = 0,
        val widthSpreadPx: Float = 0f,
        val assumedRangeStdM: Float = 0f,
        val assumedFocalRelativeStd: Float = 0f,
        val measurementHeightConfirmed: Boolean = false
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

    /** Processing failed — carries a human-readable reason. */
    data class Error(val reason: String) : MeasurementResult()
}
