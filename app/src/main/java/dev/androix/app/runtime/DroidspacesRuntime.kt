package dev.androix.app.runtime

import android.content.Context
import dev.androix.app.ShellRunner
import org.json.JSONObject
import java.io.File

data class ContainerSupport(val available: Boolean, val detail: String, val memoryLimit: Boolean = false,
    val cpuLimit: Boolean = false) {
    // Rewrite both values on every boot. An old quota may still be on disk
    // after a kernel change, or after the user turned a limit off.
    internal fun writeLimits(control: File, memoryGiB: Int, cpuCount: Int) {
        check(available) { detail }
        val memory = if (memoryLimit && memoryGiB in setOf(2, 4, 6, 8)) memoryGiB else 0
        val cpu = if (cpuLimit && cpuCount in setOf(1, 2, 4, 6)) cpuCount else 0
        File(control, "container-memory").writeText(memory.toString())
        File(control, "container-cpu").writeText(cpu.toString())
    }
}

/** Optional integration with the user's installed Droidspaces engine. */
object DroidspacesRuntime {
    const val KERNEL_GUIDE = "https://github.com/ravindu644/Droidspaces-OSS/blob/main/Documentation/Kernel-Configuration.md"
    const val BINARY = "/data/local/Droidspaces/bin/droidspaces"
    suspend fun probe(context: Context): ContainerSupport {
        val result = ShellRunner.run("test -x '$BINARY' && '$BINARY' --json check", context.filesDir, true)
        if (result.timedOut) return ContainerSupport(false, "Compatibility check timed out")
        val json = result.output.lineSequence().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.lastOrNull()
            ?: return ContainerSupport(false, "Install Droidspaces and allow root access first")
        val version = json.optString("version")
        val parts = version.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        if (parts.getOrElse(0) { 0 } < 7 || (parts[0] == 7 && parts.getOrElse(1) { 0 } < 2))
            return ContainerSupport(false, "Droidspaces 7.2 or newer is required")
        if (json.optInt("requirements_met") != 1) {
            val missing = listOf("root", "pid_ns", "mnt_ns", "uts_ns", "ipc_ns", "pivot_root", "procfs", "sysfs", "seccomp")
                .filter { json.optInt(it) != 1 }.joinToString(", ")
            return ContainerSupport(false, "Missing support: $missing")
        }
        return ContainerSupport(true, "Droidspaces $version · kernel compatible",
            json.optInt("memory_limit") == 1, json.optInt("cpu_limit") == 1)
    }
}
