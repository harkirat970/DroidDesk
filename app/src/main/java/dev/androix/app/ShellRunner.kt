package dev.androix.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class ShellResult(val output: String, val exitCode: Int?, val timedOut: Boolean)

/** Bounded, non-interactive host commands. No implicit elevation or Debian impersonation. */
object ShellRunner {
    suspend fun run(command: String, directory: File, root: Boolean = false): ShellResult =
        withContext(Dispatchers.IO) {
            val process = try {
                ProcessBuilder(if (root) listOf("su", "-c", command) else listOf("/system/bin/sh", "-c", command))
                    .directory(directory).redirectErrorStream(true).start()
            } catch (e: Exception) {
                return@withContext ShellResult(e.message ?: "Could not start shell", null, false)
            }
            // No stdin prompt can hang a command. This screen is a command runner, not a PTY.
            process.outputStream.close()
            val reader = Executors.newSingleThreadExecutor()
            val captured = StringBuilder()
            val future = reader.submit {
                process.inputStream.bufferedReader().use { input ->
                    val buffer = CharArray(2048)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        synchronized(captured) {
                            val remaining = 32768 - captured.length
                            if (remaining > 0) captured.append(buffer, 0, minOf(count, remaining))
                        }
                    }
                }
            }
            try {
                val finished = process.waitFor(15, TimeUnit.SECONDS)
                if (!finished) process.destroyForcibly()
                runCatching { future.get(1, TimeUnit.SECONDS) }
                val output = synchronized(captured) { captured.toString() }
                ShellResult(output.ifBlank { "(no output)" }, if (finished) process.exitValue() else null, !finished)
            } finally {
                process.destroyForcibly()
                runCatching { process.inputStream.close() }
                future.cancel(true)
                reader.shutdownNow()
            }
        }
}
