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
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** A PTY read can split a Unicode character, ANSI escape or CRLF between packets. */
internal class ShellDecoder {
    private val bytes = ByteBuffer.allocate(3072 + 4)
    private val chars = CharBuffer.allocate(bytes.capacity())
    private val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE)
    private enum class Escape { NONE, START, CSI, TITLE, END_TITLE }
    private var escape = Escape.NONE
    private var carriageReturn = false

    fun read(packet: ByteBuffer, length: Int): String {
        bytes.put(packet.array(), packet.arrayOffset() + packet.position(), length)
        packet.position(packet.position() + length)
        bytes.flip()
        chars.clear()
        decoder.decode(bytes, chars, false)
        bytes.compact()
        chars.flip()
        return buildString {
            while (chars.hasRemaining()) {
                val c = chars.get()
                when (escape) {
                    Escape.START -> escape = when (c) {
                        '[' -> Escape.CSI
                        ']' -> Escape.TITLE
                        else -> Escape.NONE
                    }
                    Escape.CSI -> if (c in '@'..'~') escape = Escape.NONE
                    Escape.TITLE -> when (c) {
                        '\u0007' -> escape = Escape.NONE
                        '\u001b' -> escape = Escape.END_TITLE
                    }
                    Escape.END_TITLE -> escape = if (c == '\\') Escape.NONE else Escape.TITLE
                    Escape.NONE -> when (c) {
                        '\u001b' -> escape = Escape.START
                        '\r' -> carriageReturn = true
                        else -> {
                            if (carriageReturn && c != '\n') append('\r')
                            carriageReturn = false
                            if (c >= ' ' || c == '\n' || c == '\t' || c == '\b') append(c)
                        }
                    }
                }
            }
        }
    }
}

internal fun shellTranscript(previous: String, text: String): String {
    // Keep progress indicators (apt, curl) on one line.
    val result = if ('\r' !in text && '\b' !in text) previous + text else buildString {
        append(previous)
        for (c in text) when (c) {
            '\r' -> setLength(lastIndexOf('\n') + 1)
            '\b' -> if (isNotEmpty() && last() != '\n') {
                setLength(length - if (length > 1 && last().isLowSurrogate()) 2 else 1)
            }
            else -> append(c)
        }
    }
    val start = (result.length - 32000).coerceAtLeast(0)
    return if (start > 0 && result[start].isLowSurrogate()) result.substring(start + 1) else result.substring(start)
}

/** A line editor for the PTY in the active Debian workspace. No host fallback. */
class ShellSession(private val control: File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val buffer = MutableStateFlow("")
    val output = buffer.asStateFlow()
    val secret = MutableStateFlow(false)
    private val connected = MutableStateFlow(false)
    internal val ready = connected.asStateFlow()
    private var job: Job? = null
    @Volatile private var input: Channel<ByteArray>? = null

    private fun pipe(name: String, mode: Int): FileDescriptor {
        val fd = Os.open(File(control, name).path, mode or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0)
        if (!OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) {
            Os.close(fd)
            error("Invalid Debian shell endpoint")
        }
        return fd
    }

    fun start() {
        if (!scope.isActive || job?.isCompleted == false) return
        val commands = Channel<ByteArray>(32, onUndeliveredElement = { it.fill(0) })
        input = commands
        job = scope.launch {
            var reader: FileDescriptor? = null
            var writer: FileDescriptor? = null
            var pending: ByteArray? = null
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
                val decoder = ShellDecoder()
                val polls = arrayOf(poll)
                connected.value = true
                while (isActive) {
                    if (pending == null) pending = commands.tryReceive().getOrNull()
                    pending?.let {
                        try {
                            check(Os.write(writer, it, 0, it.size) == it.size)
                            it.fill(0)
                            pending = null
                        } catch (error: ErrnoException) {
                            // A full input pipe can become writable again once we drain output.
                            if (error.errno != OsConstants.EAGAIN) throw error
                        }
                    }
                    if (Os.poll(polls, 75) == 0) continue
                    val count = Os.read(reader, data, 0, data.size)
                    if (count == 0) { append("\nDebian shell disconnected. Tap restart.\n"); break }
                    frames.put(data, 0, count).flip()
                    while (frames.remaining() >= 3) {
                        frames.mark()
                        val hidden = frames.get().toInt() != 0
                        val length = frames.short.toInt() and 65535
                        if (length == 65535) { append("\nShell closed. Tap restart to reconnect.\n"); return@launch }
                        check(length <= 3072)
                        if (length > frames.remaining()) { frames.reset(); break }
                        secret.value = hidden
                        if (length > 0) append(decoder.read(frames, length))
                    }
                    frames.compact()
                }
            } catch (e: Exception) {
                if (isActive) append("\nDebian shell disconnected. Tap restart.\n")
            } finally {
                connected.value = false
                pending?.fill(0)
                commands.cancel()
                secret.value = false
                writer?.let { runCatching { Os.close(it) } }
                reader?.let { runCatching { Os.close(it) } }
            }
        }
    }
    fun send(command: String) { submit(command) }
    internal fun submit(command: String): Boolean {
        val line = (command + "\n").toByteArray()
        if (line.size > 4096) {
            line.fill(0)
            append("\nLine exceeds 4095 bytes.\n")
            return false
        }
        if (connected.value && input?.trySend(line)?.isSuccess == true) return true
        line.fill(0)
        append(if (connected.value) "\nInput busy. Try again.\n" else "\nReconnect the shell first.\n")
        return false
    }
    fun interrupt() { input?.trySend(byteArrayOf(3)) }
    fun clear() { buffer.value = "" }
    fun restart() {
        val previous = job
        scope.launch(Dispatchers.Main) { previous?.cancelAndJoin(); start() }
    }
    fun close() { scope.cancel() }
    private fun append(text: String) { if (text.isNotEmpty()) buffer.update { shellTranscript(it, text) } }
}
