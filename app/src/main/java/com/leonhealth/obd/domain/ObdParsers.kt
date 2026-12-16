package com.leonhealth.obd.domain

import java.util.Locale

/**
 * Pure read-only OBD-II / UDS response parsers for Seat Leon ST 5F (MQB) 2.0 TDI 184 PS (EA288 CUNA/CUPA).
 */
object ObdParsers {

    fun parseAtRvVoltage(rawResponse: String): Double? {
        val clean = rawResponse.replace(",", ".")
        val match = Regex("([0-9]+\\.?[0-9]*)\\s*V", RegexOption.IGNORE_CASE).find(clean)
            ?: Regex("\\b([0-9]{1,2}\\.[0-9]{1,2})\\b").find(clean)
        return match?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }

    /**
     * Extracts payload bytes [A, B, C, D...] following positive response prefix for a Mode 01/02/22 request.
     */
    fun extractPayloadBytes(rawResponse: String, modeAndPid: String, maxBytes: Int = 24): List<Int>? {
        val cleanPid = modeAndPid.replace(" ", "").uppercase(Locale.ROOT)
        if (cleanPid.length < 2) return null

        val reqMode = cleanPid.substring(0, 2).toIntOrNull(16) ?: return null
        val positiveMode = String.format(Locale.ROOT, "%02X", (reqMode + 0x40) and 0xFF)
        val expectedPrefix = positiveMode + cleanPid.substring(2)

        val fullHex = cleanHexPayload(rawResponse)
        if (fullHex.isEmpty()) return null

        val matchIdx = fullHex.indexOf(expectedPrefix)
        if (matchIdx == -1) return null

        val payloadHex = fullHex.substring(matchIdx + expectedPrefix.length)
        if (payloadHex.length < 2) return null

        val bytes = mutableListOf<Int>()
        var i = 0
        while (i + 1 < payloadHex.length && bytes.size < maxBytes) {
            val b = payloadHex.substring(i, i + 2).toIntOrNull(16) ?: break
            bytes.add(b)
            i += 2
        }
        return bytes.ifEmpty { null }
    }

    /**
     * Parses ASCII UDS DID values such as VAG Part Number (22F187) or Software Version (22F189).
     */
    fun parseUdsAsciiDid(rawResponse: String, modeAndDid: String): String? {
        val bytes = extractPayloadBytes(rawResponse, modeAndDid, maxBytes = 32) ?: return null
        val sb = StringBuilder()
        for (b in bytes) {
            if (b in 32..126) sb.append(b.toChar())
        }
        return sb.toString().trim().ifBlank { null }
    }

    fun parseUnsigned16(hi: Int, lo: Int): Int = ((hi and 0xFF) shl 8) or (lo and 0xFF)

    fun parseSigned16(hi: Int, lo: Int): Int {
        val raw = parseUnsigned16(hi, lo)
        return if (raw >= 0x8000) raw - 0x10000 else raw
    }

    fun parseUnsigned32(b0: Int, b1: Int, b2: Int, b3: Int): Long =
        ((b0.toLong() and 0xFF) shl 24) or
            ((b1.toLong() and 0xFF) shl 16) or
            ((b2.toLong() and 0xFF) shl 8) or
            (b3.toLong() and 0xFF)

    /**
     * Parses EA288 DPF calculated soot mass (22114F or 22208B): ((A*256)+B) / 100.0 g.
     */
    fun parseEa288SootCalcG(rawResponse: String, didCmd: String): Double? {
        val b = extractPayloadBytes(rawResponse, didCmd) ?: return null
        if (b.size < 2) return null
        val grams = parseUnsigned16(b[0], b[1]) / 100.0
        return grams.takeIf { it in 0.0..150.0 }
    }

    /**
     * Parses EA288 DPF measured soot mass (22114E or 22208C): signed16(A,B) / 100.0 g.
     * Measured soot on EA288 can read slightly negative right after an active regeneration.
     */
    fun parseEa288SootMeasG(rawResponse: String, didCmd: String): Double? {
        val b = extractPayloadBytes(rawResponse, didCmd) ?: return null
        if (b.size < 2) return null
        val grams = parseSigned16(b[0], b[1]) / 100.0
        return grams.takeIf { it in -30.0..150.0 }
    }

    /**
     * Parses EA288 DPF oil ash residue mass (22178C): ((A*256)+B) / 10.0 g (factory limit ~70-80 g).
     */
    fun parseEa288OilAshG(rawResponse: String, didCmd: String = "22178C"): Double? {
        val b = extractPayloadBytes(rawResponse, didCmd) ?: return null
        if (b.size < 2) return null
        val grams = parseUnsigned16(b[0], b[1]) / 10.0
        return grams.takeIf { it in 0.0..200.0 }
    }

