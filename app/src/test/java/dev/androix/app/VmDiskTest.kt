package dev.androix.app
import dev.androix.app.runtime.VmDisk
import org.junit.Test
import org.junit.Assert.assertThrows
import java.nio.ByteBuffer
class VmDiskTest {
    private fun header() = ByteBuffer.allocate(104).apply { putInt(0x514649fb); putInt(3); position(24); putLong(8L*1024*1024*1024) }.array()
    @Test fun acceptsStandaloneDisk() { VmDisk.validateHeader(header()) }
    @Test fun rejectsBackingFile() { val h=header(); ByteBuffer.wrap(h).putLong(8,104); assertThrows(IllegalArgumentException::class.java) { VmDisk.validateHeader(h) } }
    @Test fun rejectsExternalData() { val h=header(); ByteBuffer.wrap(h).putLong(72,4); assertThrows(IllegalArgumentException::class.java) { VmDisk.validateHeader(h) } }
    @Test fun rejectsUnknownFormat() { assertThrows(IllegalArgumentException::class.java) { VmDisk.validateHeader(ByteArray(104)) } }
}
