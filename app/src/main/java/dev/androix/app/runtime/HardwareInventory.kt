package dev.androix.app.runtime

import android.content.Context
import android.os.Build
import android.system.Os
import dev.androix.app.ShellRunner
import org.json.JSONObject
import java.io.File

object HardwareInventory {
    suspend fun write(context: Context, control: File, root: Boolean) {
        val soc = when {
            Build.VERSION.SDK_INT < 31 -> Build.HARDWARE
            Build.SOC_MODEL.equals("SM8475", ignoreCase = true) -> "Snapdragon 8+ Gen 1 (SM8475)"
            Build.SOC_MODEL.isBlank() || Build.SOC_MODEL == Build.UNKNOWN -> Build.HARDWARE
            else -> "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}"
        }
        val result = ShellRunner.run("/system/bin/dumpsys SurfaceFlinger | /system/bin/grep -m 1 'GLES:'", context.filesDir, root)
        val gpu = result.output.lineSequence().firstOrNull { it.contains("GLES:") }?.substringAfter("GLES:")?.split(',')?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "Not reported by Android"
        val report = JSONObject().put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("cpu", soc).put("gpu", gpu).put("cores", Runtime.getRuntime().availableProcessors())
        File(control, "hardware.json").also { it.writeText(report.toString()); Os.chmod(it.path, 420) }
    }
}
