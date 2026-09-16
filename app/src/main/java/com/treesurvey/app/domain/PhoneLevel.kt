package com.treesurvey.app.domain

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/** Portrait camera: optical axis is perpendicular to the screen. */
data class PhoneLevel(val pitchDeg: Float, val rollDeg: Float) {
    val isLevel get() = abs(pitchDeg) <= 5f && abs(rollDeg) <= 5f
    companion object {
        fun fromGravity(x: Float, y: Float, z: Float): PhoneLevel? {
            val norm = sqrt(x*x+y*y+z*z)
            if (!norm.isFinite() || norm !in 7f..12f) return null
            return PhoneLevel(Math.toDegrees(asin((z/norm).coerceIn(-1f,1f)).toDouble()).toFloat(),
                Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat())
        }
    }
}
