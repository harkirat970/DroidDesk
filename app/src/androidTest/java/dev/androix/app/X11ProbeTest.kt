package dev.androix.app

import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.x11.LorieView
import dev.androix.app.runtime.DesktopResolution
import dev.androix.app.runtime.RuntimeStore
import dev.androix.app.runtime.X11Runtime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Exercise the packaged X server, Android presentation and pointer loop without a guest. */
@RunWith(AndroidJUnit4::class)
class X11ProbeTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val app = test.targetContext
    private val width = 640
    private val height = 360

    @Test fun authenticatedClientDrawsAndReceivesTouch() {
        check(!RuntimeStore.state.value.busy && X11Runtime.server.value == null) { "Stop Debian before this test" }
        val scratch = Files.createTempDirectory(app.cacheDir.toPath(), "x-").toFile()
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = scratch
        }
        var activity: MainActivity? = null
        var view: LorieView? = null
        try {
            val control = scratch.resolve("control").apply { mkdir() }
            control.resolve("resolution").writeText("${width}x$height")
            keyboard(scratch.resolve("usr/share/X11/xkb"))
            val host = test.startActivitySync(Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activity = host
            runBlocking { X11Runtime.start(context, scratch, control) { false } }
            test.runOnMainSync {
                view = LorieView(host).also {
                    it.initializeResolution(width, height, checkNotNull(X11Runtime.server.value))
                    host.setContentView(it)
                }
            }
            val display = checkNotNull(view)
            test.waitForIdleSync()
            val cookie = readCookie(control.resolve("xauthority"))
            LocalSocket().use { socket ->
                val path = X11Runtime.socketDirectory(context).resolve("X0")
                socket.connect(LocalSocketAddress(path.path, LocalSocketAddress.Namespace.FILESYSTEM))
                socket.soTimeout = 4000
                val client = ProbeClient(socket, cookie)
                assertEquals(width, client.width)
                assertEquals(height, client.height)
                client.draw()
                val panel = display.getChildAt(0) as SurfaceView
                val deadline = SystemClock.elapsedRealtime() + 5000
                var frame = ""
                while (SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(100)
                    if (!panel.holder.surface.isValid) continue
                    frame = checkFrame(panel)
                    if (frame == "ok") break
                }
                assertEquals("X11 did not present the test pattern", "ok", frame)
                val now = SystemClock.uptimeMillis()
                try {
                    touch(display, now, MotionEvent.ACTION_DOWN)
                    client.awaitPointer(pressed = true)
                } finally {
                    touch(display, now, MotionEvent.ACTION_UP)
                }
                client.awaitPointer(pressed = false)
            }
        } finally {
            try {
                test.runOnMainSync {
                    view?.dispose()
                    activity?.finish()
                }
            } finally {
                runBlocking { X11Runtime.stop(context) }
                scratch.deleteRecursively()
            }
        }
        assertNull(X11Runtime.server.value)
    }

    private fun touch(view: LorieView, now: Long, action: Int) {
        test.runOnMainSync {
            val rect = DesktopResolution.viewport(view.width, view.height, width, height)
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                rect[0] + .25f * rect[2], rect[1] + .75f * rect[3], 0)
            try { assertTrue(view.onTouchEvent(event)) } finally { event.recycle() }
        }
    }

    // PixelCopy reads only our SurfaceView. No screenshots of other apps or files.
    private fun checkFrame(panel: SurfaceView): String {
        val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val result = CompletableFuture<Int>()
        PixelCopy.request(panel, bitmap, { result.complete(it) }, Handler(Looper.getMainLooper()))
        val status = result.get(2, TimeUnit.SECONDS)
        try {
            if (status != PixelCopy.SUCCESS) return "PixelCopy status $status"
            val rect = DesktopResolution.viewport(panel.width, panel.height, width, height)
            for ((index, expected) in listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).withIndex()) {
                val x = (rect[0] + (.25f + .5f * (index % 2)) * rect[2]) * bitmap.width / panel.width
                val y = (rect[1] + (.25f + .5f * (index / 2)) * rect[3]) * bitmap.height / panel.height
                val actual = bitmap.getPixel(x.toInt(), y.toInt())
                if (abs(Color.red(actual) - Color.red(expected)) + abs(Color.green(actual) - Color.green(expected))
                    + abs(Color.blue(actual) - Color.blue(expected)) > 45)
                    return "Quadrant $index expected ${expected.toUInt().toString(16)}, got ${actual.toUInt().toString(16)}"
            }
            return "ok"
        } finally { bitmap.recycle() }
    }

    private fun readCookie(file: File): ByteArray = DataInputStream(file.inputStream()).use { input ->
        fun field() = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
        assertEquals(65535, input.readUnsignedShort())
        field()
        assertEquals("0", field().decodeToString())
        assertEquals("MIT-MAGIC-COOKIE-1", field().decodeToString())
        field().also { assertEquals(16, it.size) }
    }

    // A two-key fixture is sufficient for Xorg to initialize its core keyboard.
    private fun keyboard(base: File) {
        fun write(path: String, value: String) {
            base.resolve(path).apply { parentFile!!.mkdirs(); writeText(value.trimIndent() + "\n") }
        }
        write("rules/evdev", """
            ! model = keycodes
              * = probe
            ! model = types
              * = probe
            ! model = compat
              * = probe
            ! layout = symbols
              * = probe
            ! model = geometry
              * = probe
        """)
        write("keycodes/probe", """xkb_keycodes "probe" { minimum = 8; maximum = 255; <ESC> = 9; <SPCE> = 65; };""")
        write("types/probe", """
            xkb_types "probe" {
                type "ONE_LEVEL" { modifiers = None; map[None] = Level1; };
                type "TWO_LEVEL" { modifiers = Shift; map[Shift] = Level2; };
                type "ALPHABETIC" { modifiers = Shift+Lock; map[Shift] = Level2; map[Lock] = Level2; };
                type "KEYPAD" { modifiers = Shift; map[Shift] = Level2; };
            };
        """)
        write("compat/probe", """xkb_compatibility "probe" { interpret Any+AnyOf(all) { action = SetMods(modifiers=modMapMods); }; };""")
        write("symbols/probe", """xkb_symbols "probe" { key <ESC> { [ Escape ] }; key <SPCE> { [ space ] }; };""")
        write("geometry/probe", """
            xkb_geometry "probe" {
                width = 40; height = 20;
                shape "KEY" { { [ 18, 18 ] } };
                section "Main" { key.shape = "KEY"; row { keys { <ESC>, <SPCE> }; }; };
            };
        """)
    }

    /** Only the three X11 core requests needed by this probe, little endian on the wire. */
    private class ProbeClient(socket: LocalSocket, cookie: ByteArray) {
        private val input = DataInputStream(socket.inputStream)
        private val out = DataOutputStream(socket.outputStream)
        private val root: Int
        private val base: Int
        val width: Int
        val height: Int

        init {
            val auth = "MIT-MAGIC-COOKIE-1".toByteArray()
            with(out) {
                writeByte('l'.code); writeByte(0)
                word(11); word(0)
                word(auth.size); word(cookie.size); word(0)
                write(auth); write(ByteArray(padding(auth.size)))
                write(cookie); flush()
            }
            val header = read(8)
            val setup = read(header.u16(6) * 4)
            assertEquals("X11 rejected authentication", 1, header.u8(0))
            base = setup.getInt(4)
            val vendorLength = setup.u16(16)
            val screen = 32 + vendorLength + padding(vendorLength) + setup.u8(21) * 8
            root = setup.getInt(screen)
            width = setup.u16(screen + 20)
            height = setup.u16(screen + 22)
        }

        private fun padding(n: Int) = (4 - n % 4) % 4
        private fun read(n: Int): ByteBuffer = ByteBuffer.wrap(ByteArray(n).also { input.readFully(it) }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        private fun word(value: Int) = out.writeShort(java.lang.Short.reverseBytes(value.toShort()).toInt())
        private fun card(value: Int) = out.writeInt(Integer.reverseBytes(value))
        private fun ByteBuffer.u16(offset: Int) = getShort(offset).toInt() and 65535
        private fun ByteBuffer.u8(offset: Int) = get(offset).toInt() and 255
        private fun request(opcode: Int, length: Int) {
            out.writeByte(opcode); out.writeByte(0); word(length)
        }

        fun draw() = with(out) {
            for ((index, rgb) in listOf(0xff0000, 0x00ff00, 0x0000ff, 0xffff00).withIndex()) {
                val gc = base or (index + 1)
                request(55, 5) // CreateGC, GCForeground
                card(gc); card(root); card(4); card(rgb)
                request(70, 5) // PolyFillRectangle
                card(root); card(gc)
                word((index % 2) * width / 2); word((index / 2) * height / 2)
                word(width / 2); word(height / 2)
            }
            flush()
        }

        fun awaitPointer(pressed: Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 2500
            do {
                request(38, 2) // QueryPointer
                card(root); out.flush()
                val reply = read(32)
                assertEquals("X11 protocol error ${reply.u8(1)}, sequence ${reply.u16(2)}", 1, reply.u8(0))
                if ((reply.u16(24) and 256 != 0) == pressed && abs(reply.u16(16) - width / 4) < 8 &&
                    abs(reply.u16(18) - 3 * height / 4) < 8) return
                Thread.sleep(25)
            } while (SystemClock.elapsedRealtime() < deadline)
            fail("X11 did not receive pointer at lower left, pressed=$pressed")
        }
    }
}
