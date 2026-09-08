package com.treesurvey.app.domain

/** Horizontal camera guidance derived from a normalized detected-trunk centre. */
enum class TrunkAlignment(val guidance: String) {
    NO_TRUNK("Aim at one clear tree trunk"),
    MOVE_LEFT("Move camera left"),
    MOVE_RIGHT("Move camera right"),
    CENTERED("Trunk centered - hold steady");

    companion object {
        private const val CENTER_X = 0.5f
        private const val CENTER_TOLERANCE = 0.06f

        fun fromNormalizedCenter(centerX: Float?): TrunkAlignment = when {
            centerX == null || !centerX.isFinite() -> NO_TRUNK
            centerX < CENTER_X - CENTER_TOLERANCE -> MOVE_LEFT
            centerX > CENTER_X + CENTER_TOLERANCE -> MOVE_RIGHT
            else -> CENTERED
        }
    }
}
