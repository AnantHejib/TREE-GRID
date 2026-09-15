package com.treesurvey.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DbhCaptureValidatorTest {
    @Test fun acceptsNormalCameraXCroppingDifference() {
        assertTrue(DbhCaptureValidator.accepts(0.62f, 0.30f, 0.43f))
    }

    @Test fun rejectsMajorSceneChange() {
        assertFalse(DbhCaptureValidator.accepts(0.80f, 0.24f, 0.42f))
    }

    @Test fun rejectsWeakOrInvalidDetection() {
        assertFalse(DbhCaptureValidator.accepts(0.47f, 0.30f, 0.31f))
        assertFalse(DbhCaptureValidator.accepts(Float.NaN, 0.30f, 0.31f))
        assertFalse(DbhCaptureValidator.accepts(0.80f, 0f, 0.31f))
    }
}
