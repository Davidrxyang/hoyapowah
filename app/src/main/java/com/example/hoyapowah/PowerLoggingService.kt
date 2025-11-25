package com.example.hoyapowah

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class PowerLoggingService : Service() {

    companion object {
        const val EXTRA_INTERVAL_MS = "interval_ms"
        const val EXTRA_STOP_AFTER_MS = "stop_after_ms"
        const val EXTRA_FILE_NAME = "file_name"

        const val EXTRA_TRACK_LEVEL = "track_level"
        const val EXTRA_TRACK_CHARGING = "track_charging"
        const val EXTRA_TRACK_TEMP = "track_temp"
        const val EXTRA_TRACK_VOLTAGE = "track_voltage"
        const val EXTRA_TRACK_CURRENT = "track_current"

        private const val NOTIF_CHANNEL_ID = "power_logger_channel"
        private const val NOTIF_ID = 1
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var csvFile: File
    private var startTimeMs: Long = 0L
    private var stopAfterMs: Long = 0L

    // Metric toggles
    private var trackLevel: Boolean = true
    private var trackCharging: Boolean = true
    private var trackTemp: Boolean = true
    private var trackVoltage: Boolean = true
    private var trackCurrent: Boolean = true

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("hoyapowah starting..."))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val intervalMs = intent?.getLongExtra(EXTRA_INTERVAL_MS, 10_000L) ?: 10_000L
        stopAfterMs = intent?.getLongExtra(EXTRA_STOP_AFTER_MS, 0L) ?: 0L

        val fileName = intent?.getStringExtra(EXTRA_FILE_NAME) ?: "power_log.csv"

        // Use external app-specific directory when possible, fall back to internal
        val dir = getExternalFilesDir("power_logs") ?: filesDir
        if (!dir.exists()) {
            dir.mkdirs()
        }
        csvFile = File(dir, fileName)

        trackLevel = intent?.getBooleanExtra(EXTRA_TRACK_LEVEL, true) ?: true
        trackCharging = intent?.getBooleanExtra(EXTRA_TRACK_CHARGING, true) ?: true
        trackTemp = intent?.getBooleanExtra(EXTRA_TRACK_TEMP, true) ?: true
        trackVoltage = intent?.getBooleanExtra(EXTRA_TRACK_VOLTAGE, true) ?: true
        trackCurrent = intent?.getBooleanExtra(EXTRA_TRACK_CURRENT, true) ?: true

        ensureCsvHeader()

        startTimeMs = System.currentTimeMillis()

        serviceScope.coroutineContext.cancelChildren() // restart loop if started again

        serviceScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val elapsedMs = now - startTimeMs

                // Auto-stop if needed
                if (stopAfterMs > 0 && elapsedMs >= stopAfterMs) {
                    updateNotification("Finished after ${stopAfterMs / 60000} min")
                    stopSelf()
                    break
                }

                val msg = logOneSample(elapsedMs)
                updateNotification(msg)

                delay(intervalMs.coerceAtLeast(500L)) // min 0.5s
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "hoyapowah",
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle("hoyapowah running")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(content: String) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIF_ID, buildNotification(content))
    }

    private fun ensureCsvHeader() {
        if (!csvFile.exists() || csvFile.length() == 0L) {
            csvFile.appendText(
                "timestamp_iso,elapsed_ms,level_percent,is_charging,temperature_c,voltage_mv,current_ma\n"
            )
        }
    }

    private fun logOneSample(elapsedMs: Long): String {
        val tag = "PowerLoggingService"
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager

        var levelStr = ""
        var chargingStr = ""
        var tempStr = ""
        var voltageStr = ""
        var currentStr = ""

        if (trackLevel) {
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            levelStr = level.toString()
        }

        if (trackCurrent || trackCharging || trackTemp || trackVoltage) {
            val intentFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus = registerReceiver(null, intentFilter)

            if (trackCharging) {
                val status = batteryStatus?.getIntExtra("status", -1) ?: -1
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                chargingStr = isCharging.toString()
            }

            if (trackTemp) {
                val tempTenthsC = batteryStatus?.getIntExtra("temperature", -1) ?: -1
                if (tempTenthsC >= 0) {
                    tempStr = String.format(
                        Locale.US,
                        "%.2f",
                        tempTenthsC / 10.0
                    )
                }
            }

            if (trackVoltage) {
                val voltageMv = batteryStatus?.getIntExtra("voltage", -1) ?: -1
                if (voltageMv >= 0) {
                    voltageStr = voltageMv.toString()
                }
            }
        }

        if (trackCurrent) {
            val currentMicroA =
                bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (currentMicroA != Int.MIN_VALUE) {
                val currentMa = currentMicroA / 1000.0
                currentStr = String.format(Locale.US, "%.2f", currentMa)
            }
        }

        val timestampIso = isoNow()

        val line = "%s,%d,%s,%s,%s,%s,%s\n".format(
            Locale.US,
            timestampIso,
            elapsedMs,
            levelStr,
            chargingStr,
            tempStr,
            voltageStr,
            currentStr
        )

        try {
            csvFile.appendText(line)
            Log.d(tag, "Wrote sample to ${csvFile.absolutePath}: $line")
        } catch (e: Exception) {
            Log.e(tag, "Failed to write CSV", e)
        }

        val summaryLevel = if (levelStr.isNotEmpty()) "$levelStr%" else "N/A"
        val summaryCurrent = if (currentStr.isNotEmpty()) "$currentStr mA" else "N/A"
        return "Lvl=$summaryLevel I=$summaryCurrent"
    }

    private fun isoNow(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(System.currentTimeMillis())
    }
}
