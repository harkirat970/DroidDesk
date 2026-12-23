package dev.androix.app.runtime

import android.content.*
import android.os.*
import android.system.Os
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.DataOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object X11Runtime {
    private val mutable = MutableStateFlow<IX11Service?>(null)
    val server = mutable.asStateFlow()
    private var connection: ServiceConnection? = null
    private var startingServer: IX11Service? = null
    private var bootstrap: com.termux.x11.LorieView? = null
    fun socketDirectory(context: Context) = File(context.noBackupFilesDir, "x11/tmp/.X11-unix")

    suspend fun start(context: Context, rootfs: File, control: File, cancelled: () -> Boolean) {
        val sockets = socketDirectory(context).apply { mkdirs(); Os.chmod(path, 511) }
        val temporary = sockets.parentFile!!
        val keyboard = File(rootfs, "usr/share/X11/xkb")
        check(File(keyboard, "rules/evdev").isFile) { "Debian keyboard data is missing. Repair the Debian packages." }
        val authority = File(control, "xauthority")
        val cookie = ByteArray(16).also { SecureRandom().nextBytes(it) }
        DataOutputStream(authority.outputStream()).use { out ->
            out.writeShort(65535) // FamilyWild: Android and guest hostnames differ.
            for (bytes in listOf(byteArrayOf(), "0".toByteArray(), "MIT-MAGIC-COOKIE-1".toByteArray(), cookie)) {
                out.writeShort(bytes.size); out.write(bytes)
            }
        }
        Os.chmod(authority.path, 420) // Guest uid 1000; Android app-private ancestors remain 0700.
        val ready = CompletableFuture<IX11Service>()
        val binding = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) { ready.complete(IX11Service.Stub.asInterface(binder)) }
            override fun onServiceDisconnected(name: ComponentName?) {
                // The next session reuses the same stop marker. Ignore a
                // delayed binder callback from a display we already unbound.
                if (connection !== this) return
                mutable.value = null
                ready.completeExceptionally(IllegalStateException("X11 display disconnected"))
                cleanupStep("Display stop signal") { File(control, "stop").createNewFile() }
                RuntimeStore.log("Embedded X11 display stopped unexpectedly. Restart the desktop.")
            }
            override fun onNullBinding(name: ComponentName?) { ready.completeExceptionally(IllegalStateException("X11 binding failed")) }
        }
        withContext(Dispatchers.Main) {
            check(connection == null) { "Previous X11 session is still stopping" }
        // The X server is on the critical path for every visible desktop
        // frame. Keep it at the priority of the bound client.
        check(context.bindService(Intent(context, X11Service::class.java), binding,
            Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) { "Cannot start embedded X11" }
            connection = binding
        }
        val api = withContext(Dispatchers.IO) { ready.get(15, TimeUnit.SECONDS) }
        startingServer = api
        check(!cancelled()) { "Stopped" }
        val gpu = context.getSharedPreferences("androix", Context.MODE_PRIVATE).getString("graphics", "software") == "auto"
        check(api.initialize(temporary.path, keyboard.path, authority.path, gpu)) { "Embedded X11 could not initialize" }
        for (attempt in 0 until 100) {
            check(!cancelled()) { "Stopped" }
            check(api.asBinder().isBinderAlive) { "Embedded X11 exited during startup" }
            if (File(sockets, "X0").exists()) {
                val size = checkNotNull(DesktopResolution.parse(File(control, "resolution").readText()))
                withContext(Dispatchers.Main) {
                    val display = context.getSystemService(android.view.WindowManager::class.java).defaultDisplay
                    val mode = display.mode
                    val rates = DesktopResolution.refreshRates(mode.physicalWidth, mode.physicalHeight,
                        display.supportedModes.map { Triple(it.physicalWidth, it.physicalHeight, it.refreshRate) })
                    val rate = context.getSharedPreferences("androix", Context.MODE_PRIVATE).getInt("refresh", 0)
                    bootstrap = com.termux.x11.LorieView(context).also {
                        it.setDisplayOptions(100, if (rate in rates) rate else 0)
                        it.initializeResolution(size.width, size.height, api)
                    }
                }
                delay(400)
                mutable.value = api
                RuntimeStore.log("Embedded X11 ready. Local authenticated Unix socket; no VNC server.")
                return
            }
            delay(100)
        }
        error("Embedded X11 did not create its display socket")
    }

    suspend fun stop(context: Context) = withContext(NonCancellable + Dispatchers.Main) {
        val api = mutable.value ?: startingServer
        startingServer = null
        mutable.value = null
        cleanupStep("Display surface") { bootstrap?.dispose() }
        bootstrap = null
        runCatching { api?.shutdown() }
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
    }
}
