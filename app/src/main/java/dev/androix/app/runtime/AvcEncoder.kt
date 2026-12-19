package dev.androix.app.runtime

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import java.io.DataInputStream
import java.io.DataOutputStream

/** One bounded NV12 stream from the desktop, Annex B H.264 in return. */
internal object AvcEncoder {
    private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val NV12 = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar

    fun select(width: Int, height: Int, fps: Int, baseline: Boolean = false): MediaCodecInfo {
        return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            info.isEncoder && (if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                else info.name.startsWith("OMX.qcom.")) && MIME in info.supportedTypes &&
                runCatching {
                    val caps = info.getCapabilitiesForType(MIME)
                    NV12 in caps.colorFormats && caps.videoCapabilities?.areSizeAndRateSupported(width, height, fps.toDouble()) == true &&
                        (!baseline || caps.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline })
                }.getOrDefault(false)
        } ?: error("No hardware AVC encoder for this size and rate")
    }

    fun encode(args: List<String>, input: DataInputStream, out: DataOutputStream) {
        val (width, height, fps, kbps) = args.map(String::toInt)
        require(width in 128..3840 && height in 128..3840 && width % 2 == 0 && height % 2 == 0 &&
            width * height <= 3840 * 2160 && fps in 1..60 && kbps in 128..60000)
        val info = select(width, height, fps)
        val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, NV12)
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val codec = MediaCodec.createByCodecName(info.name)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            out.writeBytes("OK " + info.name + "\n")
            out.flush()
            val frame = ByteArray(width * height * 3 / 2)
            val output = MediaCodec.BufferInfo()
            var count = 0L
            var eof = false
            var deadline = SystemClock.elapsedRealtime() + 15000
            val chunk = ByteArray(65536)
            while (!Thread.currentThread().isInterrupted) {
                val index = if (eof) -1 else codec.dequeueInputBuffer(3000)
                if (index >= 0) {
                    val length = input.readInt()
                    require(length == 0 || length == frame.size)
                    eof = length == 0
                    if (!eof) {
                        input.readFully(frame)
                        codec.getInputBuffer(index)!!.apply { clear(); put(frame) }
                    }
                    codec.queueInputBuffer(index, 0, length, count * 1000000 / fps,
                        if (eof) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!eof) count++
                    deadline = SystemClock.elapsedRealtime() + 15000
                }
                var wait = if (eof || index < 0) 5000L else 0L
                while (true) {
                    val id = codec.dequeueOutputBuffer(output, wait)
                    if (id < 0) break
                    try {
                        if (output.size > 0) {
                            val data = codec.getOutputBuffer(id)!!
                            data.limit(output.offset + output.size)
                            data.position(output.offset)
                            out.writeInt(output.size)
                            while (data.hasRemaining()) {
                                val n = minOf(chunk.size, data.remaining())
                                data.get(chunk, 0, n)
                                out.write(chunk, 0, n)
                            }
                            out.flush()
                        }
                    } finally { codec.releaseOutputBuffer(id, false) }
                    if (output.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        out.writeInt(0)
                        out.flush()
                        RuntimeStore.log("Encoded $count frames · " + info.name)
                        return
                    }
                    wait = 0
                }
                check(SystemClock.elapsedRealtime() < deadline) { "Video encoder stalled" }
            }
        } finally { codec.release() }
    }
}
