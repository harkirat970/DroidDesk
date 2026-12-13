package dev.androix.app

import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.x11.LorieView
import dev.androix.app.runtime.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class NativeDesktopTest {
    @Test fun gnomeDrawsInAppAndStops() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        org.junit.Assume.assumeTrue(File(RuntimeStore.directory(context), "installed").exists())
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val preferences = context.getSharedPreferences("androix", android.content.Context.MODE_PRIVATE)
        val previousGraphics = preferences.getString("graphics", "software")
        val previousRuntime = preferences.getString("runtime", "ROOTED")
        if (InstrumentationRegistry.getArguments().getString("container") == "true")
            preferences.edit().putString("runtime", "DROIDSPACES").commit()
        instrumentation.runOnMainSync { activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        try {
            if (InstrumentationRegistry.getArguments().getString("gpu") == "true") {
                if (!RuntimeStore.state.value.gpuInstalled) {
                    DebianService.launch(context, DebianService.GPU)
                    Thread.sleep(1000)
                    val installDeadline = SystemClock.elapsedRealtime() + 1200000
                    while (RuntimeStore.state.value.busy && SystemClock.elapsedRealtime() < installDeadline) Thread.sleep(500)
                    assertNull(RuntimeStore.state.value.log, RuntimeStore.state.value.error)
                }
                assertTrue("GPU driver did not install", RuntimeStore.state.value.gpuInstalled)
                preferences.edit().putString("graphics", "auto").commit()
            }
            val nativeLandscape = InstrumentationRegistry.getArguments().getString("nativeLandscape") == "true"
            DebianService.launch(context, DebianService.START, resolution = if (nativeLandscape) "native" else "1280x720")
            val deadline = SystemClock.elapsedRealtime() + 1200000 // First upgrade downloads real Debian packages.
            while (!RuntimeStore.state.value.desktop && SystemClock.elapsedRealtime() < deadline) {
                if (RuntimeStore.state.value.error != null) fail(RuntimeStore.state.value.log)
                Thread.sleep(500)
            }
            assertTrue(RuntimeStore.state.value.log, RuntimeStore.state.value.desktop)
            assertTrue(RuntimeStore.state.value.nativeDisplay)
            context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.EXIT_FULLSCREEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            Thread.sleep(10000)
            var view: LorieView? = null
            instrumentation.runOnMainSync {
                val active = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull() ?: activity
                view = find(active.window.decorView)
            }
            assertNotNull("Native X11 view is missing", view)
            val initialGpu = if (InstrumentationRegistry.getArguments().getString("strictGpu") == "true") checkGpu(context) else null
            val coordinates = IntArray(2)
            var w = 0; var h = 0
            instrumentation.runOnMainSync { view!!.getLocationOnScreen(coordinates); w = view!!.width; h = view!!.height }
            instrumentation.runOnMainSync {
                val now = SystemClock.uptimeMillis()
                val mouse = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, 1,
                    arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }),
                    arrayOf(MotionEvent.PointerCoords().apply { x = w / 2f; y = h / 2f }),
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
                try {
                    assertEquals(PointerIcon.getSystemIcon(view!!.context, PointerIcon.TYPE_NULL), view!!.onResolvePointerIcon(mouse, 0))
                    assertTrue(view!!.dispatchGenericMotionEvent(mouse))
                } finally { mouse.recycle() }
            }
            val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(context.cacheDir, "native-desktop.png").outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            val colors = HashSet<Int>()
            var colorful = 0
            for (y in (coordinates[1] + h / 10).coerceAtLeast(0) until (coordinates[1] + h * 9 / 10).coerceAtMost(screenshot.height) step 4)
                for (x in (coordinates[0] + w / 10).coerceAtLeast(0) until (coordinates[0] + w * 9 / 10).coerceAtMost(screenshot.width) step 4) {
                    val pixel = screenshot.getPixel(x, y)
                    colors += pixel
                    if (maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) - minOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) > 30) colorful++
                }
            screenshot.recycle()
            assertTrue("Actual phone display is blank: ${colors.size} colors, $colorful colored samples", colors.size > 64 && colorful > 200)
            for (port in listOf(5901, 6080)) {
                val open = runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 300) }; true }.getOrDefault(false)
                assertFalse("Native desktop unexpectedly uses VNC port $port", open)
            }
            // Return to the toolbar after the GPU probe, even if the desktop
            // was put in fullscreen while the debugger was attached.
            context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.EXIT_FULLSCREEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            Thread.sleep(1500)
            instrumentation.uiAutomation.waitForIdle(500, 5000)
            val root = instrumentation.uiAutomation.rootInActiveWindow
            val button = findButton(root, "Fullscreen desktop")
            if (button == null) File(context.cacheDir, "fullscreen-accessibility.txt").writeText(describe(root))
            assertTrue("Fullscreen button missing", button?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true)
            Thread.sleep(1500)
            assertNull("Toolbar still visible in fullscreen", findButton(instrumentation.uiAutomation.rootInActiveWindow, "Fullscreen desktop"))
            context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.EXIT_FULLSCREEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            Thread.sleep(1500)
            assertNotNull("Notification action did not exit fullscreen", findButton(instrumentation.uiAutomation.rootInActiveWindow, "Fullscreen desktop"))
            if (InstrumentationRegistry.getArguments().getString("strictGpu") == "true") {
                // A production session keeps its guest size fixed. Exercise Android
                // rotation and viewport changes without artificially resizing X11.
                for (rotation in listOf(android.app.UiAutomation.ROTATION_FREEZE_0, android.app.UiAutomation.ROTATION_FREEZE_90)) {
                    assertTrue(instrumentation.uiAutomation.setRotation(rotation))
                    Thread.sleep(5000)
                    assertEquals("GNOME restarted during viewport rotation", initialGpu, checkGpu(context))
                }
                Thread.sleep(10000)
                assertTrue("Desktop compositor failed:\n${RuntimeStore.state.value.log}",
                    RuntimeStore.state.value.renderer.startsWith("GPU") && !RuntimeStore.state.value.log.contains("GPU compositor exited"))
            }
        } finally {
            instrumentation.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
            DebianService.launch(context, DebianService.STOP)
            val end = SystemClock.elapsedRealtime() + 45000
            while (RuntimeStore.state.value.busy && SystemClock.elapsedRealtime() < end) Thread.sleep(250)
            assertFalse("Stop did not finish", RuntimeStore.state.value.busy)
            assertNull("Embedded display still connected after Stop", X11Runtime.server.value)
            preferences.edit().putString("graphics", previousGraphics).putString("runtime", previousRuntime).commit()
        }
    }
    private fun checkGpu(context: android.content.Context): String = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = RuntimeStore.directory(context)
        val script = File(directory, "control/gnome-gpu-check.sh")
        instrumentation.context.assets.open("gnome-gpu-check.sh").use { input -> script.outputStream().use { input.copyTo(it) } }
        val root = DebianService.shellQuote(File(directory, "rootfs").path)
        val lookup = ShellRunner.run("for entry in /proc/[0-9]*; do [ \"\$entry/root\" -ef $root ] || continue; echo \"\${entry##*/}\"; break; done", context.filesDir, true)
        val pid = checkNotNull(lookup.output.trim().toIntOrNull()) { lookup.output }
        val result = ShellRunner.run("/system/bin/nsenter -t $pid -m -p -- /system/bin/chroot $root /usr/bin/env -i PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash /run/androix/gnome-gpu-check.sh", context.filesDir, true)
        File(context.cacheDir, "gnome-gpu-proof.log").appendText(result.output + "\n")
        assertEquals(result.output + RuntimeStore.state.value.log, 0, result.exitCode)
        checkNotNull(Regex("GNOME_PID=([0-9]+)").find(result.output)?.groupValues?.get(1))
    }
    private fun describe(node: android.view.accessibility.AccessibilityNodeInfo?): String {
        if (node == null) return "null\n"
        return "${node.packageName}: ${node.contentDescription} / ${node.text}\n" +
            (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
    }
    private fun find(view: View): LorieView? {
        if (view is LorieView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
        return null
    }
    private fun findButton(node: android.view.accessibility.AccessibilityNodeInfo?, name: String): android.view.accessibility.AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.contentDescription?.toString() == name) {
            var target: android.view.accessibility.AccessibilityNodeInfo = node
            while (!target.isClickable) target = target.parent ?: break
            return target
        }
        for (i in 0 until node.childCount) findButton(node.getChild(i), name)?.let { return it }
        return null
    }
}
