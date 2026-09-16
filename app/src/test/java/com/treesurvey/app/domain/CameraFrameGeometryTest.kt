package com.treesurvey.app.domain

import org.junit.Assert.*
import org.junit.Test

class CameraFrameGeometryTest {
    private val sensor = CameraFrameGeometry.Intrinsics(3000f, 3100f, 1980f, 1510f)
    private val matrix = floatArrayOf(0.5f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0f, 1f)

    @Test fun cropAndPortraitRotationPreserveFocalLengthAndPrincipalPoint() {
        val result = CameraFrameGeometry.transform(sensor, matrix, 200, 100, 1600, 1200, 90)!!
        assertEquals(1200, result.width); assertEquals(1600, result.height)
        assertEquals(1550f, result.intrinsics.fx, 0.001f)
        assertEquals(1500f, result.intrinsics.fy, 0.001f)
        assertEquals(545f, result.intrinsics.cx, 0.001f)
        assertEquals(790f, result.intrinsics.cy, 0.001f)
    }

    @Test fun sameSensorCropAtDifferentResolutionsHasSameAngularScale() {
        val preview = CameraFrameGeometry.transform(sensor, matrix, 200, 100, 1600, 1200, 90)!!
        val capture = CameraFrameGeometry.transform(sensor,
            floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f), 400,200,3200,2400,90)!!
        assertEquals(preview.intrinsics.fx / preview.width, capture.intrinsics.fx / capture.width, 1e-6f)
        assertEquals(preview.intrinsics.cx / preview.width, capture.intrinsics.cx / capture.width, 1e-6f)
    }

    @Test fun otherRotationsAndNonCenteredCropAreHandled() {
        val normal = CameraFrameGeometry.transform(sensor,matrix,200,100,1600,1200,0)!!
        val flipped = CameraFrameGeometry.transform(sensor,matrix,200,100,1600,1200,180)!!
        val reverse = CameraFrameGeometry.transform(sensor,matrix,200,100,1600,1200,270)!!
        assertEquals(790f, normal.intrinsics.cx, 0.001f)
        assertEquals(810f, flipped.intrinsics.cx, 0.001f)
        assertEquals(655f, reverse.intrinsics.cx, 0.001f)
        assertEquals(810f, reverse.intrinsics.cy, 0.001f)
    }

    @Test fun invalidOrShearedTransformsCannotProduceMeasurements() {
        assertNull(CameraFrameGeometry.transform(sensor,matrix,0,0,0,100,0))
        assertNull(CameraFrameGeometry.transform(sensor,matrix,0,0,100,100,45))
        assertNull(CameraFrameGeometry.transform(sensor,matrix.copyOf().also { it[1]=0.2f },0,0,2000,1500,0))
        assertNull(CameraFrameGeometry.transform(sensor.copy(fx=Float.NaN),matrix,0,0,2000,1500,0))
    }
}
