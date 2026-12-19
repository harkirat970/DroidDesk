package dev.androix.app.runtime

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.SystemClock
import java.io.DataInputStream
import java.io.DataOutputStream

/** A VA display can host one sequential, synchronous NV12 -> AVC stream.
 * Unlike file export, VA clients must receive one access unit per submitted frame. */
internal class VaEncoder {
    private val maxWidth = if (runCatching { AvcEncoder.select(1920, 1080, 30, true) }.isSuccess)
        1920 else AvcEncoder.select(1280, 720, 30, true).let { 1280 }
    private val maxHeight = maxWidth * 9 / 16
    val limits = "$maxWidth $maxHeight"

    fun stream(input: DataInputStream, out: DataOutputStream) {
        val w = input.readInt()
        val h = input.readInt()
        val fps = input.readInt()
        val rate = input.readInt()
        require(w in 128..maxWidth && h in 128..maxHeight && w % 2 == 0 && h % 2 == 0)
        require(fps in 1..60 && rate in 64000..60000000)
        val device = AvcEncoder.select(w, h, fps, true)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 30)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_BIT_RATE, rate)
            if (android.os.Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        }
        val codec = MediaCodec.createByCodecName(device.name)
        var count = 0L
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val raw = ByteArray(w * h * 3 / 2)
            val result = ByteArray(raw.size)
            val meta = MediaCodec.BufferInfo()
            var headers = ByteArray(0)
            var bitrate = rate
            while (true) {
                val op = input.readInt()
                if (op == 0) return
                require(op == 2 || op == 3)
                val next = input.readInt()
                require(next in 64000..60000000)
                input.readFully(raw)
                if ((op == 3 && count > 0) || next != bitrate) {
                    codec.setParameters(Bundle().apply {
                        if (op == 3) putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                        if (next != bitrate) putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, next)
                    })
                    bitrate = next
                }
                val index = codec.dequeueInputBuffer(500000)
                check(index >= 0)
                codec.getInputBuffer(index)!!.apply { clear(); put(raw) }
                codec.queueInputBuffer(index, 0, raw.size, count * 1000000 / fps, 0)
                val deadline = SystemClock.elapsedRealtime() + 1500
                while (true) {
                    check(SystemClock.elapsedRealtime() < deadline) { "Encoder requires frame buffering" }
                    val id = codec.dequeueOutputBuffer(meta, 100000)
                    if (id < 0) continue
                    try {
                        if (meta.size == 0) continue
                        val buffer = codec.getOutputBuffer(id)!!
                        if (meta.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            headers = ByteArray(meta.size).also { buffer.get(it) }
                            continue
                        }
                        val key = meta.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        check(meta.size <= result.size)
                        buffer.get(result, 0, meta.size)
                        out.writeInt(meta.size + if (key) headers.size else 0)
                        if (key) out.write(headers)
                        out.write(result, 0, meta.size)
                        out.flush()
                        if (++count == 1L) RuntimeStore.log("VA-API · ${device.name} · $w × $h")
                        break
                    } finally { codec.releaseOutputBuffer(id, false) }
                }
            }
        } finally {
            codec.release()
            if (count > 0) RuntimeStore.log("VA-API encoded $count frames")
        }
    }
}
