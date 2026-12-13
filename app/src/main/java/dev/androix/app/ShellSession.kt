package dev.androix.app

import android.system.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** A line editor for the PTY in the active Debian workspace. No host fallback. */
class ShellSession(private val control: File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val buffer = MutableStateFlow("")
    val output = buffer.asStateFlow()
    val secret = MutableStateFlow(false)
    private var job: Job? = null
    private var input = Channel<ByteArray>(32)

    private fun pipe(name: String, mode: Int): FileDescriptor {
        val fd = Os.open(File(control, name).path, mode or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0)
        if (!OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) {
            Os.close(fd)
            error("Invalid Debian shell endpoint")
        }
        return fd
    }

    fun start() {
        if (job?.isActive == true) return
        val commands = Channel<ByteArray>(32)
        input = commands
        job = scope.launch {
            var reader: FileDescriptor? = null
            var writer: FileDescriptor? = null
            try {
                reader = pipe("terminal.out", OsConstants.O_RDONLY)
                withTimeout(5000) {
                    while (writer == null) {
                        try { writer = pipe("terminal.in", OsConstants.O_WRONLY) }
                        catch (e: ErrnoException) {
                            if (e.errno != OsConstants.ENXIO) throw e
                            delay(50)
                        }
                    }
                }
                val poll = StructPollfd().apply { fd = reader; events = OsConstants.POLLIN.toShort() }
                val data = ByteArray(16384)
                val frames = ByteBuffer.allocate(32768)
                while (isActive) {
                    commands.tryReceive().getOrNull()?.let {
                        try { check(Os.write(writer, it, 0, it.size) == it.size) }
                        finally { it.fill(0) }
                    }
                    if (Os.poll(arrayOf(poll), 75) == 0) continue
                    val count = Os.read(reader, data, 0, data.size)
                    if (count == 0) break
                    frames.put(data, 0, count).flip()
                    while (frames.remaining() >= 3) {
                        frames.mark()
                        val hidden = frames.get().toInt() != 0
                        val length = frames.short.toInt() and 65535
                        if (length == 65535) { append("\nShell closed. Tap restart to reconnect.\n"); return@launch }
                        check(length <= 3072)
                        if (length > frames.remaining()) { frames.reset(); break }
                        secret.value = hidden
                        if (length > 0) append(ByteArray(length).also { frames.get(it) }.decodeToString()
                            .replace("\r\n", "\n").replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), ""))
                    }
                    frames.compact()
                }
            } catch (e: Exception) {
                if (isActive) append("\nDebian shell disconnected. Tap restart.\n")
            } finally {
                writer?.let { Os.close(it) }
                reader?.let { Os.close(it) }
                commands.cancel()
                secret.value = false
            }
        }
    }
    fun send(command: String) {
        if (command.toByteArray().size > 4095) { append("\nLine too long.\n"); return }
        if (!input.trySend((command + "\n").toByteArray()).isSuccess) append("\nReconnect the shell first.\n")
    }
    fun interrupt() { input.trySend(byteArrayOf(3)) }
    fun clear() { buffer.value = "" }
    fun restart() {
        val previous = job
        scope.launch(Dispatchers.Main) { previous?.cancelAndJoin(); start() }
    }
    fun close() { scope.cancel() }
    private fun append(text: String) { buffer.update { (it + text).takeLast(32000) } }
}
