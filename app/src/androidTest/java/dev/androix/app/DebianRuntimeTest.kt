package dev.androix.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.androix.app.runtime.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import java.io.File
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class DebianRuntimeTest {
    @Test fun shellKeepsWorkingDirectoryBetweenCommands() = kotlinx.coroutines.runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        RuntimeStore.refresh(context)
        org.junit.Assume.assumeTrue(RuntimeStore.state.value.username != null && !RuntimeStore.state.value.busy)
        val shell = ShellSession(RuntimeStore.directory(context).resolve("control"))
        suspend fun expect(step: String, check: () -> Boolean) {
            val ok = kotlinx.coroutines.withTimeoutOrNull(5000) {
                while (!check()) kotlinx.coroutines.delay(25)
                true
            }
            assertTrue("$step failed. Output: ${shell.output.value.takeLast(550)}. Guest: ${RuntimeStore.state.value.log.takeLast(500)}", ok == true)
        }
        try {
            DebianService.launch(context, DebianService.SHELL)
            kotlinx.coroutines.withTimeout(45000) { while (!RuntimeStore.state.value.shellReady) {
                assertNull(RuntimeStore.state.value.log, RuntimeStore.state.value.error)
                kotlinx.coroutines.delay(100)
            } }
            shell.start()
            expect("bash prompt") { shell.output.value.endsWith("$ ") }
            shell.send("cd /; printf 'FIRST_OK\\n'")
            expect("first command") { shell.output.value.contains("\nFIRST_OK\n") }
            shell.send("printf 'WORKDIR=%s\\n' \"\$(pwd)\"")
            expect("working directory") { shell.output.value.contains("\nWORKDIR=/\n") }
            shell.send("cat /etc/debian_version; id -u")
            expect("desktop UID") { shell.output.value.contains("\n1000\n") }
            shell.send("read -s -p 'Hidden: ' answer; unset answer; echo VISIBLE")
            expect("hide password") { shell.secret.value }
            shell.send("MASK_TEST_573")
            expect("restore echo") { !shell.secret.value }
            assertFalse(shell.output.value.contains("MASK_TEST_573"))
        } finally {
            shell.close()
            DebianService.launch(context, DebianService.STOP)
            kotlinx.coroutines.withTimeoutOrNull(15000) { while (RuntimeStore.state.value.busy) kotlinx.coroutines.delay(100) }
        }
        Unit
    }

    @Test fun rootedNamespaceIfAuthorized() = kotlinx.coroutines.runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val identity = ShellRunner.run("id -u", context.filesDir, true)
        org.junit.Assume.assumeTrue("Root manager did not grant test process access", RootIdentity.granted(identity))
        val probe = ShellRunner.run("/system/bin/unshare -m -p -f /system/bin/true", context.filesDir, true)
        val privatePids = probe.exitCode == 0 && !probe.timedOut
        val deviceTest = File(context.cacheDir, "namespace-test-${System.nanoTime()}").apply { mkdirs() }
        val target = DebianService.shellQuote(deviceTest.path)
        val node = DebianService.shellQuote(File(deviceTest, "null").path)
        val body = (if (privatePids) "test \"\$\$\" -eq 1 && " else "") +
            "/system/bin/toybox mount -t tmpfs -o rslave none / && " +
            "/system/bin/toybox mount -t tmpfs -o mode=755,nosuid tmpfs $target && " +
            "/system/bin/toybox mknod -m 666 $node c 1 3 && test -c $node && " +
            "printf probe > $node && echo ROOT_NAMESPACE_OK"
        val command = (listOf("/system/bin/unshare", "-m") + (if (privatePids) listOf("-p", "-f") else emptyList()) + listOf("/system/bin/sh", "-c", body))
            .joinToString(" ", transform = DebianService::shellQuote)
        val result = try { ShellRunner.run(command, context.filesDir, true) } finally { deviceTest.delete() }
        assertEquals(result.output, 0, result.exitCode)
        assertTrue(result.output, result.output.contains("ROOT_NAMESPACE_OK"))
    }

    @Test fun extractRealDebianAndExecuteWithoutRoot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = if ("arm64-v8a" in android.os.Build.SUPPORTED_ABIS) DebianDownload.arm64 else DebianDownload.amd64
        val test = File(context.cacheDir, "runtime-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val archive = File(test, "base.tar.gz")
            val cached = File(context.noBackupFilesDir, "debian/debian.tar.gz.part")
            if (DebianDownload.verified(image, cached)) cached.copyTo(archive)
            else DebianDownload.fetch(image, archive, { false }, {})
            android.util.Log.i("AndroixTest", "Verified archive; extracting")
            val root = File(test, "rootfs")
            RootfsExtractor.extract(archive, root, { false }, {})
            assertEquals("Debian root must be traversable by desktop users", 493, android.system.Os.stat(root.path).st_mode and 511)
            android.util.Log.i("AndroixTest", "Extraction complete; starting PRoot")
            assertTrue(File(root, "usr/bin/perl5.36.0").isFile)
            val control = File(test, "control").apply { mkdirs() }
            File(control, "proot-session.sh").writeText("#!/bin/bash\nset -e\nid\ncat /etc/os-release\n/usr/bin/perl5.36.0 -e 'print qq(PERL_OK\\n)'\necho ANDROIX_SMOKE_OK\n")
            val process = ProotRuntime.builder(context, root, control, "configure").start()
            val capture = java.util.concurrent.Executors.newSingleThreadExecutor()
            try {
                val output = capture.submit<String> { process.inputStream.bufferedReader().readText() }
                assertTrue("PRoot did not finish within 60 seconds", process.waitFor(60, TimeUnit.SECONDS))
                val text = output.get(5, TimeUnit.SECONDS)
                assertEquals(text, 0, process.exitValue())
                assertTrue(text, text.contains("ANDROIX_SMOKE_OK") && text.contains("PERL_OK") && text.contains("Debian GNU/Linux"))
            } finally { process.destroyForcibly(); capture.shutdownNow() }
        } finally {
            Files.walkFileTree(test.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
                override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult { Files.delete(dir); return FileVisitResult.CONTINUE }
            })
        }
    }
}
