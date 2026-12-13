package dev.androix.app

import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.x11.LorieView
import dev.androix.app.runtime.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DisplayScalingTest {
    @Test fun pixelsAndTouchSurviveResolutionChanges() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = RuntimeStore.directory(context)
        org.junit.Assume.assumeTrue(File(directory, "installed").isFile)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        instrumentation.runOnMainSync { activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        try {
            DebianService.launch(context, DebianService.START)
            val deadline = SystemClock.elapsedRealtime() + 1200000
            while (!RuntimeStore.state.value.desktop && SystemClock.elapsedRealtime() < deadline) {
                assertNull(RuntimeStore.state.value.log, RuntimeStore.state.value.error)
                Thread.sleep(500)
            }
            assertTrue(RuntimeStore.state.value.log, RuntimeStore.state.value.desktop)
            context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.EXIT_FULLSCREEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            Thread.sleep(3000)
            var view: LorieView? = null
            instrumentation.runOnMainSync {
                val current = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().first()
                view = find(current.window.decorView)
            }
            val display = checkNotNull(view)
            val root = DebianService.shellQuote(File(directory, "rootfs").path)
            val lookup = ShellRunner.run("for p in /proc/[0-9]*; do [ \"\$p/root\" -ef $root ] || continue; echo \"\${p##*/}\"; break; done", context.filesDir, true)
            val pid = checkNotNull(lookup.output.trim().toIntOrNull())
            suspend fun guest(command: String): String {
                val result = ShellRunner.run("/system/bin/nsenter -t $pid -m -p -- /system/bin/chroot $root /usr/bin/env PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -c ${DebianService.shellQuote(command)}", context.filesDir, true)
                assertEquals(result.output, 0, result.exitCode)
                return result.output.trim()
            }
            val script = File(directory, "control/display-pattern.py")
            instrumentation.context.assets.open("display-pattern.py").use { input -> script.outputStream().use { input.copyTo(it) } }
            guest("rm -f /tmp/androix-pattern-stop /tmp/androix-pattern-click; DISPLAY=:0 XAUTHORITY=/run/androix/xauthority python3 /run/androix/display-pattern.py >/tmp/androix-pattern.log 2>&1 </dev/null &")
            for ((width, height) in listOf(1280 to 720, 1080 to 2400, 1920 to 1080, 1280 to 720)) {
                instrumentation.runOnMainSync { display.setResolution(width, height, false) }
                Thread.sleep(2500)
                assertEquals(guest("cat /tmp/androix-pattern.log"), "${width}x$height", guest("cat /tmp/androix-pattern-size"))
                val pos = IntArray(2)
                var vw = 0; var vh = 0
                instrumentation.runOnMainSync { display.getLocationOnScreen(pos); vw = display.width; vh = display.height }
                val scale = minOf(vw.toFloat() / width, vh.toFloat() / height)
                val left = pos[0] + (vw - width * scale) / 2
                val top = pos[1] + (vh - height * scale) / 2
                val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                File(context.cacheDir, "scaling-${width}x$height.png").outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                for ((col, row, expected) in listOf(Triple(.25f,.25f,Color.RED),Triple(.75f,.25f,Color.GREEN),Triple(.25f,.75f,Color.BLUE),Triple(.75f,.75f,Color.YELLOW))) {
                    val actual = screenshot.getPixel((left + width * scale * col).toInt(), (top + height * scale * row).toInt())
                    val error = kotlin.math.abs(Color.red(actual)-Color.red(expected)) + kotlin.math.abs(Color.green(actual)-Color.green(expected)) + kotlin.math.abs(Color.blue(actual)-Color.blue(expected))
                    assertTrue("Incorrect pixels at ${width}x$height: ${Integer.toHexString(actual)} expected ${Integer.toHexString(expected)}", error < 45)
                }
                screenshot.recycle()
            }
            for (direct in listOf(false, true)) {
                guest("rm -f /tmp/androix-pattern-click")
                instrumentation.runOnMainSync {
                    display.setDirectTouch(direct)
                    val now = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val property = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
                        val coords = MotionEvent.PointerCoords().apply { x = display.width / 2f; y = display.height / 2f; pressure = 1f; size = 1f }
                        val event = MotionEvent.obtain(now, now + action * 50, action, 1, arrayOf(property), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                        display.onTouchEvent(event); event.recycle()
                    }
                }
                Thread.sleep(500)
                assertEquals("Touch mode $direct did not reach X11", "click", guest("cat /tmp/androix-pattern-click"))
            }
            guest("touch /tmp/androix-pattern-stop")
        } finally {
            DebianService.launch(context, DebianService.STOP)
            val deadline = SystemClock.elapsedRealtime() + 45000
            while (RuntimeStore.state.value.busy && SystemClock.elapsedRealtime() < deadline) Thread.sleep(250)
            assertFalse("Session failed to stop", RuntimeStore.state.value.busy)
        }
        Unit
    }
    private fun find(view: View): LorieView? {
        if (view is LorieView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
        return null
    }
}
