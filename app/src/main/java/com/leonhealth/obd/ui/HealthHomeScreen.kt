package com.leonhealth.obd.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.leonhealth.obd.model.BluetoothDeviceItem
import com.leonhealth.obd.model.ConnectionState
import com.leonhealth.obd.model.GpsMotionSample
import com.leonhealth.obd.model.HealthSessionState
import com.leonhealth.obd.model.LiveTelemetrySnapshot
import com.leonhealth.obd.model.MotionPhase
import com.leonhealth.obd.model.SavedHealthReport
import com.leonhealth.obd.ui.theme.HealthAmber
import com.leonhealth.obd.ui.theme.HealthCyan
import com.leonhealth.obd.ui.theme.HealthEmerald
import com.leonhealth.obd.ui.theme.HealthRed
import com.leonhealth.obd.viewmodel.HealthViewModel
import java.io.File
import java.util.Locale

@Composable
fun HealthHomeScreen(
    connectionState: ConnectionState,
    statusMessage: String,
    connectedDeviceName: String?,
    pairedDevices: List<BluetoothDeviceItem>,
    lastDeviceAddress: String?,
    telemetry: LiveTelemetrySnapshot,
    gpsMotion: GpsMotionSample,
    sessionState: HealthSessionState,
    recentReports: List<SavedHealthReport>,
    onRequestPermissionsAndRefresh: () -> Unit,
    onConnectDevice: (BluetoothDeviceItem) -> Unit,
    onStartDemo: () -> Unit,
    onDisconnect: () -> Unit,
    onStartHealthDrive: () -> Unit,
    onStopHealthDrive: () -> Unit,
    onMarkEvent: (code: String, label: String) -> Unit,
    onBuildGeminiPrompt: (SavedHealthReport) -> String
) {
    var showBtDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val isReady = connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.DEMO_MODE

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Connection & GPS Readiness Card
        item {
            ConnectionAndGpsCard(
                connectionState = connectionState,
                statusMessage = statusMessage,
                connectedDeviceName = connectedDeviceName,
                gps = gpsMotion,
                onSelectAdapter = {
                    onRequestPermissionsAndRefresh()
                    showBtDialog = true
                },
                onStartDemo = onStartDemo,
                onDisconnect = onDisconnect
            )
        }

        // 2. Live EA288 OBD2 + GPS Motion Profile Strip
        item {
            LiveHealthAndGpsCard(telemetry = telemetry, gps = gpsMotion)
        }

        // 3. Main 2-Phase Health Check & Test-Drive Control Card
        item {
            HealthSessionControlCard(
                isReady = isReady,
                state = sessionState,
                gps = gpsMotion,
                onStart = {
                    onRequestPermissionsAndRefresh()
                    onStartHealthDrive()
                },
                onStop = onStopHealthDrive
            )
        }

        // 4. Test-Drive Event Markers (active during drive)
        item {
            TestDriveMarkersCard(
                isLogging = sessionState.isLogging,
                lastEventLabel = sessionState.lastEventLabel,
                eventCount = sessionState.eventHistory.size,
                onMarkEvent = onMarkEvent
            )
        }

        // 5. Latest Saved Health Report + Share to Gemini
        val latestReport = sessionState.lastSavedReport ?: recentReports.firstOrNull()
        if (latestReport != null) {
            item {
                HealthReportShareCard(
                    title = if (sessionState.lastSavedReport != null) {
                        "Car Health Report Ready for Gemini"
                    } else {
                        "Latest Saved Car Health Report"
                    },
                    report = latestReport,
                    onShare = { shareHealthReport(context, latestReport, onBuildGeminiPrompt(latestReport)) },
                    onCopyPrompt = { copyHealthPrompt(context, latestReport, onBuildGeminiPrompt(latestReport)) }
                )
            }
        }

        // 6. Earlier Health Reports
        val older = if (latestReport != null) {
            recentReports.filterNot { it.fileName == latestReport.fileName }
        } else {
            emptyList()
        }
        if (older.isNotEmpty()) {
            item {
                Text(
                    text = "Previous Health Reports (${older.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(older, key = { it.fileName }) { rep ->
                PreviousReportRow(
                    report = rep,
                    onShare = { shareHealthReport(context, rep, onBuildGeminiPrompt(rep)) }
                )
            }
        }
    }

    if (showBtDialog) {
        BluetoothPickerDialog(
            devices = pairedDevices,
            lastAddress = lastDeviceAddress,
            onRefresh = onRequestPermissionsAndRefresh,
            onSelect = { dev ->
                showBtDialog = false
                onConnectDevice(dev)
            },
            onDismiss = { showBtDialog = false }
        )
    }
}

