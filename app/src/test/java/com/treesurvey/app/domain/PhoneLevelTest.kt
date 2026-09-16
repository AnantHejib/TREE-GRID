package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class PhoneLevelTest {
    @Test fun uprightCameraIsLevelButUpwardAimAndRollAreRejected() {
        assertTrue(PhoneLevel.fromGravity(0f,9.81f,0f)!!.isLevel)
        assertFalse(PhoneLevel.fromGravity(0f,9.2f,3f)!!.isLevel)
        assertFalse(PhoneLevel.fromGravity(2f,9.5f,0f)!!.isLevel)
        assertNull(PhoneLevel.fromGravity(0f,0f,0f))
        assertNull(PhoneLevel.fromGravity(Float.NaN,9f,0f))
    }
}
