package com.leonhealth.obd.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.leonhealth.obd.domain.ObdParsers
import com.leonhealth.obd.model.BluetoothDeviceItem
import com.leonhealth.obd.model.EcuDtcResult
import com.leonhealth.obd.model.LiveTelemetrySnapshot
import com.leonhealth.obd.model.StaticHealthSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Strictly 100% READ-ONLY ELM327 Bluetooth Classic manager for
 * 2015 Seat Leon ST (5F / MQB) 2.0 TDI 184 PS (HSN 7593 / TSN AJM000697, EA288 CUNA/CUPA, 6-speed manual).
 * Every outgoing command passes through [assertReadOnlyCommand], blocking any write/clear/coding/reset SID.
 */
class ReadOnlyElm327Manager(context: Context) {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null

    private val commandMutex = Mutex()
    private var activeTxHeader = ""
    private var activeRxHeader = ""
    private var activeInitCmd = ""

    // Remember which EA288 UDS soot DIDs answered on this specific EDC17 software version
    private var resolvedSootCalcDid: String? = null
    private var resolvedSootMeasDid: String? = null

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDeviceItem> {
        val adapter = bluetoothAdapter ?: return emptyList()
        val bonded = runCatching { adapter.bondedDevices }.getOrNull() ?: return emptyList()

        return bonded.map { device ->
            val name = device.name ?: "Unknown Device"
            val upper = name.uppercase(Locale.ROOT)
            val isObd = OBD_KEYWORDS.any { upper.contains(it) }
            BluetoothDeviceItem(name = name, address = device.address, isLikelyObdAdapter = isObd)
        }.sortedWith(
            compareByDescending<BluetoothDeviceItem> { it.isLikelyObdAdapter }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    @SuppressLint("MissingPermission")
    suspend fun connectAndInitialize(address: String): Result<String> = withContext(Dispatchers.IO) {
        commandMutex.withLock {
            closeInternal()
            val adapter = bluetoothAdapter
                ?: return@withContext Result.failure(IllegalStateException("Bluetooth not supported"))
            if (!adapter.isEnabled) {
                return@withContext Result.failure(IllegalStateException("Bluetooth is turned off"))
            }

            val device = try {
                adapter.getRemoteDevice(address)
            } catch (e: Exception) {
                return@withContext Result.failure(IllegalArgumentException("Invalid MAC address"))
            }

            runCatching { adapter.cancelDiscovery() }

            val connectedSocket = tryConnectSocket(device)
                ?: return@withContext Result.failure(
                    IOException("Could not connect to ${device.name ?: address}. Ensure ignition is ON and adapter is plugged in.")
                )

            socket = connectedSocket
            inputStream = connectedSocket.inputStream
            outputStream = connectedSocket.outputStream
            activeTxHeader = ""
            activeRxHeader = ""
            activeInitCmd = ""
            resolvedSootCalcDid = null
            resolvedSootMeasDid = null

            val initSequence = listOf(
                "ATZ" to 1500L,
                "ATE0" to 500L,
                "ATL0" to 500L,
                "ATS0" to 500L,
                "ATH0" to 500L,
                "ATAT1" to 500L,
                "ATAL" to 500L,
                "ATSP6" to 800L
            )

            var adapterVersion = "ELM327"
            for ((cmd, timeout) in initSequence) {
                val resp = sendReadOnlyInternal(cmd, timeout)
                if (cmd == "ATZ" && resp.isNotBlank()) {
                    adapterVersion = resp.replace("\r", " ").replace("\n", " ").trim()
                }
            }
            Result.success(adapterVersion)
        }
    }

    /**
     * Phase 1 / Phase 3: Comprehensive 100% read-only Static Multi-ECU Health Snapshot for VAG MQB (Seat Leon 5F).
     */
    suspend fun runStaticHealthScan(
        phase: String,
        includeSecondaryEcus: Boolean = true,
        onProgress: (String) -> Unit
    ): StaticHealthSnapshot = withContext(Dispatchers.IO) {
        commandMutex.withLock {
            val isoNow = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(Date())

            onProgress("Reading battery voltage & vehicle identity...")
            val restingV = ObdParsers.parseAtRvVoltage(sendReadOnlyInternal("ATRV", 600L))

            switchHeaderInternal("7E0", "7E8")
            val vin = ObdParsers.parseVin0902(sendReadOnlyInternal("0902", 1400L)) ?: "N/A"
            val calId = ObdParsers.parseCalId0904(sendReadOnlyInternal("0904", 1400L)) ?: "N/A"

            onProgress("Checking MIL, readiness monitors & supported sensors...")
            val (milOn, milDtcCount, readinessSummary) =
                ObdParsers.parseMode0101Readiness(sendReadOnlyInternal("0101", 900L))

            val supportedPids = mutableSetOf<Int>()
            val bm00 = ObdParsers.parseSupportedPidBitmap(sendReadOnlyInternal("0100", 800L), 0x00)
            supportedPids.addAll(bm00)
            if (0x20 in bm00) {
                val bm20 = ObdParsers.parseSupportedPidBitmap(sendReadOnlyInternal("0120", 800L), 0x20)
                supportedPids.addAll(bm20)
                if (0x40 in bm20) {
                    val bm40 = ObdParsers.parseSupportedPidBitmap(sendReadOnlyInternal("0140", 800L), 0x40)
                    supportedPids.addAll(bm40)
                    if (0x60 in bm40) {
                        val bm60 = ObdParsers.parseSupportedPidBitmap(sendReadOnlyInternal("0160", 800L), 0x60)
                        supportedPids.addAll(bm60)
                        if (0x80 in bm60) {
                            supportedPids.addAll(
                                ObdParsers.parseSupportedPidBitmap(sendReadOnlyInternal("0180", 800L), 0x80)
                            )
                        }
                    }
                }
            }

            val distMil = queryUint16IfSupported("0121", supportedPids, 0x21)
            val warmups = queryUint8IfSupported("0130", supportedPids, 0x30)
            val distClear = queryUint16IfSupported("0131", supportedPids, 0x31)

            // Engine ECU (7E0/7E8 — EA288 2.0 TDI J623) DTC scan: Mode 03, 07, 0A + VAG UDS 19 02
            onProgress("Scanning Engine ECU (7E0 / EA288) fault codes...")
            val resp03 = sendReadOnlyInternal("03", 1200L)
            val stored03 = ObdParsers.parseStandardObdDtcs(resp03, "43")

            val resp07 = sendReadOnlyInternal("07", 1200L)
            val pending07 = ObdParsers.parseStandardObdDtcs(resp07, "47")

            val resp0A = sendReadOnlyInternal("0A", 1000L)
            val perm0A = ObdParsers.parseStandardObdDtcs(resp0A, "4A")

            val freezeSummary = if (stored03.isNotEmpty() || pending07.isNotEmpty() || milOn) {
                val ffCool = ObdParsers.extractPayloadBytes(sendReadOnlyInternal("020500", 700L), "020500")
                    ?.firstOrNull()?.let { "${it - 40}C" }
                val ffRpm = ObdParsers.extractPayloadBytes(sendReadOnlyInternal("020C00", 700L), "020C00")
                    ?.takeIf { it.size >= 2 }?.let { "${((it[0] * 256) + it[1]) / 4}rpm" }
                val ffSpd = ObdParsers.extractPayloadBytes(sendReadOnlyInternal("020D00", 700L), "020D00")
                    ?.firstOrNull()?.let { "${it}km/h" }
                listOfNotNull(ffCool?.let { "Coolant=$it" }, ffRpm?.let { "RPM=$it" }, ffSpd?.let { "Speed=$it" })
                    .joinToString(", ").ifEmpty { "None stored" }
            } else {
                "None (no active MIL/DTCs)"
            }

            // VAG MQB UDS extended session (1003) for part number, UDS DTCs & EA288 DPF DIDs
            ensureSessionInternal("1003")
            val ecuPartNumber = ObdParsers.parseUdsAsciiDid(sendReadOnlyInternal("22F187", 900L), "22F187") ?: "N/A"
            val ecuSwVersion = ObdParsers.parseUdsAsciiDid(sendReadOnlyInternal("22F189", 900L), "22F189") ?: "N/A"

            val (engMfgCodes, engMfgResp) = queryUdsDtcsInternal()

            // Read EA288 DPF static health baseline (soot calc/meas, oil ash residue, dist since last regen)
            onProgress("Reading EA288 DPF soot, oil ash & regeneration baseline...")
            val dpfSootCalcG = queryEa288SootCalcInternal()
            val dpfSootMeasG = queryEa288SootMeasInternal()
            val dpfOilAshG = ObdParsers.parseEa288OilAshG(sendReadOnlyInternal("22178C", 800L), "22178C")
            val dpfDistRegenKm = ObdParsers.parseEa288DistSinceRegenKm(sendReadOnlyInternal("221156", 800L), "221156")

            val ecuResults = mutableListOf(
                EcuDtcResult(
                    ecuName = "Engine ECU (EA288 2.0 TDI)",
                    txHeader = "7E0",
                    rxHeader = "7E8",
                    reachable = true,
                    obdStoredCodes = stored03,
                    obdPendingCodes = pending07,
                    obdPermanentCodes = perm0A,
                    manufacturerCodes = engMfgCodes,
                    rawHex = engMfgResp.replace("\n", " ").take(80)
                )
            )

            // Secondary Seat Leon 5F / VAG MQB ECUs (verified ODIS/ASAM UDS CAN IDs, 6-speed manual)
            if (includeSecondaryEcus) {
                val secondaryEcus = listOf(
                    Triple("CAN Gateway (J533 / 19)", "710", "77A"),
                    Triple("Central Electronics / BCM (09)", "70E", "778"),
                    Triple("ABS / ESC Brakes (03)", "713", "77D"),
                    Triple("Instrument Cluster (17)", "714", "77E"),
                    Triple("Power Steering / EPS (44)", "712", "77C"),
                    Triple("Airbag / SRS (15)", "715", "77F"),
                    Triple("HVAC / Climatronic (08)", "746", "7B0")
                )

                for ((name, tx, rx) in secondaryEcus) {
                    onProgress("Scanning $name ($tx/$rx)...")
                    switchHeaderInternal(tx, rx)
                    val sessResp = sendReadOnlyInternal("1003", 700L)
                    val altSess = if (isNegativeOrNoData(sessResp)) sendReadOnlyInternal("1001", 700L) else ""
                    val reachable = !isNoDataOrError(sessResp) || !isNoDataOrError(altSess)

                    if (!reachable) {
                        ecuResults.add(
                            EcuDtcResult(
                                ecuName = name,
                                txHeader = tx,
                                rxHeader = rx,
                                reachable = false,
                                rawHex = "NO RESPONSE"
                            )
                        )
                        continue
                    }

                    val (codes, dtcResp) = queryUdsDtcsInternal()
                    ecuResults.add(
                        EcuDtcResult(
                            ecuName = name,
                            txHeader = tx,
                            rxHeader = rx,
                            reachable = true,
                            manufacturerCodes = codes,
                            rawHex = dtcResp.replace("\n", " ").take(80)
                        )
                    )
                }
            }

            // Switch back cleanly to Engine ECU 7E0/7E8 for live driving loop
            switchHeaderInternal("7E0", "7E8")
            activeInitCmd = ""

            StaticHealthSnapshot(
                phase = phase,
                timestampIso = isoNow,
                vin = vin,
                calId = calId,
                ecuPartNumber = ecuPartNumber,
                ecuSoftwareVersion = ecuSwVersion,
                milOn = milOn,
                milDtcCount = milDtcCount,
                readinessSummary = readinessSummary,
                distWithMilKm = distMil,
                distSinceClearKm = distClear,
                warmupsSinceClear = warmups,
                restingVoltageV = restingV,
                dpfSootCalcG = dpfSootCalcG,
                dpfSootMeasG = dpfSootMeasG,
                dpfOilAshG = dpfOilAshG,
                dpfDistSinceRegenKm = dpfDistRegenKm,
                supportedMode01Pids = supportedPids,
                ecuDtcResults = ecuResults,
                freezeFrameSummary = freezeSummary
            )
        }
    }

    /**
     * Phase 2: Fast ~1 Hz single-ECU (7E0/7E8) live telemetry snapshot for EA288 2.0 TDI.
     * Only polls sensors supported by the vehicle to keep sample rate crisp and reliable.
     */
    suspend fun pollLiveTelemetry(
        supportedPids: Set<Int>,
        pollDpfSootThisCycle: Boolean
    ): LiveTelemetrySnapshot = withContext(Dispatchers.IO) {
        commandMutex.withLock {
            switchHeaderInternal("7E0", "7E8")

            val voltageV = ObdParsers.parseAtRvVoltage(sendReadOnlyInternal("ATRV", 500L))
            val rpm = queryPidBytes("010C")?.takeIf { it.size >= 2 }?.let { ((it[0] * 256) + it[1]) / 4.0 }
            val speed = queryPidBytes("010D")?.firstOrNull()?.toDouble()
            val load = queryPidBytes("0104")?.firstOrNull()?.let { it * 100.0 / 255.0 }
            val coolant = queryPidBytes("0105")?.firstOrNull()?.let { it - 40.0 }
            val intake = queryPidBytes("010F")?.firstOrNull()?.let { it - 40.0 }

            val oilTemp = if (0x5C in supportedPids) {
                queryPidBytes("015C")?.firstOrNull()?.let { it - 40.0 }
            } else null

            val mapKpa = if (supportedPids.isEmpty() || 0x0B in supportedPids) {
                queryPidBytes("010B")?.firstOrNull()?.toDouble()
            } else null

            val baroKpa = if (0x33 in supportedPids) {
                queryPidBytes("0133")?.firstOrNull()?.toDouble()
            } else null

            val railBar = if (supportedPids.isEmpty() || 0x23 in supportedPids) {
                queryPidBytes("0123")?.takeIf { it.size >= 2 }?.let { ((it[0] * 256) + it[1]) * 0.1 }
            } else null

            val mafGps = if (0x10 in supportedPids) {
                queryPidBytes("0110")?.takeIf { it.size >= 2 }?.let { ((it[0] * 256) + it[1]) / 100.0 }
            } else null

            val egrCmd = if (0x2C in supportedPids) {
                queryPidBytes("012C")?.firstOrNull()?.let { it * 100.0 / 255.0 }
            } else null

            val egrErr = if (0x2D in supportedPids) {
                queryPidBytes("012D")?.firstOrNull()?.let { (it - 128.0) * 100.0 / 128.0 }
            } else null

            val pedalPct = if (0x49 in supportedPids) {
                queryPidBytes("0149")?.firstOrNull()?.let { it * 100.0 / 255.0 }
            } else null

            val dpfDiffPressHpa = if (0x7A in supportedPids) {
                ObdParsers.parseMode017ADpfDiffPressHpa(sendReadOnlyInternal("017A", 750L))
            } else null

            val (dpfInletC, dpfOutletC) = if (0x7C in supportedPids) {
                ObdParsers.parseMode017CDpfTempsC(sendReadOnlyInternal("017C", 750L))
            } else null to null

            val dpfSootCalcG = if (pollDpfSootThisCycle) queryEa288SootCalcInternal() else null
            val dpfSootMeasG = if (pollDpfSootThisCycle) queryEa288SootMeasInternal() else null

            LiveTelemetrySnapshot(
                rpm = rpm,
                obdSpeedKmh = speed,
                engineLoadPct = load,
                coolantC = coolant,
                oilTempC = oilTemp,
                intakeC = intake,
                boostMapKpa = mapKpa,
                baroKpa = baroKpa,
                fuelRailBar = railBar,
                mafGps = mafGps,
                egrCmdPct = egrCmd,
                egrErrPct = egrErr,
                pedalPct = pedalPct,
                dpfSootCalcG = dpfSootCalcG,
                dpfSootMeasG = dpfSootMeasG,
                dpfDiffPressHpa = dpfDiffPressHpa,
                dpfInletTempC = dpfInletC,
                dpfOutletTempC = dpfOutletC,
                voltageV = voltageV
            )
        }
    }

    private suspend fun queryEa288SootCalcInternal(): Double? {
        val candidates = resolvedSootCalcDid?.let { listOf(it) } ?: listOf("22114F", "22208B")
        for (did in candidates) {
            var resp = sendReadOnlyInternal(did, 750L)
            if (resp.replace(" ", "").startsWith("7F")) {
                activeInitCmd = ""
                ensureSessionInternal("1003")
                resp = sendReadOnlyInternal(did, 750L)
            }
            val parsed = ObdParsers.parseEa288SootCalcG(resp, did)
            if (parsed != null) {
                resolvedSootCalcDid = did
                return parsed
            }
        }
        return null
    }

    private suspend fun queryEa288SootMeasInternal(): Double? {
        val candidates = resolvedSootMeasDid?.let { listOf(it) } ?: listOf("22114E", "22208C")
        for (did in candidates) {
            var resp = sendReadOnlyInternal(did, 750L)
            if (resp.replace(" ", "").startsWith("7F")) {
                activeInitCmd = ""
                ensureSessionInternal("1003")
                resp = sendReadOnlyInternal(did, 750L)
            }
            val parsed = ObdParsers.parseEa288SootMeasG(resp, did)
            if (parsed != null) {
                resolvedSootMeasDid = did
                return parsed
            }
        }
        return null
    }

    private suspend fun queryUdsDtcsInternal(): Pair<List<String>, String> {
        var dtcResp = sendReadOnlyInternal("1902FF", 1300L)
        if (isNegativeOrNoData(dtcResp)) {
            val alt8F = sendReadOnlyInternal("19028F", 1300L)
            if (!isNegativeOrNoData(alt8F)) {
                dtcResp = alt8F
            } else {
                val alt09 = sendReadOnlyInternal("190209", 1300L)
                if (!isNegativeOrNoData(alt09)) {
                    dtcResp = alt09
                }
            }
        }
        val codes = ObdParsers.parseUds1902Dtcs(dtcResp)
        return codes to dtcResp
    }

    private suspend fun queryPidBytes(pid: String): List<Int>? {
        val resp = sendReadOnlyInternal(pid, 750L)
        return ObdParsers.extractPayloadBytes(resp, pid)
    }

    private suspend fun queryUint8IfSupported(pid: String, supported: Set<Int>, pidNum: Int): Int? {
        if (supported.isNotEmpty() && pidNum !in supported) return null
        return queryPidBytes(pid)?.firstOrNull()
    }

    private suspend fun queryUint16IfSupported(pid: String, supported: Set<Int>, pidNum: Int): Int? {
        if (supported.isNotEmpty() && pidNum !in supported) return null
        val b = queryPidBytes(pid) ?: return null
        return if (b.size >= 2) (b[0] * 256) + b[1] else null
    }

    private suspend fun switchHeaderInternal(tx: String, rx: String) {
        if (tx == activeTxHeader && rx == activeRxHeader) return
        val cmds = listOf("ATSH$tx", "ATCRA$rx", "ATFCSH$tx", "ATFCSD300000", "ATFCSM1")
        for (c in cmds) {
            sendReadOnlyInternal(c, 350L)
        }
        activeTxHeader = tx
        activeRxHeader = rx
        activeInitCmd = ""
    }

    private suspend fun ensureSessionInternal(initCmd: String) {
        if (activeInitCmd == initCmd) return
        sendReadOnlyInternal(initCmd, 650L)
        activeInitCmd = initCmd
    }

    private fun isNegativeOrNoData(resp: String): Boolean {
        val clean = resp.replace(" ", "").uppercase(Locale.ROOT)
        return clean.startsWith("7F") || isNoDataOrError(resp)
    }

    private fun isNoDataOrError(resp: String): Boolean {
        val upper = resp.uppercase(Locale.ROOT)
        return upper.contains("NO DATA") ||
            upper.contains("ERROR") ||
            upper.contains("UNABLE") ||
            upper.contains("TIMEOUT") ||
            upper.contains("?")
    }

    @SuppressLint("MissingPermission")
    private fun tryConnectSocket(device: BluetoothDevice): BluetoothSocket? {
        try {
            val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
            s.connect()
            return s
        } catch (_: Exception) {
        }
        try {
            val s = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            s.connect()
            return s
        } catch (_: Exception) {
        }
        return try {
            val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            val s = method.invoke(device, 1) as BluetoothSocket
            s.connect()
            s
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun sendReadOnlyInternal(command: String, timeoutMs: Long): String {
        val clean = command.trim().uppercase(Locale.ROOT)
        assertReadOnlyCommand(clean)

        val out = outputStream ?: throw IOException("Not connected")
        val input = inputStream ?: throw IOException("Not connected")

        try {
            while (input.available() > 0) input.read()
        } catch (_: Exception) {
        }

        out.write("$clean\r".toByteArray(Charsets.US_ASCII))
        out.flush()

        val sb = StringBuilder()
        withTimeoutOrNull(timeoutMs) {
            val buffer = ByteArray(256)
            while (true) {
                if (input.available() > 0) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    val chunk = String(buffer, 0, count, Charsets.US_ASCII)
                    sb.append(chunk)
                    if (chunk.contains('>')) break
                } else {
                    delay(15L)
                }
            }
        }

        return sb.toString()
            .replace(">", "")
            .replace("\r", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(clean, ignoreCase = true) }
            .joinToString("\n")
            .ifEmpty { "TIMEOUT" }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        commandMutex.withLock { closeInternal() }
    }

    private fun closeInternal() {
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        inputStream = null
        outputStream = null
        socket = null
        activeTxHeader = ""
        activeRxHeader = ""
        activeInitCmd = ""
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val OBD_KEYWORDS = listOf(
            "OBD", "ELM", "VGATE", "VLINKER", "KONNWEI", "CARISTA", "SCAN", "V-LINK", "CHX"
        )

        /**
         * Strict compile-time & runtime read-only safety gate.
         * Explicitly blocks Mode 04 (Clear DTCs), 11 (ECU Reset), 14 (Clear UDS DTCs),
         * 2E (WriteDataById), 31 (RoutineControl), 2F (IOControl), 27 (SecurityAccess), etc.
         */
        fun assertReadOnlyCommand(command: String) {
            val cmd = command.trim().replace(" ", "").uppercase(Locale.ROOT)
            val allowed = cmd.startsWith("AT") ||
                cmd.startsWith("01") ||
                cmd.startsWith("02") ||
                cmd == "03" ||
                cmd == "07" ||
                cmd.startsWith("09") ||
                cmd == "0A" ||
                cmd == "1001" ||
                cmd == "1003" ||
                cmd.startsWith("19") ||
                cmd.startsWith("22") ||
                cmd.startsWith("3E")
            if (!allowed) {
                throw SecurityException("Blocked non-read-only command: $cmd")
            }
        }
    }
}
