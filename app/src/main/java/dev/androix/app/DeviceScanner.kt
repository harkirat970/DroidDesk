package dev.androix.app

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class DeviceReport(
    val model: String, val android: String, val soc: String, val abis: List<String>,
    val ram: String, val freeStorage: String, val cores: Int, val sensors: List<String>,
    val avfAdvertised: Boolean, val kvmVisible: Boolean, val features: List<String>,
) {
    val snapdragon: Boolean get() = listOf(soc, Build.HARDWARE, Build.BOARD).any {
        it.contains("qualcomm", true) || it.contains("snapdragon", true) || it.contains("qcom", true)
    }
    val arm64: Boolean get() = "arm64-v8a" in abis
    fun text(): String = buildString {
        appendLine("DroidDesk device report — host inventory, not Debian hardware access")
        appendLine("Model: $model\nAndroid: $android\nSoC: $soc\nABIs: ${abis.joinToString()}")
        appendLine("RAM: $ram\nAvailable storage: $freeStorage\nCPU cores: $cores")
        appendLine("AVF advertised: $avfAdvertised\nKVM node visible to app: $kvmVisible")
        appendLine("VM usability: not tested\nFeatures: ${features.joinToString()}")
        appendLine("Sensors: ${sensors.joinToString()}")
    }
}

object DeviceScanner {
    suspend fun scan(context: Context): DeviceReport = withContext(Dispatchers.IO) {
        val memory = ActivityManager.MemoryInfo().also {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }
        val pm = context.packageManager
        val featureNames = listOf(
            "Camera" to PackageManager.FEATURE_CAMERA_ANY,
            "Microphone" to PackageManager.FEATURE_MICROPHONE,
            "GPS" to PackageManager.FEATURE_LOCATION_GPS,
            "Bluetooth" to PackageManager.FEATURE_BLUETOOTH,
            "Wi-Fi" to PackageManager.FEATURE_WIFI,
            "USB host" to PackageManager.FEATURE_USB_HOST,
            "NFC" to PackageManager.FEATURE_NFC,
            "Fingerprint" to PackageManager.FEATURE_FINGERPRINT,
        ).filter { pm.hasSystemFeature(it.second) }.map { it.first }
        val sensors = (context.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
            .getSensorList(Sensor.TYPE_ALL).map { it.name }.distinct().sorted()
        val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
        DeviceReport(
            "${Build.MANUFACTURER} ${Build.MODEL}", "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
            soc, Build.SUPPORTED_ABIS.toList(), gib(memory.totalMem), gib(StatFs(context.filesDir.path).availableBytes),
            Runtime.getRuntime().availableProcessors(), sensors,
            pm.hasSystemFeature("android.software.virtualization_framework"),
            File("/dev/kvm").exists(), featureNames,
        )
    }
    private fun gib(bytes: Long) = String.format(Locale.US, "%.1f GiB", bytes / 1073741824.0)
}