@Composable
private fun ConnectionAndGpsCard(
    connectionState: ConnectionState,
    statusMessage: String,
    connectedDeviceName: String?,
    gps: GpsMotionSample,
    onSelectAdapter: () -> Unit,
    onStartDemo: () -> Unit,
    onDisconnect: () -> Unit
) {
    val dotColor = when (connectionState) {
        ConnectionState.CONNECTED -> HealthEmerald
        ConnectionState.DEMO_MODE -> HealthCyan
        ConnectionState.CONNECTING -> HealthAmber
        ConnectionState.ERROR -> HealthRed
        ConnectionState.DISCONNECTED -> Color.Gray
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = connectedDeviceName ?: "Seat Leon ST 2.0 TDI 184 PS (7593/AJM)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Compact GPS status pill
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            if (gps.hasFix) HealthEmerald.copy(alpha = 0.16f) else Color.Gray.copy(alpha = 0.18f)
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (gps.hasFix) Icons.Default.GpsFixed else Icons.Default.GpsNotFixed,
                        contentDescription = null,
                        tint = if (gps.hasFix) HealthEmerald else Color.Gray,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (gps.hasFix) {
                            "GPS ±${gps.accuracyM?.toInt() ?: 5}m"
                        } else {
                            "GPS"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (gps.hasFix) HealthEmerald else Color.Gray,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (connectionState == ConnectionState.CONNECTED ||
                    connectionState == ConnectionState.DEMO_MODE ||
                    connectionState == ConnectionState.CONNECTING
                ) {
                    Button(
                        onClick = onDisconnect,
                        colors = ButtonDefaults.buttonColors(containerColor = HealthRed),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Disconnect")
                    }
                } else {
                    Button(
                        onClick = onSelectAdapter,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Connect OBD2")
                    }
                    FilledTonalButton(onClick = onStartDemo) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Demo")
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveHealthAndGpsCard(
    telemetry: LiveTelemetrySnapshot,
    gps: GpsMotionSample
) {
    val phaseColor = when (gps.motionPhase) {
        MotionPhase.ACCEL -> HealthAmber
        MotionPhase.CRUISE -> HealthEmerald
        MotionPhase.DECEL -> HealthCyan
        MotionPhase.STOPPED -> Color(0xFF94A3B8)
        MotionPhase.NO_GPS -> Color.Gray
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // GPS Motion Profile Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricPill(
                    label = "Motion Phase",
                    value = gps.motionPhase.label,
                    color = phaseColor,
                    modifier = Modifier.weight(1.1f)
                )
                MetricPill(
                    label = "GPS Speed",
                    value = gps.speedKmh?.let { "${it.toInt()} km/h" } ?: "--",
                    color = HealthCyan,
                    modifier = Modifier.weight(1f)
                )
                MetricPill(
                    label = "Slope / Dist",
                    value = buildString {
                        append(gps.gradePct?.let { String.format(Locale.ROOT, "%+.0f%%", it) } ?: "--")
                        append(" • ")
                        append(String.format(Locale.ROOT, "%.1fkm", gps.totalDistKm))
                    },
                    color = HealthEmerald,
                    modifier = Modifier.weight(1.2f)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))

            // Core EA288 2.0 TDI 184 PS Health Metrics Row 1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CompactStat("Coolant", telemetry.coolantC?.let { "${it.toInt()}°C" } ?: "--")
                CompactStat(
                    label = if (telemetry.oilTempC != null) "Oil" else "Intake",
                    value = (telemetry.oilTempC ?: telemetry.intakeC)?.let { "${it.toInt()}°C" } ?: "--"
                )
                CompactStat(
                    "Boost",
                    telemetry.boostMapKpa?.let { String.format(Locale.ROOT, "%.2f bar", it / 100.0) } ?: "--"
                )
                CompactStat("Rail", telemetry.fuelRailBar?.let { "${it.toInt()} bar" } ?: "--")
            }

            // Core EA288 Engine Health Metrics Row 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CompactStat("RPM", telemetry.rpm?.let { "${it.toInt()}" } ?: "--")
                CompactStat("Load", telemetry.engineLoadPct?.let { "${it.toInt()}%" } ?: "--")
                CompactStat(
                    "DPF Soot",
                    telemetry.dpfSootCalcG?.let { String.format(Locale.ROOT, "%.1fg", it) } ?: "--"
                )
                CompactStat("Volt", telemetry.voltageV?.let { String.format(Locale.ROOT, "%.1fV", it) } ?: "--")
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.ExtraBold,
            color = color,
            maxLines = 1
        )
    }
}

