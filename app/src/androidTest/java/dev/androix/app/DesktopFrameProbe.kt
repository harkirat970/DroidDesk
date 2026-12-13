package dev.androix.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import dev.androix.app.runtime.DebianService
import kotlinx.coroutines.runBlocking
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** Test-only authenticated RFB client: checks real pixels, never prints credentials. */
object DesktopFrameProbe {
    private fun readPassword(context: Context): ByteArray {
        val file = File(context.noBackupFilesDir, "debian/rootfs/home/androix/.vnc/passwd")
        val stored = runBlocking { ShellRunner.run("base64 " + DebianService.shellQuote(file.path), context.filesDir, true) }
        check(stored.exitCode == 0) { "Cannot read local viewer credentials for the test" }
        val encrypted = Base64.decode(stored.output.trim(), Base64.DEFAULT)
        check(encrypted.size == 8)
        return try { des(Cipher.DECRYPT_MODE, byteArrayOf(23, 82, 107, 6, 35, 78, 88, 7), encrypted) } finally { encrypted.fill(0) }
    }

    fun withPassword(context: Context, submit: (String) -> Unit) {
        val password = readPassword(context)
        try { submit(String(password, Charsets.ISO_8859_1).trimEnd('\u0000')) } finally { password.fill(0) }
    }

    fun capture(context: Context): Int {
        val password = readPassword(context)
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", 5901), 5000)
                socket.soTimeout = 15000
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())
                val banner = ByteArray(12).also(input::readFully)
                check(String(banner, Charsets.US_ASCII) == "RFB 003.008\n") { "Unexpected RFB handshake" }
                output.write(banner); output.flush()
                val count = input.readUnsignedByte()
                check(count in 1..32) { "VNC refused the connection" }
                val types = ByteArray(count).also(input::readFully)
                check(types.contains(2)) { "VNC password authentication unavailable" }
                output.writeByte(2); output.flush()
                output.write(des(Cipher.ENCRYPT_MODE, password, ByteArray(16).also(input::readFully)))
                output.flush()
                check(input.readInt() == 0) { "VNC authentication failed" }
                output.writeByte(1); output.flush()
                val width = input.readUnsignedShort()
                val height = input.readUnsignedShort()
                check(width in 1..4096 && height in 1..4096)
                input.readFully(ByteArray(16))
                val titleSize = input.readInt()
                check(titleSize in 0..4096)
                input.readFully(ByteArray(titleSize))
                // 32-bit little-endian BGRX pixels, raw rectangles only.
                output.write(byteArrayOf(0, 0, 0, 0, 32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0))
                output.write(byteArrayOf(2, 0, 0, 1, 0, 0, 0, 0))
                output.writeByte(3); output.writeByte(0)
                output.writeShort(0); output.writeShort(0); output.writeShort(width); output.writeShort(height)
                output.flush()
                val pixels = IntArray(width * height)
                var received = 0
                while (received < pixels.size) {
                    when (input.readUnsignedByte()) {
                        0 -> {
                            input.readUnsignedByte()
                            repeat(input.readUnsignedShort()) {
                                val x = input.readUnsignedShort(); val y = input.readUnsignedShort()
                                val w = input.readUnsignedShort(); val h = input.readUnsignedShort()
                                check(input.readInt() == 0 && x + w <= width && y + h <= height)
                                repeat(h) { row -> repeat(w) { col ->
                                    val b = input.readUnsignedByte(); val g = input.readUnsignedByte(); val r = input.readUnsignedByte()
                                    input.readUnsignedByte()
                                    pixels[(y + row) * width + x + col] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                                } }
                                received += w * h
                            }
                        }
                        2 -> Unit // Bell
                        3 -> { input.readFully(ByteArray(3)); val size = input.readInt(); check(size in 0..1048576); input.readFully(ByteArray(size)) }
                        else -> error("Unexpected RFB message")
                    }
                }
                val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
                File(context.cacheDir, "desktop-test.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                return pixels.asSequence().filterIndexed { index, _ -> index % 31 == 0 }.distinct().count()
            }
        } finally { password.fill(0) }
    }

    private fun des(mode: Int, key: ByteArray, bytes: ByteArray): ByteArray {
        // RFB uses the reverse bit order of standard DES in each key byte.
        val reversed = key.map { (Integer.reverse(it.toInt() and 255) ushr 24).toByte() }.toByteArray()
        return Cipher.getInstance("DES/ECB/NoPadding").run {
            init(mode, SecretKeySpec(reversed, "DES")); reversed.fill(0); doFinal(bytes)
        }
    }
}
