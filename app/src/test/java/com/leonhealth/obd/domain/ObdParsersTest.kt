package com.leonhealth.obd.domain

import com.leonhealth.obd.bluetooth.ReadOnlyElm327Manager
import com.leonhealth.obd.location.GpsMotionTracker
import com.leonhealth.obd.model.MotionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdParsersTest {

    @Test
    fun `enforces strict read-only command whitelist`() {
        // Allowed read-only commands for VAG MQB / EA288
        listOf(
            "ATZ", "ATRV", "ATSH713", "ATCRA77D",
            "0105", "015C", "017A", "017C", "020C00",
            "03", "07", "0902", "0A",
            "1001", "1003", "1902FF", "19028F",
            "22F187", "22114F", "22114E", "22178C", "221156", "3E00"
        ).forEach { ReadOnlyElm327Manager.assertReadOnlyCommand(it) }

        // Blocked write / clear / reset / coding / security-access commands
        val forbidden = listOf("04", "14FFFFFF", "1101", "2E200100", "3101FF00", "2F123403", "2701", "280301", "3D1400")
        for (cmd in forbidden) {
            var blocked = false
            try {
                ReadOnlyElm327Manager.assertReadOnlyCommand(cmd)
            } catch (_: SecurityException) {
                blocked = true
            }
            assertTrue("Expected non-read-only command $cmd to be blocked!", blocked)
        }
    }

    @Test
    fun `parses supported Mode 01 PID bitmap`() {
        // 41 00 BE 1F A8 13 -> bit 31=PID 01, bit 28=PID 04, bit 27=PID 05, ... bit 0=PID 20
        val supported = ObdParsers.parseSupportedPidBitmap("4100BE1FA813", 0x00)
        assertTrue(0x04 in supported)
        assertTrue(0x05 in supported)
        assertTrue(0x0C in supported)
        assertTrue(0x0D in supported)
        assertTrue(0x20 in supported)
        assertFalse(0x02 in supported)
    }

    @Test
    fun `parses diesel Mode 0101 readiness status`() {
        val (milOn, count, summary) = ObdParsers.parseMode0101Readiness("41 01 00 0F C0 00")
        assertFalse(milOn)
        assertEquals(0, count)
        assertTrue(summary.contains("Diesel/CI"))
        assertTrue(summary.contains("DPF_PM_Filter=OK"))
        assertTrue(summary.contains("EGR_VVT=OK"))
    }

    @Test
    fun `parses multi-frame SEAT VIN from Mode 0902`() {
        val vin = "VSSZZZ5FZFR012345"
        val vinHex = vin.toByteArray(Charsets.US_ASCII).joinToString("") { "%02X".format(it) }
        val raw = "014\n0:490201${vinHex.substring(0, 6)}\n1:${vinHex.substring(6, 20)}\n2:${vinHex.substring(20)}"
        assertEquals(vin, ObdParsers.parseVin0902(raw))
    }

    @Test
    fun `parses VAG UDS ASCII part number DID 22F187`() {
        val part = "04L906021E "
        val partHex = part.toByteArray(Charsets.US_ASCII).joinToString("") { "%02X".format(it) }
        val raw = "00E\n0:62F187${partHex.substring(0, 8)}\n1:${partHex.substring(8)}"
        assertEquals("04L906021E", ObdParsers.parseUdsAsciiDid(raw, "22F187"))
    }

    @Test
    fun `parses EA288 DPF soot mass, oil ash, and regen distance`() {
        // Soot Calc 22114F: 0x0564 = 1380 -> 13.80 g
        assertEquals(13.80, ObdParsers.parseEa288SootCalcG("62 11 4F 05 64", "22114F")!!, 0.01)

        // Soot Meas 22114E: signed negative right after regen (0xFF38 = -200 -> -2.00 g)
        assertEquals(-2.00, ObdParsers.parseEa288SootMeasG("62 11 4E FF 38", "22114E")!!, 0.01)

        // Oil Ash 22178C: 0x016C = 364 -> 36.4 g
        assertEquals(36.4, ObdParsers.parseEa288OilAshG("62 17 8C 01 6C")!!, 0.05)

        // Distance since last regen 221156: 256,200 m = 0x0003E8C8 -> 256.2 km
        assertEquals(256.2, ObdParsers.parseEa288DistSinceRegenKm("62 11 56 00 03 E8 C8")!!, 0.05)
    }

    @Test
    fun `parses Mode 01 PID 7A DPF diff pressure and PID 7C DPF temps`() {
        // PID 7A: support=01, raw=32848 (0x8050) -> (328.48 - 327.68) kPa = 0.80 kPa = 8.0 hPa
        val diffHpa = ObdParsers.parseMode017ADpfDiffPressHpa("41 7A 01 80 50 00 00")
        assertNotNull(diffHpa)
        assertEquals(8.0, diffHpa!!, 0.1)

        // PID 7C: support=03, inlet=0x09C4 (2500 -> 210.0C), outlet=0x0960 (2400 -> 200.0C)
        val (inlet, outlet) = ObdParsers.parseMode017CDpfTempsC("41 7C 03 09 C4 09 60 00 00 00 00")
        assertEquals(210.0, inlet!!, 0.1)
        assertEquals(200.0, outlet!!, 0.1)
    }

    @Test
    fun `parses standard OBD and VAG UDS DTCs`() {
        assertEquals(listOf("P2002"), ObdParsers.parseStandardObdDtcs("43 01 20 02", "43"))
        assertEquals(
            listOf("P0401-00(st:2F)"),
            ObdParsers.parseUds1902Dtcs("59 02 FF 04 01 00 2F")
        )
    }

    @Test
    fun `classifies GPS motion phases cleanly`() {
        assertEquals(MotionPhase.STOPPED, GpsMotionTracker.classifyPhase(0.5, 0.0))
        assertEquals(MotionPhase.ACCEL, GpsMotionTracker.classifyPhase(45.0, 1.2))
        assertEquals(MotionPhase.CRUISE, GpsMotionTracker.classifyPhase(80.0, 0.05))
        assertEquals(MotionPhase.DECEL, GpsMotionTracker.classifyPhase(50.0, -1.1))
    }
}
