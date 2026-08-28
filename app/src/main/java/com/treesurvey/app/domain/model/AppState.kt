package com.treesurvey.app.domain.model

/**
 * Core app connectivity states per the V1 spec state machine.
 */
enum class AppState {
    /** No TreePod network or WebSocket. */
    DISCONNECTED,
    /** Android WifiNetworkSpecifier request in progress. */
    CONNECTING,
    /** Handshake received; running hardware preflight checks. */
    CHECKING,
    /** All subsystems healthy; operator can choose a measurement mode. */
    READY,
    /** Trigger committed, measurement_id allocated; sensor capturing. */
    CAPTURING,
    /** Image download or geometry computation in progress. */
    PROCESSING,
    /** A fatal preflight or connection error. */
    ERROR
}

/**
 * Individual preflight check status for each hardware subsystem.
 */
enum class CheckStatus {
    PENDING,
    CHECKING,
    PASS,
    FAIL
}

/**
 * Result of a preflight hardware check.
 */
data class PreflightResult(
    val camera: CheckStatus = CheckStatus.PENDING,
    val rangefinder: CheckStatus = CheckStatus.PENDING,
    val imu: CheckStatus = CheckStatus.PENDING,
    val calibration: CheckStatus = CheckStatus.PENDING,
    val battery: CheckStatus = CheckStatus.PENDING
) {
    val allPassed: Boolean
        get() = camera == CheckStatus.PASS &&
                rangefinder == CheckStatus.PASS &&
                imu == CheckStatus.PASS &&
                calibration == CheckStatus.PASS &&
                battery == CheckStatus.PASS

    val anyFailed: Boolean
        get() = listOf(camera, rangefinder, imu, calibration, battery).any { it == CheckStatus.FAIL }
}
