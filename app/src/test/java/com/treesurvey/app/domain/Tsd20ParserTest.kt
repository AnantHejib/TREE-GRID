package com.treesurvey.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Tsd20ParserTest {

    data class Tsd20Reading(
        val distanceMm: Int,
        val distanceM: Float,
        val isValid: Boolean
    )

    object Tsd20Decoder {
        fun parsePacket(
            header: Int,
            distL: Int,
            distH: Int,
            checksum: Int,
            rangeScale: Float = 1.0f,
            rangeOffsetM: Float = 0.0f
        ): Tsd20Reading? {
            if (header != 0x5C) return null
            val calculatedChecksum = (-(distL + distH) - 1) and 0xFF // bitwise NOT
            val expected = (checksum and 0xFF)
            if (calculatedChecksum != expected) return null

            val rawMm = (distL and 0xFF) or ((distH and 0xFF) shl 8)
            // 50000 is out of range, 65535 is out of range, > 20000 mm is invalid
            if (rawMm == 50000 || rawMm == 65535 || rawMm > 20000 || rawMm <= 0) {
                return Tsd20Reading(rawMm, 0f, false)
            }

            val rawM = rawMm / 1000.0f
            val correctedM = rawM * rangeScale + rangeOffsetM
            return Tsd20Reading(rawMm, correctedM, true)
        }

        fun scanAndDecode(bytes: ByteArray, rangeScale: Float = 1.0f, rangeOffsetM: Float = 0.0f): List<Tsd20Reading> {
            val results = mutableListOf<Tsd20Reading>()
            var i = 0
            while (i <= bytes.size - 4) {
                if ((bytes[i].toInt() and 0xFF) == 0x5C) {
                    val distL = bytes[i + 1].toInt() and 0xFF
                    val distH = bytes[i + 2].toInt() and 0xFF
                    val checksum = bytes[i + 3].toInt() and 0xFF
                    val reading = parsePacket(0x5C, distL, distH, checksum, rangeScale, rangeOffsetM)
                    if (reading != null) {
                        results.add(reading)
                        i += 4
                        continue
                    }
                }
                i++ // Resynchronize by advancing 1 byte on mismatch
            }
            return results
        }
    }

    @Test
    fun validPacket_decodesMillimetersAndAppliesScale() {
        // Distance = 1500 mm (0x05DC) -> distL = 0xDC, distH = 0x05
        // Sum = 0xDC + 0x05 = 0xE1 (225)
        // Checksum = ~0xE1 = 0x1E (30)
        val distL = 0xDC
        val distH = 0x05
        val checksum = (-(distL + distH) - 1) and 0xFF

        val reading = Tsd20Decoder.parsePacket(0x5C, distL, distH, checksum)
        assertTrue(reading != null)
        assertEquals(1500, reading!!.distanceMm)
        assertEquals(1.500f, reading.distanceM, 0.001f)
        assertTrue(reading.isValid)

        // With affine correction: scale 1.01, offset -0.015
        val corrected = Tsd20Decoder.parsePacket(0x5C, distL, distH, checksum, 1.01f, -0.015f)
        // 1.5 * 1.01 - 0.015 = 1.515 - 0.015 = 1.500m
        assertEquals(1.500f, corrected!!.distanceM, 0.001f)
    }

    @Test
    fun checksumMismatch_returnsNull() {
        val reading = Tsd20Decoder.parsePacket(0x5C, 0xDC, 0x05, 0x99) // Wrong checksum
        assertNull(reading)
    }

    @Test
    fun outOfRangeValues_markedInvalid() {
        // 50000 (0xC350) -> distL = 0x50, distH = 0xC3
        val distL50k = 0x50
        val distH50k = 0xC3
        val ck50k = (-(distL50k + distH50k) - 1) and 0xFF
        val r50k = Tsd20Decoder.parsePacket(0x5C, distL50k, distH50k, ck50k)
        assertTrue(r50k != null)
        assertFalse(r50k!!.isValid)

        // 65535 (0xFFFF)
        val distL65k = 0xFF
        val distH65k = 0xFF
        val ck65k = (-(distL65k + distH65k) - 1) and 0xFF
        val r65k = Tsd20Decoder.parsePacket(0x5C, distL65k, distH65k, ck65k)
        assertTrue(r65k != null)
        assertFalse(r65k!!.isValid)
    }

    @Test
    fun resynchronization_recoversAfterCorruptBytes() {
        // Garbage bytes followed by valid 2000mm (0x07D0) packet:
        // distL = 0xD0, distH = 0x07, sum = 0xD7, checksum = ~0xD7 = 0x28
        val stream = byteArrayOf(
            0x12, 0x34, 0x5A, 0x5C.toByte(), 0x00, 0x11, // garbage including false header
            0x5C.toByte(), 0xD0.toByte(), 0x07.toByte(), 0x28.toByte() // valid packet
        )
        val readings = Tsd20Decoder.scanAndDecode(stream)
        assertEquals(1, readings.size)
        assertEquals(2000, readings[0].distanceMm)
        assertEquals(2.000f, readings[0].distanceM, 0.001f)
        assertTrue(readings[0].isValid)
    }
}
