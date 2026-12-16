package com.leonhealth.obd.model

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    DEMO_MODE,
    ERROR
}

data class BluetoothDeviceItem(
    val name: String,
    val address: String,
    val isLikelyObdAdapter: Boolean
)

data class EcuDtcResult(
    val ecuName: String,
    val txHeader: String,
    val rxHeader: String,
    val reachable: Boolean,
    val obdStoredCodes: List<String> = emptyList(),
    val obdPendingCodes: List<String> = emptyList(),
    val obdPermanentCodes: List<String> = emptyList(),
    val manufacturerCodes: List<String> = emptyList(),
    val rawHex: String = ""
) {
    val allCodes: List<String>
        get() = (obdStoredCodes + obdPendingCodes + obdPermanentCodes + manufacturerCodes).distinct()
}

data class StaticHealthSnapshot(
    val phase: String,
    val timestampIso: String,
    val vin: String = "N/A",
    val calId: String = "N/A",
    val ecuPartNumber: String = "N/A",
    val ecuSoftwareVersion: String = "N/A",
    val milOn: Boolean = false,
    val milDtcCount: Int = 0,
    val readinessSummary: String = "N/A",
    val distWithMilKm: Int? = null,
    val distSinceClearKm: Int? = null,
    val warmupsSinceClear: Int? = null,
    val restingVoltageV: Double? = null,
    val dpfSootCalcG: Double? = null,
    val dpfSootMeasG: Double? = null,
    val dpfOilAshG: Double? = null,
    val dpfDistSinceRegenKm: Double? = null,
    val supportedMode01Pids: Set<Int> = emptySet(),
    val ecuDtcResults: List<EcuDtcResult> = emptyList(),
    val freezeFrameSummary: String = "None"
) {
    val totalFaultCount: Int
        get() = ecuDtcResults.sumOf { it.allCodes.size }

    val reachableEcuCount: Int
        get() = ecuDtcResults.count { it.reachable }

    fun shortDtcSummary(): String {
        val codes = ecuDtcResults.flatMap { ecu ->
            ecu.allCodes.map { "${ecu.ecuName.substringBefore(" ")}:$it" }
        }.distinct()
        return if (codes.isEmpty()) "0 faults across $reachableEcuCount ECUs" else codes.joinToString(", ")
    }
}

enum class MotionPhase(val label: String) {
    NO_GPS("NO_GPS"),
    STOPPED("STOPPED"),
    ACCEL("ACCEL"),
    CRUISE("CRUISE"),
    DECEL("DECEL")
}

data class GpsMotionSample(
    val hasFix: Boolean = false,
    val accuracyM: Float? = null,
    val speedKmh: Double? = null,
    val altitudeM: Double? = null,
    val gradePct: Double? = null,
    val accelMps2: Double? = null,
    val totalDistKm: Double = 0.0,
    val motionPhase: MotionPhase = MotionPhase.NO_GPS,
    val stoppedSeconds: Long = 0L,
    val movingSeconds: Long = 0L,
    val accelSeconds: Long = 0L,
    val cruiseSeconds: Long = 0L,
    val decelSeconds: Long = 0L,
    val maxSpeedKmh: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val elevationLossM: Double = 0.0
)

data class LiveTelemetrySnapshot(
    val rpm: Double? = null,
    val obdSpeedKmh: Double? = null,
    val engineLoadPct: Double? = null,
    val coolantC: Double? = null,
    val oilTempC: Double? = null,
    val intakeC: Double? = null,
    val boostMapKpa: Double? = null,
    val baroKpa: Double? = null,
    val fuelRailBar: Double? = null,
    val mafGps: Double? = null,
    val egrCmdPct: Double? = null,
    val egrErrPct: Double? = null,
    val pedalPct: Double? = null,
    val dpfSootCalcG: Double? = null,
    val dpfSootMeasG: Double? = null,
    val dpfDiffPressHpa: Double? = null,
    val dpfInletTempC: Double? = null,
    val dpfOutletTempC: Double? = null,
    val voltageV: Double? = null
)

data class DriveEventRecord(
    val timestampIso: String,
    val elapsedSeconds: Long,
    val code: String,
    val label: String
)

data class SavedHealthReport(
    val fileName: String,
    val internalFilePath: String,
    val publicDisplayPath: String,
    val createdAtDisplay: String,
    val durationSeconds: Long,
    val sampleCount: Int,
    val distanceKm: Double,
    val stoppedPct: Int,
    val dtcSummary: String,
    val sizeKb: Long
)

data class HealthSessionState(
    val isScanningStatic: Boolean = false,
    val scanProgressText: String = "",
    val isLogging: Boolean = false,
    val isReconnecting: Boolean = false,
    val statusNote: String = "100% Read-Only • Connect OBD2 adapter to start car health check",
    val activeFileName: String? = null,
    val startedAtMs: Long = 0L,
    val elapsedSeconds: Long = 0L,
    val sampleCount: Int = 0,
    val minVoltageV: Double? = null,
    val maxCoolantC: Double? = null,
    val maxOilTempC: Double? = null,
    val maxBoostBar: Double? = null,
    val maxRailBar: Double? = null,
    val startSnapshot: StaticHealthSnapshot? = null,
    val endSnapshot: StaticHealthSnapshot? = null,
    val lastEventLabel: String? = null,
    val eventHistory: List<DriveEventRecord> = emptyList(),
    val lastSavedReport: SavedHealthReport? = null
)
