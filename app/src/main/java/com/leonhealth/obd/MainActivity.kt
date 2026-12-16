package com.leonhealth.obd

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.leonhealth.obd.model.ConnectionState
import com.leonhealth.obd.ui.HealthHomeScreen
import com.leonhealth.obd.ui.theme.HealthEmerald
import com.leonhealth.obd.ui.theme.LeonHealthTheme
import com.leonhealth.obd.viewmodel.HealthViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: HealthViewModel by viewModels()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            LeonHealthTheme {
                val connectionState by viewModel.connectionState.collectAsState()
                val statusMessage by viewModel.statusMessage.collectAsState()
                val connectedDeviceName by viewModel.connectedDeviceName.collectAsState()
                val pairedDevices by viewModel.pairedDevices.collectAsState()
                val liveTelemetry by viewModel.liveTelemetry.collectAsState()
                val gpsMotion by viewModel.gpsMotion.collectAsState()
                val sessionState by viewModel.sessionState.collectAsState()
                val recentReports by viewModel.recentReports.collectAsState()

                val keepScreenOn = connectionState == ConnectionState.CONNECTED ||
                    connectionState == ConnectionState.DEMO_MODE ||
                    sessionState.isLogging

                DisposableEffect(keepScreenOn) {
                    if (keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    onDispose {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    viewModel.refreshPairedDevices()
                    viewModel.startGpsIfPermitted()
                }

                val requestPermissionsAndRefresh = {
                    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        arrayOf(
                            Manifest.permission.BLUETOOTH_CONNECT,
                            Manifest.permission.BLUETOOTH_SCAN,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    } else {
                        arrayOf(
                            Manifest.permission.BLUETOOTH,
                            Manifest.permission.BLUETOOTH_ADMIN,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    }
                    permissionLauncher.launch(perms)
                    viewModel.refreshPairedDevices()
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Scaffold(
                        topBar = {
                            TopAppBar(
                                title = {
                                    Text(
                                        text = "Leon Health",
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                actions = {
                                    Row(
                                        modifier = Modifier
                                            .padding(end = 12.dp)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(HealthEmerald.copy(alpha = 0.16f))
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.VerifiedUser,
                                            contentDescription = null,
                                            tint = HealthEmerald,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "READ-ONLY",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = HealthEmerald,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.surface
                                )
                            )
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            HealthHomeScreen(
                                connectionState = connectionState,
                                statusMessage = statusMessage,
                                connectedDeviceName = connectedDeviceName,
                                pairedDevices = pairedDevices,
                                lastDeviceAddress = viewModel.getLastSavedDeviceAddress(),
                                telemetry = liveTelemetry,
                                gpsMotion = gpsMotion,
                                sessionState = sessionState,
                                recentReports = recentReports,
                                onRequestPermissionsAndRefresh = requestPermissionsAndRefresh,
                                onConnectDevice = { viewModel.connectToDevice(it) },
                                onStartDemo = { viewModel.startDemoMode() },
                                onDisconnect = { viewModel.disconnect() },
                                onStartHealthDrive = { viewModel.startHealthCheckAndDriveLog() },
                                onStopHealthDrive = { viewModel.stopHealthCheckAndSave() },
                                onMarkEvent = { code, label -> viewModel.markDriveEvent(code, label) },
                                onBuildGeminiPrompt = { viewModel.buildGeminiPrompt(it) }
                            )
                        }
                    }
                }
            }
        }
    }
}
