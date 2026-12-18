package dev.androix.app

import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.view.InputDevice
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import dev.androix.app.runtime.RuntimeStore
import kotlinx.coroutines.*
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID

/** Lend the focused desktop a physical keyboard. The FIFO carries only
 * foreground timestamps. Input itself goes directly from evdev to X11. */
@Composable
internal fun ExclusiveKeyboard(enabled: Boolean) {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(enabled, focused) {
        if (!enabled || !focused || RuntimeStore.mode(context) !in setOf("ROOTED", "DROIDSPACES")) return@LaunchedEffect
        val control = RuntimeStore.directory(context).resolve("control")
        while (isActive) {
            val board = InputDevice.getDeviceIds().asSequence().firstNotNullOfOrNull { id ->
                InputDevice.getDevice(id)?.takeIf {
                    !it.isVirtual && it.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
                        it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
                        (Build.VERSION.SDK_INT < 29 || it.isExternal)
                }
            }
            if (board == null) { delay(750); continue }
            val lease = File(control, "key-focus-${board.vendorId}-${board.productId}-${UUID.randomUUID()}")
            try {
                Os.mkfifo(lease.path, 384)
                val closeOnExec = if (Build.VERSION.SDK_INT >= 27) OsConstants.O_CLOEXEC else 0
                val fd = Os.open(lease.path, OsConstants.O_RDWR or OsConstants.O_NONBLOCK or closeOnExec, 0)
                try {
                    val stamp = ByteBuffer.allocate(8)
                    while (isActive && RuntimeStore.visible && InputDevice.getDevice(board.id)?.descriptor == board.descriptor) {
                        stamp.putLong(0, SystemClock.elapsedRealtime())
                        Os.write(fd, stamp.array(), 0, 8)
                        delay(200)
                    }
                } finally { Os.close(fd) }
            } catch (_: android.system.ErrnoException) {
                RuntimeStore.log("Keyboard grab unavailable. Using Android keyboard input.")
                return@LaunchedEffect
            } finally { lease.delete() }
            delay(500)
        }
    }
}
