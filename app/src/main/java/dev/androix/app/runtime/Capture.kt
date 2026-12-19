package dev.androix.app.runtime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.*
import android.os.Handler
import android.os.HandlerThread
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

internal object Capture {
    fun microphone(context: Context, socket: Socket, out: DataOutputStream) {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        check(RuntimeStore.visible && DesktopMedia.mic.value)
        val min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        require(min > 0)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 48000,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 7680))
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            out.writeBytes("OK pcm_s16le 48000 1\n")
            val buffer = ByteArray(1920)
            while (RuntimeStore.visible && DesktopMedia.mic.value && !socket.isClosed) {
                val n = recorder.read(buffer, 0, buffer.size)
                check(n > 0)
                if (!DesktopMedia.mic.value || !RuntimeStore.visible) break
                out.write(buffer, 0, n)
                out.flush()
            }
        } finally { recorder.release() }
    }

    @Suppress("DEPRECATION")
    fun camera(context: Context, socket: Socket, out: DataOutputStream) {
        check(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        val lens = DesktopMedia.camera.value ?: error("Camera sharing off")
        check(RuntimeStore.visible)
        val facing = if (lens == "Front") CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val manager = context.getSystemService(CameraManager::class.java)
        val id = manager.cameraIdList.first {
            manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == facing
        }
        val config = manager.getCameraCharacteristics(id)[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!
        val size = config.getOutputSizes(ImageFormat.JPEG).filter { it.width <= 1920 && it.height <= 1080 }
            .minBy { abs(it.width - 640) + abs(it.height - 480) }
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 3)
        val thread = HandlerThread("DroidDesk camera").apply { start() }
        val handler = Handler(thread.looper)
        val device = AtomicReference<CameraDevice>()
        val queue = ArrayBlockingQueue<ByteArray>(1)
        val stopped = AtomicBoolean()
        fun active() = !stopped.get() && !socket.isClosed && RuntimeStore.visible && lens == DesktopMedia.camera.value
        try {
            reader.setOnImageAvailableListener({ r ->
                if (active()) runCatching {
                    r.acquireLatestImage()?.use { image ->
                        val bytes = image.planes[0].buffer
                        if (queue.isEmpty()) queue.offer(ByteArray(bytes.remaining()).also { bytes.get(it) })
                    }
                }
            }, handler)
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onDisconnected(camera: CameraDevice) { stopped.set(true); camera.close() }
                override fun onError(camera: CameraDevice, error: Int) = onDisconnected(camera)
                override fun onOpened(camera: CameraDevice) {
                    device.set(camera)
                    if (!active()) return camera.close()
                    runCatching {
                        camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigureFailed(session: CameraCaptureSession) { stopped.set(true) }
                            override fun onConfigured(session: CameraCaptureSession) {
                                if (!active()) return session.close()
                                runCatching {
                                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(reader.surface)
                                        set(CaptureRequest.JPEG_QUALITY, 78.toByte())
                                    }.build()
                                    session.setRepeatingRequest(request, null, handler)
                                }.onFailure { stopped.set(true) }
                            }
                        }, handler)
                    }.onFailure { stopped.set(true) }
                }
            }, handler)
            var waiting = 0
            var started = false
            while (active()) {
                val jpeg = queue.poll(150, TimeUnit.MILLISECONDS)
                if (jpeg == null) { check(++waiting < 60); continue }
                if (!active()) break
                waiting = 0
                if (!started) { out.writeBytes("OK mjpeg\n"); started = true }
                out.write(jpeg)
                out.flush()
            }
        } finally {
            stopped.set(true)
            device.get()?.close()
            reader.close()
            thread.quitSafely()
        }
    }
}
