package com.phoneai.assistant.skills

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
)

class DeviceInspector(private val context: Context) {

    fun fullDeviceReport(): String {
        val battery = batterySummary()
        val network = networkSummary()
        val audio = audioSummary()
        val storage = storageSummary()
        val ram = ramSummary()
        val now = SimpleDateFormat("EEE, MMM d yyyy • HH:mm", Locale.getDefault()).format(Date())
        return buildString {
            appendLine("Device Status ($now):")
            appendLine("• Battery: $battery")
            appendLine("• Network: $network")
            appendLine("• Audio: $audio")
            appendLine("• Storage: $storage")
            appendLine("• Memory (RAM): $ram")
            append("• Installed launchable apps: ${listLaunchableApps().size}")
        }
    }

    fun compactSummary(): String =
        "Battery: ${batterySummary()} | Network: ${networkSummary()} | Storage: ${storageSummary()}"

    fun batterySummary(): String {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val chargingState = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "Charging (AC)"
                BatteryManager.BATTERY_PLUGGED_USB -> "Charging (USB)"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Charging (Wireless)"
                else -> "Charging"
            }
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            else -> "Discharging"
        }
        val tempStr = if (tempTenths > 0) " • ${tempTenths / 10.0}°C" else ""
        return if (pct >= 0) "$pct% ($chargingState$tempStr)" else "Unavailable"
    }

    fun networkSummary(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(net) ?: return "Offline"
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Connected"
        }
        val internet = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "Internet OK" else "Limited"
        return "$transport ($internet)"
    }

    fun audioSummary(): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val media = volumePercent(am, AudioManager.STREAM_MUSIC)
        val ring = volumePercent(am, AudioManager.STREAM_RING)
        val alarm = volumePercent(am, AudioManager.STREAM_ALARM)
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Normal"
        }
        return "Ringer $ringer • Media $media% • Ring $ring% • Alarm $alarm%"
    }

    fun storageSummary(): String {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.totalBytes
        val avail = stat.availableBytes
        return "${formatGb(avail)} free of ${formatGb(total)}"
    }

    fun ramSummary(): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return "${formatGb(info.availMem)} available of ${formatGb(info.totalMem)}"
    }

    fun brightnessPercent(): Int {
        val raw = try {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            -1
        }
        return if (raw >= 0) ((raw / 255f) * 100f).roundToInt() else -1
    }

    fun findFlashCameraId(): String? {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) {
            null
        }
    }

    fun listLaunchableApps(): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map {
                InstalledAppInfo(
                    label = it.loadLabel(pm).toString().trim(),
                    packageName = it.activityInfo.packageName,
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun findApp(query: String): InstalledAppInfo? {
        val q = query.trim().lowercase()
        if (q.isBlank()) return null
        val apps = listLaunchableApps()

        val aliases = mapOf(
            "browser" to listOf("chrome", "browser", "firefox", "edge", "brave"),
            "mail" to listOf("gmail", "outlook", "mail", "email"),
            "email" to listOf("gmail", "outlook", "mail"),
            "photos" to listOf("photos", "gallery"),
            "gallery" to listOf("gallery", "photos"),
            "music" to listOf("youtube music", "spotify", "music"),
            "videos" to listOf("youtube", "video"),
            "files" to listOf("files", "file manager", "my files"),
            "store" to listOf("play store", "store"),
            "play store" to listOf("google play store", "play store"),
            "clock" to listOf("clock", "alarm"),
            "alarm" to listOf("clock", "alarm"),
            "dialer" to listOf("phone", "dialer", "contacts"),
            "sms" to listOf("messages", "messaging"),
            "text" to listOf("messages", "messaging"),
        )

        val candidates = listOf(q) + aliases[q].orEmpty()
        for (term in candidates) {
            apps.firstOrNull { it.label.equals(term, ignoreCase = true) }?.let { return it }
        }
        for (term in candidates) {
            apps.firstOrNull { it.label.lowercase().startsWith(term) }?.let { return it }
        }
        for (term in candidates) {
            apps.firstOrNull {
                it.label.lowercase().contains(term) ||
                    it.packageName.lowercase().contains(term.replace(" ", ""))
            }?.let { return it }
        }
        return null
    }

    private fun volumePercent(am: AudioManager, stream: Int): Int {
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val cur = am.getStreamVolume(stream)
        return ((cur * 100f) / max).roundToInt()
    }

    private fun formatGb(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f GB", gb)
    }
}
