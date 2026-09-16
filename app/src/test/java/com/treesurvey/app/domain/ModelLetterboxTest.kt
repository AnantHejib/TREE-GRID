package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class ModelLetterboxTest {
    @Test fun portraitAndLandscapeUseCenteredPaddingWithoutStretch() {
        val portrait = ModelLetterbox(600, 1200, 200)
        assertEquals(100, portrait.resizedWidth)
        assertEquals(200, portrait.resizedHeight)
        assertEquals(50, portrait.left)
        assertEquals(0, portrait.top)
        assertEquals(0.375f, portrait.modelX(0.25f), 0.0001f)
        val landscape = ModelLetterbox(1200, 600, 200)
        assertEquals(200, landscape.resizedWidth)
        assertEquals(100, landscape.resizedHeight)
        assertEquals(0, landscape.left)
        assertEquals(50, landscape.top)
        assertEquals(0.625f, landscape.modelY(0.75f), 0.0001f)
    }

    @Test fun portraitMaskRestoresOriginalTrunkWidth() {
        val geometry = ModelLetterbox(600, 1200, 200)
        // Source 30%-70% width maps to model columns 80..119 after letterbox.
        val mask = FloatArray(200 * 200) { if (it % 200 in 80 until 120) 1f else 0f }
        val restored = geometry.restoreMask(mask)
        val band = TrunkBandMeasurement.fromMask(restored, 200, 200)!!
        assertEquals(0.3f, band.left, 0.005f)
        assertEquals(0.7f, band.right, 0.005f)
        assertEquals(0.4f, band.width, 0.005f)
    }

    @Test fun landscapeMaskRemovesPaddingAtAllSourceRows() {
        val geometry = ModelLetterbox(1200, 600, 200)
        val mask = FloatArray(200 * 200) {
            if (it % 200 in 60 until 140 && it / 200 in 50 until 150) 1f else 0f
        }
        val restored = geometry.restoreMask(mask)
        assertEquals(1f, restored[2 * 200 + 100], 0f)
        assertEquals(1f, restored[197 * 200 + 100], 0f)
        assertEquals(0f, restored[100 * 200 + 20], 0f)
    }
}
