package com.leonhealth.obd.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.leonhealth.obd.model.DriveEventRecord
import com.leonhealth.obd.model.GpsMotionSample
import com.leonhealth.obd.model.LiveTelemetrySnapshot
import com.leonhealth.obd.model.SavedHealthReport
import com.leonhealth.obd.model.StaticHealthSnapshot
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash-safe CSV logger & AI Health Report exporter for 2015 Seat Leon ST 2.0 TDI 184 PS (7593/AJM000697).
 * Writes each ~1 Hz row directly to disk and exports the final report to Downloads/LeonHealth/.
 */
class HealthReportManager(private val context: Context) {

    private var activeRawFile: File? = null
    private var activeWriter: BufferedWriter? = null
    private var activeFileName = ""
    private var sessionStartMs = 0L
    private var sessionStartIso = ""
    private var startSnapshot: StaticHealthSnapshot? = null

    private var rowCount = 0
    private var minVolt: Double? = null
    private var maxVolt: Double? = null
    private var maxCoolant: Double? = null
    private var minCoolantAfterWarm: Double? = null
    private var reachedWarm80C = false
    private var maxOilTemp: Double? = null
    private var maxIntakeC: Double? = null
    private var maxBoostKpa: Double? = null
    private var maxRailBar: Double? = null
    private var maxRpm: Double? = null
    private var maxDpfDiffHpa: Double? = null
    private var speedDiffSum = 0.0
    private var speedDiffCount = 0
    private val events = mutableListOf<DriveEventRecord>()

    private fun getLogsDir(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        val dir = File(base, "health_logs")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    @Synchronized
    fun startSession(staticStart: StaticHealthSnapshot?): String {
        closeWriterQuietly()
        sessionStartMs = System.currentTimeMillis()
        val fileTs = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date(sessionStartMs))
        sessionStartIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(Date(sessionStartMs))
        activeFileName = "leon_health_$fileTs.csv"
        startSnapshot = staticStart

        rowCount = 0
        minVolt = staticStart?.restingVoltageV
        maxVolt = staticStart?.restingVoltageV
        maxCoolant = null
        minCoolantAfterWarm = null
        reachedWarm80C = false
        maxOilTemp = null
        maxIntakeC = null
        maxBoostKpa = null
        maxRailBar = null
        maxRpm = null
        maxDpfDiffHpa = null
        speedDiffSum = 0.0
        speedDiffCount = 0
        events.clear()

        val rawTemp = File(getLogsDir(), "$activeFileName.tmp")
        activeRawFile = rawTemp
        activeWriter = BufferedWriter(FileWriter(rawTemp, false)).apply {
            write(CSV_COLUMNS)
            newLine()
            flush()
        }
        return activeFileName
    }

    @Synchronized
    fun appendRow(
        telemetry: LiveTelemetrySnapshot,
        gps: GpsMotionSample,
        eventMarker: String = ""
    ): Int {
        val writer = activeWriter ?: return rowCount
        val nowMs = System.currentTimeMillis()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.ROOT).format(Date(nowMs))
        val elapsed = ((nowMs - sessionStartMs).coerceAtLeast(0L)) / 1000.0

        telemetry.voltageV?.let { v ->
            minVolt = minVolt?.let { minOf(it, v) } ?: v
            maxVolt = maxVolt?.let { maxOf(it, v) } ?: v
        }
        telemetry.coolantC?.let { c ->
            maxCoolant = maxCoolant?.let { maxOf(it, c) } ?: c
            if (c >= 80.0) reachedWarm80C = true
            if (reachedWarm80C) {
                minCoolantAfterWarm = minCoolantAfterWarm?.let { minOf(it, c) } ?: c
            }
        }
        telemetry.oilTempC?.let { t ->
            maxOilTemp = maxOilTemp?.let { maxOf(it, t) } ?: t
        }
        telemetry.intakeC?.let { t ->
            maxIntakeC = maxIntakeC?.let { maxOf(it, t) } ?: t
        }
        telemetry.boostMapKpa?.let { b ->
            maxBoostKpa = maxBoostKpa?.let { maxOf(it, b) } ?: b
        }
        telemetry.fuelRailBar?.let { r ->
            maxRailBar = maxRailBar?.let { maxOf(it, r) } ?: r
        }
        telemetry.rpm?.let { r ->
            maxRpm = maxRpm?.let { maxOf(it, r) } ?: r
        }
        telemetry.dpfDiffPressHpa?.let { dp ->
            maxDpfDiffHpa = maxDpfDiffHpa?.let { maxOf(it, dp) } ?: dp
        }
        if (gps.hasFix && gps.speedKmh != null && telemetry.obdSpeedKmh != null && gps.speedKmh >= 30.0) {
            speedDiffSum += (telemetry.obdSpeedKmh - gps.speedKmh)
            speedDiffCount++
        }

