package dev.androix.app.runtime

import java.nio.ByteBuffer
import java.nio.ByteOrder

object VmDisk {
    fun validateHeader(bytes: ByteArray) {
        require(bytes.size >= 104) { "Disk header is incomplete" }
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(header.int == 0x514649fb) { "Choose a QCOW2 disk image" }
        val version = header.int
        require(version == 2 || version == 3) { "Unsupported QCOW2 version" }
        require(header.long == 0L && header.int == 0) { "Backing files are not supported" }
        header.position(24)
        require(header.long in 1..(256L * 1024 * 1024 * 1024)) { "Disk virtual size must be below 256 GiB" }
        require(header.int == 0) { "Encrypted images are not supported" }
        if (version == 3) { header.position(72); require(header.long and 4L == 0L) { "External data files are not supported" } }
    }
}
