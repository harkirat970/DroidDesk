package dev.androix.app.runtime

import android.content.Context
import android.media.*
import android.os.Handler
import android.os.Looper
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Playback-only PCM bridge. The FIFO stays inside DroidDesk's private directory. */
class AudioBridge(private val context: Context, private val control: File) {
    private var job: Job? = null
    @Volatile private var focus = 0
    companion object { val framesWritten = AtomicLong(); val framesPlayed = AtomicLong() }

    fun start(scope: CoroutineScope) {
        framesWritten.set(0); framesPlayed.set(0)
        val dispatcher = Executors.newSingleThreadExecutor { task ->
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
                task.run()
            }, "DroidDesk PCM")
        }.asCoroutineDispatcher()
        job = scope.launch(dispatcher) {
            val manager = context.getSystemService(AudioManager::class.java)
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener({ focus = it }, Handler(Looper.getMainLooper())).build()
            var track: AudioTrack? = null
            var descriptor: java.io.FileDescriptor? = null
            var requested = false
            var retryAfter = 0L
            var waitForNewStream = false
            try {
                val pipe = File(control, "audio.pipe")
                while (isActive && !pipe.exists()) delay(100)
                ensureActive()
                val fd = Os.open(pipe.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0)
                descriptor = fd
                check(OsConstants.S_ISFIFO(Os.fstat(fd).st_mode)) { "Audio endpoint is not a pipe" }
                val output = AudioTrack.Builder().setAudioAttributes(attributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(19200, AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT) * 2)).build()
                track = output
                check(output.state == AudioTrack.STATE_INITIALIZED) { "Android audio could not initialize" }
                // At most 20 ms per blocking write. Let AudioTrack pace the
                // producer instead of polling a busy coroutine pool.
                val bytes = ByteArray(3840)
                var buffered = 0
                var lastSound = android.os.SystemClock.elapsedRealtime()
                var announced = false
                var ducked = false
                var underruns = 0
                while (isActive) {
                    val count = try { Os.read(fd, bytes, buffered, bytes.size - buffered) }
                        catch (e: ErrnoException) { if (e.errno == OsConstants.EAGAIN) 0 else throw e }
                    if (count == 0) {
                        if (requested && android.os.SystemClock.elapsedRealtime() - lastSound > 15000) {
                            manager.abandonAudioFocusRequest(request); focus = 0; requested = false
                            if (output.playState == AudioTrack.PLAYSTATE_PLAYING) { output.pause(); output.flush() }
                        }
                        delay(3); continue
                    }
                    val total = buffered + count
                    val length = total / 4 * 4
                    val sound = (0 until length).any { bytes[it] != 0.toByte() }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (focus == AudioManager.AUDIOFOCUS_LOSS) {
                        manager.abandonAudioFocusRequest(request)
                        focus = 0
                        requested = false
                        waitForNewStream = true
                    }
                    if (now - lastSound > 1200) waitForNewStream = false
                    if (sound) lastSound = now
                    if (sound && !requested && !waitForNewStream && now >= retryAfter) {
                        requested = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                        focus = if (requested) AudioManager.AUDIOFOCUS_GAIN else 0
                        retryAfter = now + 2000
                    }
                    val playing = focus == AudioManager.AUDIOFOCUS_GAIN || focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                    if (playing) {
                        val duck = focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                        if (duck != ducked) {
                            output.setVolume(if (duck) .2f else 1f)
                            ducked = duck
                        }
                        if (output.playState != AudioTrack.PLAYSTATE_PLAYING) output.play()
                        var offset = 0
                        while (offset < length && isActive && focus != AudioManager.AUDIOFOCUS_LOSS && focus != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            val written = output.write(bytes, offset, length - offset, AudioTrack.WRITE_BLOCKING)
                            check(written >= 0) { "Android audio write failed ($written)" }
                            offset += written
                            framesWritten.addAndGet(written / 4L)
                            if (written == 0) delay(1)
                        }
                        framesPlayed.set(output.playbackHeadPosition.toLong() and 0xffffffffL)
                        val drops = output.underrunCount
                        if (drops > underruns) {
                            underruns = drops
                            if (drops == 1 || drops % 20 == 0)
                                android.util.Log.w("DroidDeskAudio", "Output underruns: $drops")
                        }
                        if (sound && !announced) { RuntimeStore.log("Android audio playback active · 48 kHz stereo."); announced = true }
                    } else {
                        if (output.playState == AudioTrack.PLAYSTATE_PLAYING) { output.pause(); output.flush() }
                        delay(maxOf(1L, length * 1000L / 192000))
                    }
                    if (requested && now - lastSound > 15000) {
                        manager.abandonAudioFocusRequest(request); focus = 0; requested = false
                    }
                    buffered = total - length
                    if (buffered > 0) bytes.copyInto(bytes, 0, length, total)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { RuntimeStore.log("Audio unavailable: ${e.message}") }
            finally {
                runCatching { track?.pause(); track?.flush(); track?.release() }
                descriptor?.let { runCatching { Os.close(it) } }
                manager.abandonAudioFocusRequest(request)
            }
        }.also { it.invokeOnCompletion { dispatcher.close() } }
    }
    suspend fun stop() { job?.cancelAndJoin(); job = null }
}
