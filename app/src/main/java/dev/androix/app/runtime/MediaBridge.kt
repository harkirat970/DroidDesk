package dev.androix.app.runtime

import android.content.Context
import android.media.MediaDataSource
import android.media.AudioManager
import android.os.Build
import kotlin.math.roundToInt
import android.system.Os
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.*
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** Permissions last only for this visible session. Debian never receives camera device nodes. */
object DesktopMedia {
    @Volatile var volumeKeys: ((Int, Boolean) -> Boolean)? = null
    val captureSockets = ConcurrentHashMap<String, Socket>()
    val mic = MutableStateFlow(false)
    val camera = MutableStateFlow<String?>(null)
    val playing = MutableStateFlow<GuestVideo?>(null)
    fun stopSharing() {
        mic.value = false
        camera.value = null
        captureSockets.values.forEach { runCatching { it.close() } }
        playing.value?.close()
    }
}

/** Read a seekable guest file by range. Never interpret a guest path in Android. */
class GuestVideo(private val socket: Socket, private val length: Long,
                 private val input: DataInputStream, private val out: DataOutputStream) : MediaDataSource() {
    override fun getSize() = length
    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || position >= length) return -1
        val n = minOf(size.toLong(), length - position, 512L * 1024).toInt()
        out.writeLong(position)
        out.writeInt(n)
        out.flush()
        input.readFully(buffer, offset, n)
        return n
    }
    override fun close() {
        DesktopMedia.playing.compareAndSet(this, null)
        runCatching { socket.close() }
    }
}

class MediaBridge(private val context: Context, control: File, private val rooted: Boolean) : Closeable {
    private val endpoint = File(control, "media-session")
    private val secret = UUID.randomUUID().toString()
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = Executors.newFixedThreadPool(14)
    private val slots = Semaphore(13)
    private val displays = Semaphore(8)
    private val vaEncoder = AtomicBoolean()
    private val keyWorker = Executors.newSingleThreadExecutor()
    private val pendingKeys = java.util.concurrent.atomic.AtomicInteger()
    private val encoding = AtomicBoolean()
    private val microphone = AtomicBoolean()
    private val camera = AtomicBoolean()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences("androix", Context.MODE_PRIVATE)
    private val server = ServerSocket(0, 6, InetAddress.getByName("127.0.0.1"))

