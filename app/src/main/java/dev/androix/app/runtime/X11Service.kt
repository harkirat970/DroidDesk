package dev.androix.app.runtime

import android.app.Service
import android.content.Intent
import android.os.*
import android.system.Os
import android.view.Surface
import com.termux.x11.CmdEntryPoint
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Xorg exits its process on fatal errors; keep that process separate from the app. */
class X11Service : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var engine: CmdEntryPoint? = null
    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(block)
        main.post(task)
        return task.get(10, TimeUnit.SECONDS)
    }
    private val binder = object : IX11Service.Stub() {
        override fun initialize(temporary: String, keyboard: String, authority: String, gpu: Boolean): Boolean = onMain {
            check(engine == null) { "X11 already started" }
            Os.setenv("TMPDIR", temporary, true)
            Os.setenv("XKB_CONFIG_ROOT", keyboard, true)
            // This dedicated process drives Choreographer and starts the X11
            // worker on this thread. Give both the normal Android display priority.
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
                .onFailure { android.util.Log.i("AndroixX11", "Using default display priority") }
            System.loadLibrary("Xlorie")
            val server = CmdEntryPoint()
            engine = server
            // Xlorie probes the device's hardware-buffer layout and falls back
            // to a texture upload if it cannot sample CPU-written pixels safely.
            // Debian and Xlorie do not share System V segments. Advertising
            // MIT-SHM here leaves GTK windows with only a shadow and no pixels.
            val arguments = listOf(":0", "-nolisten", "tcp", "-auth", authority,
                "-noreset", "-dpi", "96", "-disable-dri3", "-extension", "MIT-SHM")
            server.start(arguments.toTypedArray())
        }
        override fun connect(): ParcelFileDescriptor = onMain { checkNotNull(engine).getXConnection() }
        override fun surface(surface: Surface?, cursor: Boolean): Unit = onMain {
            try {
                if (cursor) engine?.cursorWindowChanged(surface) else engine?.windowChanged(surface)
            } finally { surface?.release() }
            Unit
        }
        override fun shutdown() { main.postDelayed({ stopSelf(); Process.killProcess(Process.myPid()) }, 100) }
    }
    override fun onBind(intent: Intent?) = binder
    override fun onUnbind(intent: Intent?): Boolean { binder.shutdown(); return false }
}
