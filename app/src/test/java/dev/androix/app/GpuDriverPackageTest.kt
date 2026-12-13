package dev.androix.app

import dev.androix.app.runtime.GpuDriverPackage
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GpuDriverPackageTest {
    private fun library(abi: String = "GLIBC_2.34", machine: Int = 183): ByteArray {
        val header = ByteArray(64)
        header[0]=127; header[1]=69; header[2]=76; header[3]=70; header[4]=2; header[5]=1
        ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).putShort(16,3).putShort(18,machine.toShort())
        return header + "libc.so.6\u0000vk_icdGetInstanceProcAddr\u0000$abi\u0000".toByteArray()
    }
    @Test fun rejectsNewerLibcAndWrongArchitecture() {
        for (bytes in listOf(library("GLIBC_2.38"),library("GLIBCXX_3.4.32"),library(machine=62),ByteArray(80)))
            assertThrows(IllegalArgumentException::class.java) { GpuDriverPackage.validate(bytes) }
        GpuDriverPackage.validate(library())
    }
    @Test fun bundleChoosesLinuxAndChecksChecksum() {
        val dir=Files.createTempDirectory("driver-test").toFile()
        try {
            val zip=File(dir,"driver.zip")
            ZipOutputStream(zip.outputStream()).use { out ->
                for ((name,bytes) in listOf("android/libvulkan_freedreno.so" to ByteArray(90),"linux/libvulkan_freedreno.so" to library())) {
                    out.putNextEntry(ZipEntry(name)); out.write(bytes); out.closeEntry()
                }
                out.putNextEntry(ZipEntry("../../escape")); out.write(byteArrayOf(1)); out.closeEntry()
            }
            val target=File(dir,"stage")
            assertThrows(IllegalArgumentException::class.java) { GpuDriverPackage.stage(zip,target,"test","0".repeat(64)) }
            GpuDriverPackage.stage(zip,target,"test",GpuDriverPackage.hash(zip))
            assertArrayEquals(library(),File(target,"library.so").readBytes())
            assertFalse(File(dir,"escape").exists())
        } finally { dir.deleteRecursively() }
    }
}
