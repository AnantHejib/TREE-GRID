package com.treesurvey.app.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Adaptive colour evidence for one already-localised trunk.
 *
 * A fixed "brown bark" range is deliberately avoided: bark, moss, shadows and
 * camera white balance vary too much. The profile is learned from the inner
 * part of the detector proposal and is used only to support geometric edges.
 */
object HsvTrunkRefiner {
    data class Profile(
        val hueDeg: Float,
        val saturation: Float,
        val value: Float,
        val hueTolerance: Float,
        val saturationTolerance: Float,
        val valueTolerance: Float,
        val reliability: Float
    )

    data class Evidence(val profile: Profile, val likelihood: FloatArray)

    data class ValidatedBounds(
        val left: Int,
        val right: Int,
        val contrast: Float
    )

    fun buildEvidence(
        argb: IntArray,
        width: Int,
        height: Int,
        proposalLeft: Int,
        proposalRight: Int,
        rowFrom: Int,
        rowTo: Int
    ): Evidence? {
        if (width < 8 || height < 3 || argb.size != width * height) return null
        if (proposalLeft !in 0 until width || proposalRight !in 1..width || proposalRight - proposalLeft < 6) return null

        val inset = max(2, ((proposalRight - proposalLeft) * 0.22f).toInt())
        val xFrom = (proposalLeft + inset).coerceAtMost(proposalRight - 2)
        val xTo = (proposalRight - inset).coerceAtLeast(xFrom + 1)
        val yFrom = rowFrom.coerceIn(0, height - 1)
        val yTo = rowTo.coerceIn(yFrom + 1, height)
        val samples = ArrayList<FloatArray>()
        val stride = max(1, (xTo - xFrom) / 24)
        for (y in yFrom until yTo step 2) for (x in xFrom until xTo step stride) {
            samples += rgbToHsv(argb[y * width + x])
        }
        if (samples.size < 12) return null

        // Circular hue mean prevents red hues near 0/360 from averaging to cyan.
        var sinSum = 0.0
        var cosSum = 0.0
        for (hsv in samples) {
            val weight = max(0.08f, hsv[1]).toDouble()
            val radians = Math.toRadians(hsv[0].toDouble())
            sinSum += sin(radians) * weight
            cosSum += cos(radians) * weight
        }
        val hue = ((Math.toDegrees(atan2(sinSum, cosSum)) + 360.0) % 360.0).toFloat()
        val saturation = median(samples.map { it[1] })
        val value = median(samples.map { it[2] })
        val hueMad = median(samples.map { hueDistance(it[0], hue) })
        val saturationMad = median(samples.map { abs(it[1] - saturation) })
        val valueMad = median(samples.map { abs(it[2] - value) })
        val hueTolerance = (18f + 2.5f * hueMad).coerceIn(18f, 70f)
        val saturationTolerance = (0.12f + 2.5f * saturationMad).coerceIn(0.14f, 0.45f)
        val valueTolerance = (0.14f + 2.5f * valueMad).coerceIn(0.16f, 0.48f)
        val spread = (hueMad / 70f + saturationMad / 0.45f + valueMad / 0.48f) / 3f
        val reliability = (1f - spread).coerceIn(0f, 1f)
        val profile = Profile(hue, saturation, value, hueTolerance, saturationTolerance, valueTolerance, reliability)
        val likelihood = FloatArray(argb.size) { similarity(rgbToHsv(argb[it]), profile) }
        return Evidence(profile, likelihood)
    }

    fun similarity(hsv: FloatArray, profile: Profile): Float {
        // Hue carries little information for grey/low-saturation bark.
        val hueWeight = minOf(hsv[1], profile.saturation).coerceIn(0f, 0.45f) / 0.45f
        val hueScore = 1f - (hueDistance(hsv[0], profile.hueDeg) / profile.hueTolerance).coerceIn(0f, 1f)
        val saturationScore = 1f - (abs(hsv[1] - profile.saturation) / profile.saturationTolerance).coerceIn(0f, 1f)
        val valueScore = 1f - (abs(hsv[2] - profile.value) / profile.valueTolerance).coerceIn(0f, 1f)
        return ((hueScore * 0.35f * hueWeight) + saturationScore * 0.25f + valueScore * 0.40f +
            0.35f * (1f - hueWeight)).coerceIn(0f, 1f)
    }

