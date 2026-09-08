package com.treesurvey.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class TrunkAlignmentTest {
    @Test
    fun noDetection_requiresTrunk() {
        assertEquals(TrunkAlignment.NO_TRUNK, TrunkAlignment.fromNormalizedCenter(null))
    }

    @Test
    fun trunkLeft_requestsCameraLeft() {
        assertEquals(TrunkAlignment.MOVE_LEFT, TrunkAlignment.fromNormalizedCenter(0.30f))
    }

    @Test
    fun trunkRight_requestsCameraRight() {
        assertEquals(TrunkAlignment.MOVE_RIGHT, TrunkAlignment.fromNormalizedCenter(0.72f))
    }

    @Test
    fun centerTolerance_isAccepted() {
        assertEquals(TrunkAlignment.CENTERED, TrunkAlignment.fromNormalizedCenter(0.45f))
        assertEquals(TrunkAlignment.CENTERED, TrunkAlignment.fromNormalizedCenter(0.55f))
    }
}
