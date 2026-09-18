package com.treesurvey.app.network

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.treesurvey.app.network.model.PodHandshake
import com.treesurvey.app.network.model.TelemetryFrame
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import kotlin.math.sin
import kotlin.random.Random

/**
 * Mock [PodClient] for development and demo use without physical hardware.
 *
 * Generates realistic oscillating telemetry and synthetic tree JPEG images
 * so all measurement pipelines can be exercised end-to-end.
 */
class MockPodClient : PodClient {

    private var streaming = false
    private var mockSsid = "TREEPOD-DEMO"

    override suspend fun connect(ssid: String): PodHandshake {
        mockSsid = ssid
        delay(1500) // simulate network latency
        return PodHandshake.demo(ssid)
    }

    override suspend fun streamTelemetry(store: TelemetryStore) {
        streaming = true
        var tick = 0L
        while (streaming) {
            val t = tick * 0.05 // seconds
            val range = 5.0f + (0.2f * sin(t.toFloat())) + Random.nextFloat() * 0.05f
            val pitch = -2.0f + (0.5f * sin((t * 0.3).toFloat()))
            val roll = 0.5f * sin((t * 0.7).toFloat())
            val yaw = ((t * 2.0).toFloat() % 360f) - 180f
            val yawRate = 0.3f + Random.nextFloat() * 0.4f
            val motion = yawRate < 2.0f && Math.abs(roll) < 3.0f

            store.update(
                TelemetryFrame(
                    rangeM = range,
                    rangeQuality = if (motion) 0.85f + Random.nextFloat() * 0.15f else 0.4f,
                    pitchDeg = pitch.toFloat(),
                    rollDeg = roll.toFloat(),
                    yawDeg = yaw,
                    yawRateDegPerSec = yawRate,
                    motionBelowThreshold = motion,
                    batteryPercent = 85,
                    podState = "idle",
                    timestampMs = System.currentTimeMillis()
                )
            )
            delay(50) // ~20 Hz
            tick++
        }
    }

    override suspend fun triggerAndDownloadJpeg(measurementId: String): ByteArray {
        delay(800) // simulate download
        return generateSyntheticTreeJpeg()
    }

    override suspend fun zeroYaw(): Boolean = true
    override suspend fun zeroLevel(): Boolean = true
    override suspend fun startCalibWizard(): Boolean = true
    override suspend fun abortCalibWizard(): Boolean = true

    override suspend fun disconnect() {
        streaming = false
        delay(200)
    }

    /**
     * Generates a synthetic 640×480 "tree trunk" JPEG for demo purposes.
     * Draws a brown vertical rectangle (trunk) on a green background.
     */
    private fun generateSyntheticTreeJpeg(): ByteArray {
        val w = 640
        val h = 480
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Background (forest green gradient approximation)
        canvas.drawColor(Color.rgb(34, 85, 34))

        val paint = Paint().apply { isAntiAlias = true }

        // Trunk rectangle — slightly off-center to be realistic
        paint.color = Color.rgb(101, 67, 33)
        val trunkLeft = 220
        val trunkRight = 420
        canvas.drawRect(trunkLeft.toFloat(), 0f, trunkRight.toFloat(), h.toFloat(), paint)

        // Bark texture lines
        paint.color = Color.rgb(80, 50, 20)
        paint.strokeWidth = 2f
        paint.style = Paint.Style.STROKE
        for (y in 30..h step 40) {
            canvas.drawLine(trunkLeft.toFloat(), y.toFloat(), trunkRight.toFloat(), (y + 15).toFloat(), paint)
        }

        // Laser dot at boresight
        paint.color = Color.RED
        paint.style = Paint.Style.FILL
        canvas.drawCircle(320f, 240f, 5f, paint)

        // Measurement band indicator
        paint.color = Color.argb(120, 255, 255, 0)
        paint.style = Paint.Style.FILL
        canvas.drawRect(trunkLeft.toFloat(), 220f, trunkRight.toFloat(), 260f, paint)

        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }
}
