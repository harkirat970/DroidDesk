package dev.androix.app

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShellOutputTest {
    private fun transcript(text: String, packetSize: Int): String {
        val decoder = ShellDecoder()
        val buffer = ByteBuffer.wrap(text.toByteArray())
        var result = ""
        while (buffer.hasRemaining()) {
            val length = minOf(packetSize, buffer.remaining())
            result = shellTranscript(result, decoder.read(buffer, length))
        }
        return result
    }

    @Test fun splitPacketsPreserveUnicodeAndHideTerminalEscapes() {
        val data = "\u001b]0;window title\u0007\u001b[1;32m✓ Debian 🐧\u001b[0m\r\nuser@host:~$ "
        for (size in 1..data.length) {
            assertEquals("✓ Debian 🐧\nuser@host:~$ ", transcript(data, size))
        }
    }

    @Test fun progressReplacesOneLineWithoutLosingPreviousCommands() {
        val data = "download\r\n0%\r50%\r100%\r\n🪐\bDone"
        for (size in 1..data.length) {
            assertEquals("download\n100%\nDone", transcript(data, size))
        }
    }

    @Test fun truncatedHistoryNeverStartsWithHalfOfAnEmoji() {
        val output = shellTranscript("🐧", "x".repeat(31999))
        assertEquals(31999, output.length)
        assertFalse(output.first().isLowSurrogate())
    }
}