    fun start() {
        endpoint.delete()
        check(endpoint.createNewFile())
        endpoint.writeText(server.localPort.toString() + " " + secret)
        Os.chmod(endpoint.path, 420)
        DesktopMedia.volumeKeys = { direction, down ->
            if (!linked()) false else {
                if (down && pendingKeys.incrementAndGet() <= 2) {
                    keyWorker.execute {
                        try { syncVolume(emptyList(), direction) }
                        finally { pendingKeys.decrementAndGet() }
                    }
                } else if (down) pendingKeys.decrementAndGet()
                true
            }
        }
        pool.execute {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) { client.close(); continue }
                clients.add(client)
                try {
                    pool.execute {
                        try { client.use { serve(it) } }
                        catch (_: IOException) { /* Session or guest disconnected. */ }
                        finally { clients.remove(client); slots.release() }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    clients.remove(client)
                    client.close()
                    break
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 2500
        socket.tcpNoDelay = true
        val input = DataInputStream(socket.getInputStream().buffered(65536))
        val out = DataOutputStream(socket.getOutputStream().buffered(65536))
        val header = StringBuilder()
        try {
            while (header.length < 160) {
                val b = input.read()
                if (b == 10) break
                if (b !in 32..126) return
                header.append(b.toChar())
            }
        } catch (_: IOException) { return }
        val fields = header.toString().split(' ')
        if (fields.size < 2 || fields[0] != secret || header.length >= 160) return
        val action = fields[1]
        socket.soTimeout = 15000
        fun reply(text: String) { out.writeBytes(text + "\n"); out.flush() }
        try {
            when (action) {
                "VAAPI" -> {
                    check(displays.tryAcquire())
                    try {
                        val encoder = VaEncoder()
                        reply("OK " + encoder.limits)
                        socket.soTimeout = 0
                        while (input.readInt() == 1) {
                            socket.soTimeout = 15000
                            exclusive(vaEncoder) { encoder.stream(input, out) }
                            socket.soTimeout = 0
                        }
                    } finally { displays.release() }
                }
                "ENCODE" -> exclusive(encoding) { AvcEncoder.encode(fields.drop(2), input, out) }
                "PLAY" -> {
                    val length = fields[2].toLong()
                    require(length > 0 && RuntimeStore.visible)
                    val video = GuestVideo(socket, length, input, out)
                    check(DesktopMedia.playing.value == null)
                    reply("OK")
                    check(DesktopMedia.playing.compareAndSet(null, video))
                    try {
                        while (!socket.isClosed && RuntimeStore.visible && DesktopMedia.playing.value === video)
                            Thread.sleep(200)
                    } finally { video.close() }
                }
                "MIC" -> exclusive(microphone) { capture(action, socket) { Capture.microphone(context, socket, out) } }
                "CAMERA" -> exclusive(camera) { capture(action, socket) { Capture.camera(context, socket, out) } }
                "STATUS" -> reply("OK " + (if (RuntimeStore.visible && DesktopMedia.mic.value) "mic" else "off"))
                "LENS" -> reply("OK " + (if (RuntimeStore.visible) DesktopMedia.camera.value ?: "off" else "off"))
                "VOLUME" -> reply("OK " + syncVolume(fields))
                else -> reply("ERROR unknown operation")
            }
        } catch (e: Exception) {
            if (!server.isClosed && !socket.isClosed) {
                val why = e.javaClass.simpleName
                runCatching { reply("ERROR $why") }
                if (e !is IOException) RuntimeStore.log("Media $action · $why")
            }
        }
    }

    // Android owns the initial state, route changes and any simultaneous key
    // press. A stale GNOME update must never undo a more recent volume change.
    private fun linked() = RuntimeStore.visible && RuntimeStore.state.value.desktop && !server.isClosed &&
        !audio.isVolumeFixed && prefs.getBoolean("linkedVolume", true) && prefs.getBoolean("audio", true)

    @Synchronized private fun syncVolume(fields: List<String>, step: Int = 0): Int {
        if (!linked()) return -1
        val stream = AudioManager.STREAM_MUSIC
        val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
        val max = audio.getStreamMaxVolume(stream)
        if (max <= min) return -1
        fun percent() = if (audio.isStreamMute(stream)) 0 else
            ((audio.getStreamVolume(stream) - min) * 100.0 / (max - min)).roundToInt().coerceIn(0, 100)
        val initial = percent()
        if (step != 0 || (fields.size == 4 && fields[2].toInt() == initial)) {
            val before = audio.getStreamVolume(stream)
            val index = if (step != 0) (before + step).coerceIn(min, max)
                else min + (fields[3].toInt().coerceIn(0, 100) / 100.0 * (max - min)).roundToInt()
            if (before != index) runCatching {
                audio.setStreamVolume(stream, index, 0)
                Thread.sleep(80)
                // Use the same Android media service on rooted phones whose
                // firmware silently ignores the app's slider. Only a bounded
                // integer from the system volume range enters the command.
                if (rooted && RuntimeStore.visible && RuntimeStore.state.value.desktop &&
                    prefs.getBoolean("linkedVolume", true) && !server.isClosed &&
                    index in min..max && audio.getStreamVolume(stream) == before &&
                    initial == percent()) {
                    val process = ProcessBuilder("su", "-c",
                        "exec /system/bin/cmd media_session volume --stream 3 --set $index")
                        .redirectErrorStream(true).start()
                    process.outputStream.close()
                    try {
                        if (!process.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroy()
                    } finally { process.inputStream.close() }
                }
            }.onFailure { RuntimeStore.log("Volume link · " + it.javaClass.simpleName) }
        }
        return percent()
    }

    private fun capture(action: String, socket: Socket, run: () -> Unit) {
        DesktopMedia.captureSockets[action] = socket
        try { run() } finally { DesktopMedia.captureSockets.remove(action, socket) }
    }

    private fun exclusive(lock: AtomicBoolean, run: () -> Unit) {
        check(lock.compareAndSet(false, true))
        try { run() } finally { lock.set(false) }
    }

    override fun close() {
        DesktopMedia.volumeKeys = null
        keyWorker.shutdownNow()
        DesktopMedia.stopSharing()
        endpoint.delete()
        server.close()
        pool.shutdownNow()
        clients.forEach { runCatching { it.close() } }
    }
}