    /**
     * Parses EA288 distance since last DPF regeneration (221156): 32-bit meters / 1000.0 km (or 16-bit km fallback).
     */
    fun parseEa288DistSinceRegenKm(rawResponse: String, didCmd: String = "221156"): Double? {
        val b = extractPayloadBytes(rawResponse, didCmd) ?: return null
        val km = when {
            b.size >= 4 -> parseUnsigned32(b[0], b[1], b[2], b[3]) / 1000.0
            b.size >= 2 -> parseUnsigned16(b[0], b[1]).toDouble()
            else -> return null
        }
        return km.takeIf { it in 0.0..50000.0 }
    }

    /**
     * Parses standard OBD-II Mode 01 PID 7A (DPF Differential Pressure, Bank 1) in hPa (mbar).
     * ISO 15031-5: 5 bytes [A=support, B, C, D, E]; Bank 1 Delta P = ((B*256+C)*0.01 - 327.68) kPa = *10 hPa.
     */
    fun parseMode017ADpfDiffPressHpa(rawResponse: String): Double? {
        val b = extractPayloadBytes(rawResponse, "017A") ?: return null
        if (b.size < 3) return null
        val support = b[0]
        if ((support and 0x01) == 0) return null
        val kpa = (parseUnsigned16(b[1], b[2]) * 0.01) - 327.68
        val hpa = kpa * 10.0
        return hpa.takeIf { it in -100.0..1500.0 }
    }

    /**
     * Parses standard OBD-II Mode 01 PID 7C (DPF Temperature Bank 1 Inlet & Outlet) in °C.
     * ISO 15031-5: 9 bytes [A=support, B, C, D, E, F, G, H, I]; Temp = (word / 10.0) - 40.0 °C.
     */
    fun parseMode017CDpfTempsC(rawResponse: String): Pair<Double?, Double?> {
        val b = extractPayloadBytes(rawResponse, "017C") ?: return null to null
        if (b.size < 5) return null to null
        val support = b[0]
        val inlet = if ((support and 0x01) != 0) {
            ((parseUnsigned16(b[1], b[2]) / 10.0) - 40.0).takeIf { it in -40.0..1100.0 }
        } else null
        val outlet = if ((support and 0x02) != 0) {
            ((parseUnsigned16(b[3], b[4]) / 10.0) - 40.0).takeIf { it in -40.0..1100.0 }
        } else null
        return inlet to outlet
    }

    /**
     * Parses OBD-II Mode 01 supported PID bitmaps (0100, 0120, 0140, 0160, 0180).
     * Returns the set of supported PID numbers (e.g., 0x05, 0x0C, 0x0D, 0x23, 0x5C, 0x7A, 0x7C).
     */
    fun parseSupportedPidBitmap(rawResponse: String, basePid: Int): Set<Int> {
        val reqHex = String.format(Locale.ROOT, "01%02X", basePid)
        val bytes = extractPayloadBytes(rawResponse, reqHex) ?: return emptySet()
        if (bytes.size < 4) return emptySet()

        val mask = ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)