@Composable
private fun CompactStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun HealthSessionControlCard(
    isReady: Boolean,
    state: HealthSessionState,
    gps: GpsMotionSample,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (state.isLogging) {
                HealthRed.copy(alpha = 0.12f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            }
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (state.isLogging) Icons.Default.FiberManualRecord else Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = when {
                            state.isLogging -> HealthRed
                            state.isScanningStatic -> HealthAmber
                            else -> HealthEmerald
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            state.isScanningStatic -> "STATIC MQB SCAN..."
                            state.isReconnecting -> "RECONNECTING..."
                            state.isLogging -> "LOGGING HEALTH + GPS"
                            else -> "CAR HEALTH CHECK"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (state.isLogging || state.sampleCount > 0) {
                    Text(
                        text = HealthViewModel.formatDuration(state.elapsedSeconds),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        color = if (state.isLogging) HealthRed else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = if (state.scanProgressText.isNotBlank()) state.scanProgressText else state.statusNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (state.startSnapshot != null) {
                Spacer(Modifier.height(8.dp))
                val snap = state.startSnapshot
                val totalSec = (gps.stoppedSeconds + gps.movingSeconds).coerceAtLeast(1L)
                val stoppedPct = ((gps.stoppedSeconds * 100L) / totalSec).toInt()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0B1120))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Static Scan: ${snap.shortDtcSummary()} • ${snap.supportedMode01Pids.size} PIDs",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (snap.totalFaultCount > 0) HealthAmber else HealthEmerald,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (snap.dpfOilAshG != null || snap.dpfDistSinceRegenKm != null) {
                        Text(
                            text = buildString {
                                append("DPF Ash: ")
                                append(snap.dpfOilAshG?.let { String.format(Locale.ROOT, "%.1fg/75g", it) } ?: "--")
                                append(" • Last Regen: ")
                                append(snap.dpfDistSinceRegenKm?.let { String.format(Locale.ROOT, "%.0f km", it) } ?: "--")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = HealthAmber
                        )
                    }
                    Text(
                        text = "Samples: ${state.sampleCount} • Stopped: ${stoppedPct}% • Moving: ${100 - stoppedPct}% • Dist: ${String.format(Locale.ROOT, "%.2f", gps.totalDistKm)} km",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = HealthCyan
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            if (state.isScanningStatic) {
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Reading MQB ECUs (Read-Only)...", fontWeight = FontWeight.Bold)
                }
            } else if (state.isLogging) {
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = HealthRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("STOP & SAVE HEALTH REPORT", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
            } else {
                Button(
                    onClick = onStart,
                    enabled = isReady,
                    colors = ButtonDefaults.buttonColors(containerColor = HealthEmerald),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isReady) "START STATIC SCAN & TEST DRIVE" else "CONNECT OBD2 FIRST",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = if (isReady) Color(0xFF022C22) else Color.LightGray
                    )
                }
            }
        }
    }
}

