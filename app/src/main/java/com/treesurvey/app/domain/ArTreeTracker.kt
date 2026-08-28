package com.treesurvey.app.domain

import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.*

/**
 * Real-time AR/VR 3D spatial computation engine for Tree Trunk & Main Branch tracking.
 *
 * Computes:
 *  1. 3D Spatial Cylinder mesh points (top/bottom ellipse rings, vertical contour ribs)
 *  2. Diameter at target height/depth from camera focal length & pixel span
 *  3. Branch inclination vector, angle from vertical, and length
 *  4. Stem volume estimation: V = π · (d/2)² · L
 */
object ArTreeTracker {

    /**
     * Tracking target mode: Main Trunk (vertical DBH) or Main Branch (angled limb).
     */
    enum class TargetMode {
        TRUNK_DBH,
        MAIN_BRANCH
    }

    /**
     * 3D Spatial Cylinder wireframe data for AR rendering.
     */
    data class ArCylinderMesh(
        val topCenter: PointF,
        val bottomCenter: PointF,
        val topRadiusX: Float,
        val topRadiusY: Float,
        val bottomRadiusX: Float,
        val bottomRadiusY: Float,
        val angleDeg: Float,
        val ribs: List<Pair<PointF, PointF>>,
        val contourRings: List<List<PointF>>
    )

    /**
     * Real-time calculation output for the AR HUD.
     */
    data class ArMeasurement(
        val targetMode: TargetMode,
        val diameterCm: Float,
        val branchAngleDeg: Float,
        val estimatedDistanceM: Float,
        val lengthM: Float,
        val volumeM3: Float,
        val confidencePercent: Int,
        val mesh: ArCylinderMesh?
    )

    /**
     * Compute real-time AR 3D cylinder wireframe and measurements from user pins or auto-detected bounds.
     *
     * @param pStart Base anchor point (screen coordinates in pixels)
     * @param pEnd Top anchor point (screen coordinates in pixels)
     * @param caliperWidthPx Width of trunk/branch in screen pixels
     * @param estimatedRangeM Estimated distance to tree in meters (from sensor or AR focal scale)
     * @param phoneFocalLengthPx Camera focal length in pixels (typical ~1400-1800 on phone camera)
     * @param targetMode TRUNK_DBH or MAIN_BRANCH
     */
    fun computeArTracking(
        pStart: PointF,
        pEnd: PointF,
        caliperWidthPx: Float,
        estimatedRangeM: Float,
        phoneFocalLengthPx: Float,
        targetMode: TargetMode
    ): ArMeasurement {
        val dx = pEnd.x - pStart.x
        val dy = pEnd.y - pStart.y
        val lengthPx = sqrt(dx * dx + dy * dy).coerceAtLeast(10f)

        // Angle from vertical (0° = vertical upright trunk)
        val angleRad = atan2(dx.toDouble(), -dy.toDouble())
        val angleDeg = Math.toDegrees(angleRad).toFloat()

        // Diameter calculation using optical perspective: d = (widthPx * rangeM) / fx
        // with cylinder front-surface curvature correction
        val alpha = atan((caliperWidthPx / 2f) / phoneFocalLengthPx)
        val sinA = sin(alpha)
        val radiusM = (estimatedRangeM * sinA / (1f - sinA)).coerceAtLeast(0.01f)
        val diameterCm = (2f * radiusM * 100f).coerceIn(1f, 500f)

        // Real-world stem length in meters
        val lengthM = (lengthPx * estimatedRangeM / phoneFocalLengthPx).coerceAtLeast(0.1f)

        // Estimated wood volume (m³): cylinder volume V = π * r² * L
        val volumeM3 = (Math.PI * radiusM * radiusM * lengthM).toFloat()

        // Generate 3D spatial cylinder mesh (rings + ribs)
        val mesh = generateCylinderMesh(pStart, pEnd, caliperWidthPx / 2f, angleRad.toFloat())

        // Confidence heuristic based on geometry validity
        val confidence = when {
            caliperWidthPx < 15f -> 45
            caliperWidthPx > 600f -> 50
            lengthPx < 50f -> 60
            else -> 92
        }

        return ArMeasurement(
            targetMode = targetMode,
            diameterCm = diameterCm,
            branchAngleDeg = abs(angleDeg),
            estimatedDistanceM = estimatedRangeM,
            lengthM = lengthM,
            volumeM3 = volumeM3,
            confidencePercent = confidence,
            mesh = mesh
        )
    }

    /**
     * Generate 3D-perspective ellipses and contour ribs along the cylinder vector.
     */
    private fun generateCylinderMesh(
        pStart: PointF,
        pEnd: PointF,
        radiusPx: Float,
        angleRad: Float
    ): ArCylinderMesh {
        val perpAngle = angleRad + (Math.PI / 2.0).toFloat()
        val cosP = cos(perpAngle)
        val sinP = sin(perpAngle)

        // Semi-axes for 3D perspective tilt
        val rX = radiusPx
        val rY = radiusPx * 0.35f // Perspective foreshortening for ellipse

        val ribs = mutableListOf<Pair<PointF, PointF>>()

        // 4 longitudinal ribs along cylinder sides
        for (side in floatArrayOf(-1f, 1f)) {
            val offsetStartX = side * rX * cosP
            val offsetStartY = side * rX * sinP
            val ribStart = PointF(pStart.x + offsetStartX, pStart.y + offsetStartY)
            val ribEnd = PointF(pEnd.x + offsetStartX, pEnd.y + offsetStartY)
            ribs.add(Pair(ribStart, ribEnd))
        }

        // Generate 5 intermediate cross-section contour rings
        val contourRings = mutableListOf<List<PointF>>()
        val ringCount = 5
        val pointsPerRing = 16

        for (i in 0..ringCount) {
            val t = i.toFloat() / ringCount
            val cx = pStart.x + (pEnd.x - pStart.x) * t
            val cy = pStart.y + (pEnd.y - pStart.y) * t

            val ringPoints = mutableListOf<PointF>()
            for (step in 0 until pointsPerRing) {
                val theta = (step.toFloat() / pointsPerRing) * 2f * Math.PI.toFloat()
                val ex = rX * cos(theta)
                val ey = rY * sin(theta)

                // Rotate ellipse to align with cylinder orientation
                val rotX = ex * cos(angleRad) - ey * sin(angleRad)
                val rotY = ex * sin(angleRad) + ey * cos(angleRad)

                ringPoints.add(PointF(cx + rotX, cy + rotY))
            }
            contourRings.add(ringPoints)
        }

        return ArCylinderMesh(
            topCenter = pEnd,
            bottomCenter = pStart,
            topRadiusX = rX,
            topRadiusY = rY,
            bottomRadiusX = rX,
            bottomRadiusY = rY,
            angleDeg = Math.toDegrees(angleRad.toDouble()).toFloat(),
            ribs = ribs,
            contourRings = contourRings
        )
    }
}