        val supported = mutableSetOf<Int>()
        for (bit in 0 until 32) {
            if (((mask ushr (31 - bit)) and 1L) == 1L) {
                supported.add(basePid + bit + 1)
            }
        }
        return supported
    }

    /**
     * Parses Mode 01 PID 01 (Monitor status since DTCs cleared) for compression-ignition (diesel) vehicles.
     * Returns Triple(milOn, dtcCount, humanReadableSummary).
     */
    fun parseMode0101Readiness(rawResponse: String): Triple<Boolean, Int, String> {
        val bytes = extractPayloadBytes(rawResponse, "0101")
            ?: return Triple(false, 0, "Not available")
        if (bytes.size < 4) return Triple(false, 0, "Incomplete (${bytes.size} bytes)")

        val a = bytes[0]
        val b = bytes[1]
        val c = bytes[2]
        val d = bytes[3]

        val milOn = (a and 0x80) != 0
        val dtcCount = a and 0x7F
        val isCompressionIgnition = (b and 0x08) != 0

        val monitors = mutableListOf<String>()
        fun checkCommon(name: String, availBit: Int, incompBit: Int) {
            if ((b and (1 shl availBit)) != 0) {
                val ready = (b and (1 shl incompBit)) == 0
                monitors.add("$name=${if (ready) "OK" else "INC"}")
            }
        }
        checkCommon("Misfire", 0, 4)
        checkCommon("FuelSys", 1, 5)
        checkCommon("Components", 2, 6)

        val dieselLabels = listOf(
            0 to "NMHC_Cat",
            1 to "NOx_SCR",
            3 to "BoostPress",
            5 to "ExhaustGasSens",
            6 to "DPF_PM_Filter",
            7 to "EGR_VVT"
        )
        for ((bit, label) in dieselLabels) {
            if ((c and (1 shl bit)) != 0) {
                val ready = (d and (1 shl bit)) == 0
                monitors.add("$label=${if (ready) "OK" else "INC"}")
            }
        }

        val engineType = if (isCompressionIgnition) "Diesel/CI" else "Spark/SI"
        val summary = "$engineType | MIL=${if (milOn) "ON" else "OFF"} (DTCs:$dtcCount) | ${monitors.joinToString(", ")}"
        return Triple(milOn, dtcCount, summary)
    }

    /**
     * Parses VIN from Mode 09 PID 02 (49 02 01 <17 ASCII bytes>).
     */
    fun parseVin0902(rawResponse: String): String? {
        val hex = cleanHexPayload(rawResponse)
        val idx = hex.indexOf("4902")
        if (idx == -1) return null

        var payload = hex.substring(idx + 4)
        if (payload.startsWith("01") && payload.length >= 36) {
            payload = payload.substring(2)
        }
        val ascii = hexToPrintableAscii(payload).filter { it.isLetterOrDigit() }
        return if (ascii.length >= 17) ascii.take(17) else ascii.ifBlank { null }
    }

    /**
     * Parses Calibration ID from Mode 09 PID 04 (49 04 ...).
     */
    fun parseCalId0904(rawResponse: String): String? {
        val hex = cleanHexPayload(rawResponse)
        val idx = hex.indexOf("4904")
        if (idx == -1) return null
        var payload = hex.substring(idx + 4)
        if (payload.length > 2) payload = payload.substring(2)
        val ascii = hexToPrintableAscii(payload).trim()
        return ascii.ifBlank { null }
    }

    fun parseStandardObdDtcs(rawResponse: String, expectedModeHex: String): List<String> {
        val hex = cleanHexPayload(rawResponse)
        if (hex.isEmpty()) return emptyList()

        val idx = hex.indexOf(expectedModeHex.uppercase(Locale.ROOT))
        if (idx == -1) return emptyList()

        var data = hex.substring(idx + 2)
        if (data.length < 4) return emptyList()

        val byteCount = data.length / 2
        if (byteCount >= 1) {
            val firstByte = data.substring(0, 2).toIntOrNull(16) ?: 0
            if (byteCount % 2 == 1 && firstByte * 2 == byteCount - 1) {
                data = data.substring(2)
            } else if (byteCount == 1 && firstByte == 0) {
                return emptyList()
            }
        }

        val codes = mutableListOf<String>()
        var i = 0
        while (i + 3 < data.length) {
            val word = data.substring(i, i + 4)
            if (word != "0000") {
                decodeTwoByteDtc(word)?.let { codes.add(it) }
            }
            i += 4
        }
        return codes.distinct()
    }

    fun parseUds1902Dtcs(rawResponse: String): List<String> {
        val hex = cleanHexPayload(rawResponse)
        if (hex.isEmpty()) return emptyList()

        val idx = hex.indexOf("5902")
        if (idx == -1 || hex.length <= idx + 6) return emptyList()

        val recordsHex = hex.substring(idx + 6)
        val codes = mutableListOf<String>()
        var i = 0
        while (i + 7 < recordsHex.length) {
            val dtcHiMid = recordsHex.substring(i, i + 4)
            val dtcFtb = recordsHex.substring(i + 4, i + 6)
            val statusByte = recordsHex.substring(i + 6, i + 8)
            if (dtcHiMid != "0000" || dtcFtb != "00") {
                val base = decodeTwoByteDtc(dtcHiMid) ?: dtcHiMid
                codes.add("$base-$dtcFtb(st:$statusByte)")
            }
            i += 8
        }
        return codes.distinct()
    }

    fun decodeTwoByteDtc(fourHexChars: String): String? {
        if (fourHexChars.length != 4) return null
        val firstNibble = fourHexChars[0].digitToIntOrNull(16) ?: return null
        val prefix = when ((firstNibble shr 2) and 0x03) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            3 -> 'U'
            else -> 'P'
        }
        val secondChar = (firstNibble and 0x03).toString()
        return "$prefix$secondChar${fourHexChars.substring(1).uppercase(Locale.ROOT)}"
    }

    private fun hexToPrintableAscii(hex: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < hex.length) {
            val code = hex.substring(i, i + 2).toIntOrNull(16) ?: 0
            if (code in 32..126) sb.append(code.toChar())
            i += 2
        }
        return sb.toString()
    }

    fun cleanHexPayload(rawResponse: String): String {
        val lines = rawResponse
            .replace("\r", "\n")
            .split("\n")
            .map { it.trim().uppercase(Locale.ROOT) }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.startsWith("AT") &&
                    !line.startsWith("SEARCHING") &&
                    !line.startsWith("STOPPED") &&
                    !line.startsWith("NO DATA") &&
                    !line.startsWith("UNABLE") &&
                    !line.startsWith("ERROR") &&
                    !line.startsWith("TIMEOUT") &&
                    !line.startsWith("?") &&
                    line != "OK" &&
                    line != ">"
            }

        val sb = StringBuilder()
        for (line in lines) {
            val withoutIdx = line.replace(Regex("^[0-9A-F]:"), "").trim()
            val noSpaces = withoutIdx.replace(" ", "")
            if (noSpaces.startsWith("7F")) return ""
            // Skip standalone 3-char ISO-TP length header lines (e.g., "014", "00A")
            if (noSpaces.length == 3 && !line.contains(":")) continue
            if (noSpaces.all { it in '0'..'9' || it in 'A'..'F' }) {
                sb.append(noSpaces)
            }
        }
        return sb.toString()
    }
}