@Composable
private fun TestDriveMarkersCard(
    isLogging: Boolean,
    lastEventLabel: String?,
    eventCount: Int,
    onMarkEvent: (code: String, label: String) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Test-Drive Event Markers",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isLogging) "$eventCount marked" else "Active during drive",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { onMarkEvent("IDLE_WARM", "Idle Warm") },
                    enabled = isLogging,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.DirectionsCar, contentDescription = null, tint = HealthCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Idle Warm", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                FilledTonalButton(
                    onClick = { onMarkEvent("HARD_ACCEL_PULL", "Hard Accel") },
                    enabled = isLogging,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = HealthAmber, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Hard Accel", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { onMarkEvent("STEADY_CRUISE", "Steady Cruise") },
                    enabled = isLogging,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Steady Cruise", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Button(
                    onClick = { onMarkEvent("NOTICED_ISSUE", "Noticed Noise / Issue") },
                    enabled = isLogging,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEA580C)),
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Issue / Noise", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            if (!lastEventLabel.isNullOrBlank()) {
                Text(
                    text = "Last marker: $lastEventLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = HealthEmerald,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun HealthReportShareCard(
    title: String,
    report: SavedHealthReport,
    onShare: () -> Unit,
    onCopyPrompt: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = HealthEmerald.copy(alpha = 0.14f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = HealthEmerald
            )
            Text(
                text = report.publicDisplayPath,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "${HealthViewModel.formatDuration(report.durationSeconds)} • ${String.format(Locale.ROOT, "%.2f", report.distanceKm)} km • ${report.stoppedPct}% stopped • ${report.sampleCount} rows (${report.sizeKb} KB)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "ECUs / DTCs: ${report.dtcSummary}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onShare,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Share, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Share Health Report to Gemini", fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = onCopyPrompt,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Copy Gemini Health Prompt")
            }
        }
    }
}

@Composable
private fun PreviousReportRow(
    report: SavedHealthReport,
    onShare: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = report.fileName,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "${report.createdAtDisplay} • ${String.format(Locale.ROOT, "%.1f", report.distanceKm)} km • ${report.sampleCount} rows",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onShare) {
            Icon(Icons.Default.Share, contentDescription = "Share report", tint = HealthEmerald)
        }
    }
}

private fun shareHealthReport(context: Context, report: SavedHealthReport, prompt: String) {
    val file = File(report.internalFilePath)
    if (!file.exists()) {
        Toast.makeText(context, "Report file not found on device", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Leon Health Prompt", prompt))

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Seat Leon ST 2.0 TDI Health Report (${report.fileName})")
            putExtra(Intent.EXTRA_TEXT, prompt)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Car Health Report to Gemini"))
    } catch (e: Exception) {
        Toast.makeText(context, "Share error: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

private fun copyHealthPrompt(context: Context, report: SavedHealthReport, prompt: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Leon Health Prompt", prompt))
    Toast.makeText(
        context,
        "Prompt copied! Attach ${report.publicDisplayPath} in Gemini and paste.",
        Toast.LENGTH_LONG
    ).show()
}

@Composable
private fun BluetoothPickerDialog(
    devices: List<BluetoothDeviceItem>,
    lastAddress: String?,
    onRefresh: () -> Unit,
    onSelect: (BluetoothDeviceItem) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Select Bluetooth OBD2")
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }
        },
        text = {
            if (devices.isEmpty()) {
                Text(
                    "No paired Bluetooth devices found. Pair your ELM327 adapter in Android Bluetooth settings and tap Refresh.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                LazyColumn(
                    modifier = Modifier.height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(devices) { dev ->
                        val isLast = dev.address == lastAddress
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (dev.isLikelyObdAdapter || isLast) {
                                        HealthEmerald.copy(alpha = 0.14f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable { onSelect(dev) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (dev.isLikelyObdAdapter) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                                contentDescription = null,
                                tint = if (dev.isLikelyObdAdapter) HealthEmerald else Color.Gray
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = dev.name, fontWeight = FontWeight.Bold)
                                Text(
                                    text = buildString {
                                        append(dev.address)
                                        if (dev.isLikelyObdAdapter) append(" • OBD Adapter")
                                        if (isLast) append(" • Last Used")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    }
                }
            }
        },
        confirmButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
