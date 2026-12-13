package dev.androix.app

import android.content.Intent
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.androix.app.runtime.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AudioPlaybackTest {
    @Test fun debianPcmReachesAndroidPlayback() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        org.junit.Assume.assumeTrue(File(RuntimeStore.directory(context), "installed").isFile)
        val prefs = context.getSharedPreferences("androix", 0)
        val graphics = prefs.getString("graphics", "software")
        val sound = prefs.getBoolean("audio", true)
        val gpu = InstrumentationRegistry.getArguments().getString("gpu") == "true"
        prefs.edit().putString("graphics", if (gpu) "auto" else "software").putBoolean("audio", true).commit()
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            DebianService.launch(context, DebianService.START)
            val deadline = SystemClock.elapsedRealtime() + 1200000
            while (!RuntimeStore.state.value.desktop && SystemClock.elapsedRealtime() < deadline) {
                assertNull(RuntimeStore.state.value.log, RuntimeStore.state.value.error)
                Thread.sleep(500)
            }
            assertTrue(RuntimeStore.state.value.log, RuntimeStore.state.value.desktop)
            val directory = RuntimeStore.directory(context)
            val script = File(directory, "control/audio-check.sh")
            instrumentation.context.assets.open("audio-check.sh").use { input -> script.outputStream().use { input.copyTo(it) } }
            val root = DebianService.shellQuote(File(directory, "rootfs").path)
            val lookup = ShellRunner.run("for entry in /proc/[0-9]*; do [ \"\$entry/root\" -ef $root ] || continue; echo \"\${entry##*/}\"; break; done", context.filesDir, true)
            val pid = checkNotNull(lookup.output.trim().toIntOrNull()) { lookup.output }
            val result = ShellRunner.run("/system/bin/nsenter -t $pid -m -p -- /system/bin/chroot $root /bin/bash /run/androix/audio-check.sh", context.filesDir, true)
            assertEquals("written=${AudioBridge.framesWritten.get()} played=${AudioBridge.framesPlayed.get()}\n" + result.output + RuntimeStore.state.value.log, 0, result.exitCode)
            Thread.sleep(1000)
            assertTrue("No PCM reached Android: ${RuntimeStore.state.value.log}", AudioBridge.framesWritten.get() >= 96000)
            assertTrue("Android did not advance playback", AudioBridge.framesPlayed.get() > 1000)
            if (gpu) {
                val command = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin DISPLAY=:0 XAUTHORITY=/run/androix/xauthority; user=\$(getent passwd 1000 | cut -d: -f1); runuser -u \"\$user\" -- androix-gpu glmark2 --size 640x480 --benchmark build:duration=3.0"
                val rendered = ShellRunner.run("/system/bin/nsenter -t $pid -m -p -- /system/bin/chroot $root /bin/bash -c ${DebianService.shellQuote(command)}", context.filesDir, true)
                assertEquals(rendered.output, 0, rendered.exitCode)
                assertTrue(rendered.output, rendered.output.contains("ANDROIX_RENDERER=GPU"))
                assertTrue(rendered.output, rendered.output.contains("glmark2 Score:"))
                assertFalse(rendered.output, rendered.output.contains("llvmpipe", ignoreCase = true))
                File(context.cacheDir, "gpu-app-test.log").writeText(rendered.output)
            }
        } finally {
            DebianService.launch(context, DebianService.STOP)
            val deadline = SystemClock.elapsedRealtime() + 45000
            while (RuntimeStore.state.value.busy && SystemClock.elapsedRealtime() < deadline) Thread.sleep(250)
            prefs.edit().putString("graphics", graphics).putBoolean("audio", sound).commit()
            assertFalse("Audio session did not stop", RuntimeStore.state.value.busy)
        }
    }
}
