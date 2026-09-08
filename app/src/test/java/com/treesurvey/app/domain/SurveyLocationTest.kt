package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class SurveyLocationTest {
    @Test fun coordinatesRejectNonFiniteAndOutOfBounds() {
        assertFalse(SurveyLocation.validCoordinates(Double.NaN, 73.0))
        assertFalse(SurveyLocation.validCoordinates(91.0, 73.0))
        assertFalse(SurveyLocation.validCoordinates(18.0, Double.POSITIVE_INFINITY))
        assertTrue(SurveyLocation.validCoordinates(0.0, 0.0))
        assertTrue(SurveyLocation.validCoordinates(18.5204, 73.8567))
    }
    @Test fun staleInaccurateAndFutureFixesAreRejected() {
        assertFalse(SurveyLocation.isFresh(121_000_000_000L, 5f))
        assertFalse(SurveyLocation.isFresh(-1, 5f))
        assertFalse(SurveyLocation.isFresh(0, 101f))
        assertFalse(SurveyLocation.isFresh(0, Float.NaN))
        assertTrue(SurveyLocation.isFresh(30_000_000_000L, 8f))
    }
}
