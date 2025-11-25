package com.example.hoyapowah

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val requestNotifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* ignore */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Ask notification permission on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            var intervalText by remember { mutableStateOf(TextFieldValue("10000")) } // ms
            var durationMinutesText by remember { mutableStateOf(TextFieldValue("0")) } // 0 = no auto-stop
            var fileNameText by remember { mutableStateOf(TextFieldValue("power_log.csv")) }

            var trackLevel by remember { mutableStateOf(true) }
            var trackCharging by remember { mutableStateOf(true) }
            var trackTemp by remember { mutableStateOf(true) }
            var trackVoltage by remember { mutableStateOf(true) }
            var trackCurrent by remember { mutableStateOf(true) }

            var isRunning by remember { mutableStateOf(false) }

            MaterialTheme {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        modifier = Modifier
                            .padding(16.dp)
                            .fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("hoyapowah", style = MaterialTheme.typography.headlineSmall)
                            Spacer(modifier = Modifier.height(16.dp))

                            // Interval
                            OutlinedTextField(
                                value = intervalText,
                                onValueChange = { intervalText = it },
                                label = { Text("Interval (ms)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            // Duration
                            OutlinedTextField(
                                value = durationMinutesText,
                                onValueChange = { durationMinutesText = it },
                                label = { Text("Auto-stop after (minutes, 0 = no limit)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            // File name
                            OutlinedTextField(
                                value = fileNameText,
                                onValueChange = { fileNameText = it },
                                label = { Text("Output file name (.csv)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            // Metric toggles
                            Text("Track:", style = MaterialTheme.typography.titleSmall)
                            Spacer(modifier = Modifier.height(4.dp))

                            MetricToggleRow("Battery level (%)", trackLevel) { trackLevel = it }
                            MetricToggleRow("Charging state", trackCharging) { trackCharging = it }
                            MetricToggleRow("Temperature (°C)", trackTemp) { trackTemp = it }
                            MetricToggleRow("Voltage (mV)", trackVoltage) { trackVoltage = it }
                            MetricToggleRow("Current (mA)", trackCurrent) { trackCurrent = it }

                            Spacer(modifier = Modifier.height(16.dp))

                            Button(
                                onClick = {
                                    val intervalMs = intervalText.text.toLongOrNull() ?: 10_000L
                                    val durationMinutes =
                                        durationMinutesText.text.toLongOrNull() ?: 0L
                                    val stopAfterMs =
                                        if (durationMinutes > 0) durationMinutes * 60_000L else 0L

                                    // sanitize filename a bit
                                    val rawName = fileNameText.text.ifBlank { "power_log.csv" }
                                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                                    val finalName = if (safeName.endsWith(".csv")) safeName
                                    else "$safeName.csv"

                                    if (!isRunning) {
                                        startLoggingService(
                                            intervalMs = intervalMs,
                                            stopAfterMs = stopAfterMs,
                                            fileName = finalName,
                                            trackLevel = trackLevel,
                                            trackCharging = trackCharging,
                                            trackTemp = trackTemp,
                                            trackVoltage = trackVoltage,
                                            trackCurrent = trackCurrent
                                        )
                                    } else {
                                        stopLoggingService()
                                    }
                                    isRunning = !isRunning
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isRunning) "Stop Logging" else "Start Logging")
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                "Logs are stored in the app's files directory.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun MetricToggleRow(
        label: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }

    private fun startLoggingService(
        intervalMs: Long,
        stopAfterMs: Long,
        fileName: String,
        trackLevel: Boolean,
        trackCharging: Boolean,
        trackTemp: Boolean,
        trackVoltage: Boolean,
        trackCurrent: Boolean
    ) {
        val intent = Intent(this, PowerLoggingService::class.java).apply {
            putExtra(PowerLoggingService.EXTRA_INTERVAL_MS, intervalMs)
            putExtra(PowerLoggingService.EXTRA_STOP_AFTER_MS, stopAfterMs)
            putExtra(PowerLoggingService.EXTRA_FILE_NAME, fileName)
            putExtra(PowerLoggingService.EXTRA_TRACK_LEVEL, trackLevel)
            putExtra(PowerLoggingService.EXTRA_TRACK_CHARGING, trackCharging)
            putExtra(PowerLoggingService.EXTRA_TRACK_TEMP, trackTemp)
            putExtra(PowerLoggingService.EXTRA_TRACK_VOLTAGE, trackVoltage)
            putExtra(PowerLoggingService.EXTRA_TRACK_CURRENT, trackCurrent)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopLoggingService() {
        val intent = Intent(this, PowerLoggingService::class.java)
        stopService(intent)
    }
}
