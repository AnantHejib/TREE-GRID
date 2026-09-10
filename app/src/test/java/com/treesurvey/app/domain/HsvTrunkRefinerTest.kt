package com.treesurvey.app.domain

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HsvTrunkRefinerTest {
    @Test fun adaptiveProfileSeparatesTrunkFromGreenBackground() {
        val width = 80
        val height = 30
        val green = rgb(45, 130, 55)
        val bark = rgb(118, 82, 55)
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            if (x in 25 until 55) bark else green
        }
        val evidence = HsvTrunkRefiner.buildEvidence(pixels, width, height, 25, 55, 5, 25)
        assertNotNull(evidence)
        val result = evidence!!
        assertTrue(result.likelihood[15 * width + 40] > 0.85f)
        assertTrue(result.likelihood[15 * width + 40] > result.likelihood[15 * width + 10] + 0.35f)
        assertTrue(result.profile.reliability > 0.8f)
        val bounds = HsvTrunkRefiner.estimateBounds(result.likelihood, width, height, 5, 25, 40)!!
        assertTrue(bounds.first in 23..27)
        assertTrue(bounds.second in 52..56)
        val validated = HsvTrunkRefiner.validateBounds(result.likelihood, width, height, 5, 25, 40, 15, 65)
        assertNotNull(validated)
        assertTrue(validated!!.contrast > 0.3f)
    }

    @Test fun lowSaturationGreyBarkDoesNotDependOnMeaninglessHue() {
        val profile = HsvTrunkRefiner.Profile(0f, 0.02f, 0.45f, 18f, 0.14f, 0.2f, 1f)
        val greyBlueHue = floatArrayOf(220f, 0.02f, 0.46f)
        assertTrue(HsvTrunkRefiner.similarity(greyBlueHue, profile) > 0.85f)
    }

    @Test fun hueConversionHandlesRedWrapAround() {
        val nearRed = HsvTrunkRefiner.rgbToHsv(rgb(255, 5, 20))
        assertTrue(nearRed[0] > 350f || nearRed[0] < 10f)
    }

    @Test fun uniformRegionCannotPretendToHaveTwoTrunkEdges() {
        val likelihood = FloatArray(80 * 30) { 0.9f }
        val bounds = HsvTrunkRefiner.validateBounds(likelihood, 80, 30, 5, 25, 40, 10, 70)
        assertTrue(bounds == null)
    }

    @Test fun texturedBarkStillProducesValidatedExteriorEdges() {
        val width = 100
        val height = 40
        val background = rgb(80, 125, 70)
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            when {
                x !in 30 until 70 -> background
                (x + y) % 5 == 0 -> rgb(70, 52, 40)
                else -> rgb(145, 112, 82)
            }
        }
        val evidence = HsvTrunkRefiner.buildEvidence(pixels, width, height, 30, 70, 8, 34)
        assertNotNull(evidence)
        val bounds = HsvTrunkRefiner.validateBounds(evidence!!.likelihood, width, height, 8, 34, 50, 15, 85, 0.05f)
        assertNotNull(bounds)
        assertTrue(bounds!!.left in 27..33)
        assertTrue(bounds.right in 67..72)
    }

    private fun rgb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b
}
