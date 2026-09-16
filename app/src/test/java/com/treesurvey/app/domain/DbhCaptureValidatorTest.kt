package com.treesurvey.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DbhCaptureValidatorTest {
    @Test fun acceptsSmallSameViewportVariation() {
        assertTrue(DbhCaptureValidator.accepts(0.62f, 0.30f, 0.32f, 0.48f, 0.50f))
    }

    @Test fun rejectsCropMismatchInsteadOfHidingItWithTolerance() {
        assertFalse(DbhCaptureValidator.accepts(0.62f, 0.30f, 0.43f))
    }

    @Test fun rejectsDifferentTreeWithSameWidth() {
        assertFalse(DbhCaptureValidator.accepts(0.90f, 0.30f, 0.30f, 0.42f, 0.58f))
    }

    @Test fun rejectsMajorSceneChange() {
        assertFalse(DbhCaptureValidator.accepts(0.80f, 0.24f, 0.42f))
    }

    @Test fun rejectsWeakOrInvalidDetection() {
        assertFalse(DbhCaptureValidator.accepts(0.47f, 0.30f, 0.31f))
        assertFalse(DbhCaptureValidator.accepts(Float.NaN, 0.30f, 0.31f))
        assertFalse(DbhCaptureValidator.accepts(0.80f, 0f, 0.31f))
        assertFalse(DbhCaptureValidator.accepts(0.80f, 0.30f, Float.POSITIVE_INFINITY))
        assertFalse(DbhCaptureValidator.accepts(0.80f, 0.30f, 0.31f, Float.NaN, 0.5f))
    }
}