    /** Estimates the colour-consistent span around the proposal centre. */
    fun estimateBounds(
        likelihood: FloatArray,
        width: Int,
        height: Int,
        rowFrom: Int,
        rowTo: Int,
        centreX: Int,
        searchLeft: Int = 0,
        searchRight: Int = width - 1
    ): Pair<Int, Int>? {
        if (width < 3 || height < 1 || likelihood.size != width * height) return null
        val from = rowFrom.coerceIn(0, height - 1)
        val to = rowTo.coerceIn(from + 1, height)
        val scores = FloatArray(width)
        for (x in 0 until width) {
            var sum = 0f
            for (y in from until to) sum += likelihood[y * width + x]
            scores[x] = sum / (to - from)
        }
        val allowedLeft = searchLeft.coerceIn(1, width - 2)
        val allowedRight = searchRight.coerceIn(allowedLeft + 1, width - 1)
        val centre = centreX.coerceIn(allowedLeft, allowedRight - 1)
        val centreScore = scores.slice((centre - 2).coerceAtLeast(0)..(centre + 2).coerceAtMost(width - 1)).average().toFloat()
        if (centreScore < 0.42f) return null
        val threshold = (centreScore * 0.62f).coerceIn(0.42f, 0.68f)
        var left = centre
        var gaps = 0
        while (left > allowedLeft && gaps < 2) {
            left--
            gaps = if (scores[left] < threshold) gaps + 1 else 0
        }
        var right = centre
        gaps = 0
        while (right < allowedRight && gaps < 2) {
            right++
            gaps = if (scores[right] < threshold) gaps + 1 else 0
        }
        left = (left + 1).coerceAtMost(centre - 1)
        right = (right - 1).coerceAtLeast(centre + 1)
        return if (right - left >= 4) left to right else null
    }

    /** Accepts a colour span only when bark-like pixels are stronger inside both
     * boundaries than immediately outside them. This rejects screen frames,
     * poles, walls, and other long vertical luminance edges. */
    fun validateBounds(
        likelihood: FloatArray,
        width: Int,
        height: Int,
        rowFrom: Int,
        rowTo: Int,
        centreX: Int,
        searchLeft: Int,
        searchRight: Int,
        minimumContrast: Float = 0.10f
    ): ValidatedBounds? {
        val bounds = estimateBounds(likelihood, width, height, rowFrom, rowTo, centreX, searchLeft, searchRight)
            ?: return null
        val from = rowFrom.coerceIn(0, height - 1)
        val to = rowTo.coerceIn(from + 1, height)
        val inset = max(1, (bounds.second - bounds.first) / 14)
        var inside = 0f
        var outside = 0f
        var samples = 0
        for (y in from until to) {
            val offset = y * width
            inside += likelihood[offset + (bounds.first + inset).coerceAtMost(width - 1)]
            inside += likelihood[offset + (bounds.second - inset).coerceAtLeast(0)]
            outside += likelihood[offset + (bounds.first - inset).coerceAtLeast(0)]
            outside += likelihood[offset + (bounds.second + inset).coerceAtMost(width - 1)]
            samples += 2
        }
        if (samples == 0) return null
        val contrast = inside / samples - outside / samples
        return if (contrast >= minimumContrast) ValidatedBounds(bounds.first, bounds.second, contrast) else null
    }

    fun rgbToHsv(argb: Int): FloatArray {
        val r = ((argb ushr 16) and 0xff) / 255f
        val g = ((argb ushr 8) and 0xff) / 255f
        val b = (argb and 0xff) / 255f
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        val hue = when {
            delta == 0f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return floatArrayOf(hue, if (maxC == 0f) 0f else delta / maxC, maxC)
    }

    private fun hueDistance(a: Float, b: Float): Float {
        val direct = abs(a - b) % 360f
        return minOf(direct, 360f - direct)
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2f else sorted[middle]
    }
}