        val line = listOf(
            iso,
            String.format(Locale.ROOT, "%.1f", elapsed),
            gps.motionPhase.label,
            gps.speedKmh?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            telemetry.obdSpeedKmh?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            gps.altitudeM?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            gps.gradePct?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            gps.accelMps2?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "",
            String.format(Locale.ROOT, "%.3f", gps.totalDistKm),
            telemetry.rpm?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.engineLoadPct?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            telemetry.coolantC?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.oilTempC?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.intakeC?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.boostMapKpa?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.baroKpa?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.fuelRailBar?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.mafGps?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "",
            telemetry.egrCmdPct?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            telemetry.egrErrPct?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            telemetry.pedalPct?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            telemetry.dpfSootCalcG?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "",
            telemetry.dpfSootMeasG?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "",
            telemetry.dpfDiffPressHpa?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "",
            telemetry.dpfInletTempC?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.dpfOutletTempC?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "",
            telemetry.voltageV?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "",
            eventMarker.replace(",", ";")
        ).joinToString(",")

        writer.write(line)
        writer.newLine()
        writer.flush()
        rowCount++
        return rowCount
    }

    @Synchronized
    fun recordEvent(code: String, label: String): DriveEventRecord {
        val nowMs = System.currentTimeMillis()
        val iso = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(nowMs))
        val elapsedSec = ((nowMs - sessionStartMs).coerceAtLeast(0L)) / 1000L
        val rec = DriveEventRecord(iso, elapsedSec, code, label)
        events.add(rec)
        return rec
    }

    @Synchronized
    fun finishSession(
        endSnapshot: StaticHealthSnapshot?,
        finalGps: GpsMotionSample
    ): SavedHealthReport? {
        closeWriterQuietly()
        val rawFile = activeRawFile ?: return null
        if (!rawFile.exists()) return null

        val endMs = System.currentTimeMillis()
        val endIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).format(Date(endMs))
        val durationSec = ((endMs - sessionStartMs).coerceAtLeast(0L)) / 1000L

        val totalGpsSec = (finalGps.stoppedSeconds + finalGps.movingSeconds).coerceAtLeast(1L)
        val stoppedPct = ((finalGps.stoppedSeconds * 100L) / totalGpsSec).toInt()

        val finalFile = File(getLogsDir(), activeFileName)
        val header = buildHealthReportHeader(
            startIso = sessionStartIso,
            endIso = endIso,
            durationSec = durationSec,
            startSnap = startSnapshot,
            endSnap = endSnapshot,
            gps = finalGps,
            stoppedPct = stoppedPct
        )

        BufferedWriter(FileWriter(finalFile, false)).use { out ->
            out.write(header)
            rawFile.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    out.write(line)
                    out.newLine()
                }
            }
            out.flush()
        }
        runCatching { rawFile.delete() }

        val publicPath = exportToPublicDownloads(finalFile, activeFileName)
        val dtcSummary = endSnapshot?.shortDtcSummary()
            ?: startSnapshot?.shortDtcSummary()
            ?: "Not scanned"
        val sizeKb = ((finalFile.length() + 1023L) / 1024L).coerceAtLeast(1L)
        activeRawFile = null

        return SavedHealthReport(
            fileName = activeFileName,
            internalFilePath = finalFile.absolutePath,
            publicDisplayPath = publicPath,
            createdAtDisplay = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).format(Date(endMs)),
            durationSeconds = durationSec,
            sampleCount = rowCount,
            distanceKm = finalGps.totalDistKm,
            stoppedPct = stoppedPct,
            dtcSummary = dtcSummary,
            sizeKb = sizeKb
        )
    }

    fun listRecentReports(): List<SavedHealthReport> {
        val dir = getLogsDir()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".csv") }
            ?.sortedByDescending { it.lastModified() }
            ?: return emptyList()

        return files.take(10).map { f ->
            var duration = 0L
            var samples = 0
            var distKm = 0.0
            var stoppedPct = 0
            var dtcSummary = "See report"
            runCatching {
                f.bufferedReader().useLines { lines ->
                    for (line in lines.take(75)) {
                        when {
                            line.startsWith("# Duration_Seconds:") ->
                                duration = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                            line.startsWith("# Total_Samples:") ->
                                samples = line.substringAfter(":").trim().toIntOrNull() ?: 0
                            line.startsWith("# GPS_Distance_km:") ->
                                distKm = line.substringAfter(":").trim().toDoubleOrNull() ?: 0.0
                            line.startsWith("# GPS_Stopped_Pct:") ->
                                stoppedPct = line.substringAfter(":").trim().toIntOrNull() ?: 0
                            line.startsWith("# End_DTC_Summary:") ->
                                dtcSummary = line.substringAfter(":").trim()
                        }
                    }
                }
            }
            SavedHealthReport(
                fileName = f.name,
                internalFilePath = f.absolutePath,
                publicDisplayPath = "Downloads/LeonHealth/${f.name}",
                createdAtDisplay = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).format(Date(f.lastModified())),
                durationSeconds = duration,
                sampleCount = samples,
                distanceKm = distKm,
                stoppedPct = stoppedPct,
                dtcSummary = dtcSummary,
                sizeKb = ((f.length() + 1023L) / 1024L).coerceAtLeast(1L)
            )
        }
    }

    fun buildGeminiHealthPrompt(report: SavedHealthReport): String = buildString {
        appendLine("Please act as a master VAG / SEAT diesel diagnostic technician and analyze the attached Car Health & GPS Test-Drive CSV report (${report.fileName}) from my 2015 Seat Leon ST (5F / MQB) 2.0 TDI 184 PS / 135 kW (HSN 7593 / TSN AJM000697, Engine EA288 CUNA/CUPA, 6-speed manual).")
        appendLine()
        appendLine("Please evaluate EVERY subsystem using both the static multi-ECU scan header and the ~1 Hz OBD2 + GPS motion telemetry:")
        appendLine("1. **Fault Codes & MQB Multi-ECU Health**: Analyze all Start & End DTCs across Engine (7E0), CAN Gateway (710), BCM (70E), ABS/ESC (713), Instrument Cluster (714), EPS (712), Airbag (715), and HVAC/Climatronic (746), plus Readiness Monitors and ECU Part/SW ID.")
        appendLine("2. **EA288 Cooling System & Switchable Water Pump**: Analyze `coolant_c` warm-up curve, check for sudden temperature spikes (known 2015 EA288 switchable water-pump sleeve sticking issue), and check if temperature drops during `CRUISE` or downhill (`gps_grade_pct < 0`) `DECEL` phases (thermostat check).")
        appendLine("3. **VTG Turbocharger, Water-to-Air Intercooler & EGR**: Compare `boost_map_kpa` (expect ~100 kPa idle up to ~250-260 kPa full load on 184 PS TDI), `intake_c` (check water-to-air charge cooler heat-soak / circulation), `maf_gps`, `egr_cmd_pct`, and `egr_err_pct` against `rpm`, `engine_load_pct`, `gps_grade_pct`, and `ACCEL` phases.")
        appendLine("4. **Common-Rail Fuel Injection (EA288 2.0 TDI)**: Evaluate `fuel_rail_bar` stability at `STOPPED` idle (~250-320 bar) and peak pressure under `ACCEL` / uphill load (up to ~1800-2000 bar).")
        appendLine("5. **DPF Health, Soot Divergence & Oil Ash Reserve**: Compare `dpf_soot_calc_g` vs. `dpf_soot_meas_g` (large divergence hints at G505 diff-pressure sensor or ash packing), evaluate `DPF_Oil_Ash_g` against the ~70-80 g EA288 limit (critical on 2015 CUNA/CUPA due to oil consumption risk), `DPF_Dist_Since_Regen_km`, `dpf_diff_press_hpa`, and `dpf_inlet_temp_c`/`dpf_outlet_temp_c` if present.")
        appendLine("6. **Oil Temperature & Thermal Load**: Evaluate `oil_temp_c` (if supported) relative to `coolant_c` and load phases (normal ~85-108°C, >120°C indicates heavy thermal load or cooling restriction).")
        appendLine("7. **12V Battery, MQB Smart Alternator & Speedometer Calibration**: Evaluate resting voltage, minimum voltage drop, recuperation/charging behavior during `STOPPED`/`CRUISE`/`DECEL`, and `gps_speed_kmh` vs. `obd_speed_kmh`.")
        appendLine()
        append("Finish with a clear **Overall Car Health Scorecard (0-100 per subsystem)**, prioritized list of any anomalies found, and concrete preventive maintenance recommendations for a 2015 Seat Leon ST 2.0 TDI 184 PS (EA288, 6-speed manual).")
    }

    private fun buildHealthReportHeader(
        startIso: String,
        endIso: String,
        durationSec: Long,
        startSnap: StaticHealthSnapshot?,
        endSnap: StaticHealthSnapshot?,
        gps: GpsMotionSample,
        stoppedPct: Int
    ): String = buildString {
        appendLine("# === SEAT LEON ST 2.0 TDI READ-ONLY CAR HEALTH & GPS TEST-DRIVE REPORT (LeonHealth v1.0) ===")
        appendLine("# Mode: 100% READ-ONLY (Zero ECU writes, resets, coding, or clears executed)")
        appendLine("# Vehicle: Seat Leon ST (5F / MQB) 2.0 TDI 184 PS (135 kW) | Year: 2015 | HSN: 7593 | TSN: AJM000697 | Engine: EA288 (CUNA/CUPA) | Gearbox: 6-Speed Manual")
        appendLine("# VIN: ${startSnap?.vin ?: "N/A"} | ECU_Cal_ID: ${startSnap?.calId ?: "N/A"} | ECU_Part_No: ${startSnap?.ecuPartNumber ?: "N/A"} | ECU_SW: ${startSnap?.ecuSoftwareVersion ?: "N/A"}")
        appendLine("# Session_Start: $startIso | Session_End: $endIso")
        appendLine("# Duration_Seconds: $durationSec")
        appendLine("# Total_Samples: $rowCount")
        appendLine("# --- Static Vehicle & Readiness Baseline ---")
        appendLine("# Readiness_Start: ${startSnap?.readinessSummary ?: "N/A"}")
        appendLine("# Distance_With_MIL_km: ${startSnap?.distWithMilKm ?: "N/A"} | Distance_Since_Clear_km: ${startSnap?.distSinceClearKm ?: "N/A"} | Warmups_Since_Clear: ${startSnap?.warmupsSinceClear ?: "N/A"}")
        appendLine("# Freeze_Frame_Snapshot: ${startSnap?.freezeFrameSummary ?: "None"}")
        appendLine("# Supported_Mode01_PIDs_Hex: ${startSnap?.supportedMode01Pids?.sorted()?.joinToString(",") { String.format(Locale.ROOT, "%02X", it) } ?: "N/A"}")
        appendLine("# Resting_Voltage_V: ${startSnap?.restingVoltageV?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"} | Drive_Voltage_Min_Max_V: ${minVolt?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"} .. ${maxVolt?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"}")
        appendLine("# Coolant_Max_C: ${maxCoolant?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"} | Coolant_Min_After_80C: ${minCoolantAfterWarm?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"} | Oil_Max_C: ${maxOilTemp?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"} | Intake_Max_C: ${maxIntakeC?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"}")
        appendLine("# Max_Boost_MAP_kPa: ${maxBoostKpa?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"} | Max_Fuel_Rail_bar: ${maxRailBar?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"} | Max_RPM: ${maxRpm?.let { String.format(Locale.ROOT, "%.0f", it) } ?: "N/A"} | Max_DPF_Diff_hPa: ${maxDpfDiffHpa?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "N/A"}")
        appendLine("# DPF_Soot_Calc_Start_End_g: ${startSnap?.dpfSootCalcG?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"} -> ${endSnap?.dpfSootCalcG?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"} | DPF_Soot_Meas_Start_End_g: ${startSnap?.dpfSootMeasG?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"} -> ${endSnap?.dpfSootMeasG?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "N/A"}")
        appendLine("# DPF_Oil_Ash_g: ${startSnap?.dpfOilAshG?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "N/A"} (EA288 limit ~70-80 g) | DPF_Dist_Since_Regen_km: ${startSnap?.dpfDistSinceRegenKm?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "N/A"}")
        appendLine("# --- Phone GPS Motion Profile Summary (Privacy-Safe: No Raw Lat/Lon Stored) ---")
        appendLine("# GPS_Distance_km: ${String.format(Locale.ROOT, "%.2f", gps.totalDistKm)}")
        appendLine("# GPS_Max_Speed_kmh: ${String.format(Locale.ROOT, "%.1f", gps.maxSpeedKmh)}")
        appendLine("# GPS_Stopped_Pct: $stoppedPct")
        appendLine("# GPS_Phase_Breakdown_Seconds: STOPPED=${gps.stoppedSeconds}s | MOVING=${gps.movingSeconds}s (ACCEL=${gps.accelSeconds}s, CRUISE=${gps.cruiseSeconds}s, DECEL=${gps.decelSeconds}s)")
        appendLine("# GPS_Elevation_Gain_Loss_m: +${String.format(Locale.ROOT, "%.0f", gps.elevationGainM)}m / -${String.format(Locale.ROOT, "%.0f", gps.elevationLossM)}m")
        val avgSpdDiff = if (speedDiffCount > 0) String.format(Locale.ROOT, "%+.1f km/h", speedDiffSum / speedDiffCount) else "N/A"
        appendLine("# OBD_vs_GPS_Avg_Speed_Offset: $avgSpdDiff (at >=30 km/h)")
        if (events.isNotEmpty()) {
            appendLine("# Driver_Events: ${events.joinToString(" | ") { "${it.elapsedSeconds}s (${it.timestampIso}): ${it.code}" }}")
        }
        appendLine("# --- Start-of-Drive Multi-ECU Fault Scan (MQB) ---")
        appendLine("# Start_DTC_Summary: ${startSnap?.shortDtcSummary() ?: "Not scanned"}")
        startSnap?.ecuDtcResults?.forEach { ecu ->
            appendLine("# START_ECU [${ecu.txHeader}/${ecu.rxHeader}] ${ecu.ecuName}: reachable=${ecu.reachable} | codes=${ecu.allCodes.joinToString(";").ifEmpty { "NONE" }} | raw=${ecu.rawHex}")
        }
        appendLine("# --- End-of-Drive Fault Rescan (MQB) ---")
        appendLine("# End_DTC_Summary: ${endSnap?.shortDtcSummary() ?: "Not scanned"}")
        endSnap?.ecuDtcResults?.forEach { ecu ->
            appendLine("# END_ECU [${ecu.txHeader}/${ecu.rxHeader}] ${ecu.ecuName}: reachable=${ecu.reachable} | codes=${ecu.allCodes.joinToString(";").ifEmpty { "NONE" }} | raw=${ecu.rawHex}")
        }
        appendLine("# --- CSV Columns ---")
        appendLine("# motion_phase = STOPPED / ACCEL / CRUISE / DECEL / NO_GPS (from phone GPS)")
        appendLine("# gps_grade_pct = road slope % (+ uphill, - downhill) | gps_accel_mps2 = longitudinal acceleration (m/s^2)")
        appendLine("# boost_map_kpa = absolute manifold pressure (~100 kPa idle, ~250-260 kPa full boost on EA288 184 PS)")
        appendLine("# fuel_rail_bar = common-rail diesel pressure (~250-320 bar idle, up to ~2000 bar under load)")
        appendLine("# dpf_soot_calc_g / dpf_soot_meas_g = calculated vs. pressure-measured DPF soot mass (g)")
    }

    private fun exportToPublicDownloads(sourceFile: File, fileName: String): String {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/LeonHealth")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    "Downloads/LeonHealth/$fileName"
                } else {
                    sourceFile.absolutePath
                }
            } else {
                @Suppress("DEPRECATION")
                val pubDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "LeonHealth"
                )
                if (!pubDir.exists()) pubDir.mkdirs()
                val dest = File(pubDir, fileName)
                sourceFile.copyTo(dest, overwrite = true)
                "Downloads/LeonHealth/$fileName"
            }
        } catch (_: Exception) {
            sourceFile.absolutePath
        }
    }

    private fun closeWriterQuietly() {
        runCatching { activeWriter?.flush() }
        runCatching { activeWriter?.close() }
        activeWriter = null
    }

    companion object {
        const val CSV_COLUMNS =
            "timestamp_iso,elapsed_s,motion_phase,gps_speed_kmh,obd_speed_kmh,gps_altitude_m,gps_grade_pct,gps_accel_mps2,gps_dist_km,rpm,engine_load_pct,coolant_c,oil_temp_c,intake_c,boost_map_kpa,baro_kpa,fuel_rail_bar,maf_gps,egr_cmd_pct,egr_err_pct,pedal_pct,dpf_soot_calc_g,dpf_soot_meas_g,dpf_diff_press_hpa,dpf_inlet_temp_c,dpf_outlet_temp_c,voltage_v,event_marker"
    }
}
