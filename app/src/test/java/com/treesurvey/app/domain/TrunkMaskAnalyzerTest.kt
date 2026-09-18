package com.treesurvey.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TrunkMaskAnalyzerTest {
    @Test
    fun `extracts stable subpixel boundaries from probability mask`() {
        val width = 100
        val height = 80
        val mask = FloatArray(width * height) { 0.03f }
        for (y in 10 until 70) for (x in 30..69) mask[y * width + x] = 0.95f

        val result = assertNotNullResult(
            TrunkMaskAnalyzer.analyzeBand(mask, width, height, 0.5f, 0.2f)
        )
        assertEquals(0.295f, result.leftNormalized, 0.01f)
        assertEquals(0.695f, result.rightNormalized, 0.01f)
        assertEquals(1f, result.coverage, 0.01f)
    }

    @Test
    fun `ignores disconnected background blobs and damaged rows`() {
        val width = 120
        val height = 90
        val mask = FloatArray(width * height) { 0.02f }
        for (y in 12 until 80) {
            if (y !in 42..45) for (x in 39..81) mask[y * width + x] = 0.9f
            for (x in 4..18) mask[y * width + x] = 0.99f
        }

        val result = assertNotNullResult(
            TrunkMaskAnalyzer.analyzeBand(mask, width, height, 0.5f, 0.25f, 0.5f)
        )
        assertEquals(0.325f, result.leftNormalized, 0.015f)
        assertEquals(0.68f, result.rightNormalized, 0.015f)
        assertEquals(43f / 120f, result.rightNormalized - result.leftNormalized, 0.02f)
    }

    private fun assertNotNullResult(result: TrunkMaskAnalyzer.BandEdges?): TrunkMaskAnalyzer.BandEdges {
        assertNotNull(result)
        return result!!
    }
}
