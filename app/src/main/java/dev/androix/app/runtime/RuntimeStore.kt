package dev.androix.app.runtime

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

data class RuntimeState(
    val busy: Boolean = false, val installed: Boolean = false, val desktop: Boolean = false,
    val stage: String = "Ready to install", val progress: Float? = null, val log: String = "",
    val error: String? = null, val nativeDisplay: Boolean = true,
    val username: String? = null, val renderer: String = "Not tested", val gpuInstalled: Boolean = false,
    val sessionResolution: String = "1280x720",
    val shellReady: Boolean = false, val steamStatus: String = "", val steamFocus: Boolean = false,
    val removing: Boolean = false, val removable: Boolean = false,
    val waylandInstalled: Boolean = false, val waylandRemovable: Boolean = false,
    val anlandSocket: String? = null,
    val waylandSession: Boolean = false,
)

private val terminalFormatting = Regex("""\x1B\[[0-9;:?]*[A-Za-z]""")

internal fun readableSessionLog(raw: String) = raw.replace(terminalFormatting, "").replace("\r\n", "\n")

internal fun RuntimeState.stopping() = copy(
    desktop = false, shellReady = false, anlandSocket = null, steamFocus = false,
    stage = "Stopping…", progress = null,
)

internal fun RuntimeState.finished() = copy(
    busy = false, removing = false, desktop = false, anlandSocket = null,
    waylandSession = false, shellReady = false, steamFocus = false, progress = null,
    stage = if (error == null && (desktop || shellReady || stage == "Stopping…")) "Stopped" else stage,
)

internal inline fun cleanupStep(label: String, action: () -> Unit) {
    try {
        action()
    } catch (failure: Exception) {
        RuntimeStore.log("$label cleanup failed (${failure.javaClass.simpleName})")
    }
}

object RuntimeStore {
    @Volatile var visible = false
    private val mutable = MutableStateFlow(RuntimeState())
    val state = mutable.asStateFlow()
    fun mode(context: Context) = context.getSharedPreferences("androix", Context.MODE_PRIVATE).getString("runtime", "ROOTED")!!
    fun directory(context: Context) = File(context.noBackupFilesDir, if (mode(context) == "PROOT") "debian-proot" else "debian").apply { mkdirs() }
    fun hasInstallation(dir: File) = listOf("installed", "extracted", "rootfs", "extracting", "debian.tar.gz.part")
        .any { File(dir, it).exists() }
    fun refresh(context: Context) {
        val dir = directory(context)
        mutable.update { it.copy(installed = File(dir, "installed").exists(),
            waylandInstalled = File(Anland.directory(context), "installed").isFile,
            waylandRemovable = hasInstallation(Anland.directory(context)),
            removable = hasInstallation(dir),
            username = File(dir, "rootfs/etc/androix-user").takeIf(File::isFile)?.readText()?.trim(),
            gpuInstalled = File(dir, "rootfs/opt/androix-gpu/turnip-v1").isFile) }
    }
    fun change(block: (RuntimeState) -> RuntimeState) = mutable.update(block)
    fun log(line: String) { mutable.update { it.copy(log = (it.log + line + "\n").takeLast(32000)) } }
}
