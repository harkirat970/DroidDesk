package dev.androix.app.runtime

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipFile

object GpuDriverPackage {
    const val LIMIT = 128L * 1024 * 1024
    fun copyBounded(input: InputStream, output: File, limit: Long = LIMIT) {
        output.outputStream().use { out ->
            val buffer = ByteArray(65536); var total = 0L
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                total += n; require(total <= limit) { "Driver package exceeds the size limit" }
                out.write(buffer, 0, n)
            }
        }
    }
    fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val b = ByteArray(65536); while (true) { val n = input.read(b); if (n < 0) break; digest.update(b, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun validate(bytes: ByteArray) {
        require(bytes.size >= 64 && bytes[0] == 127.toByte() && bytes.copyOfRange(1,4).contentEquals("ELF".toByteArray())) { "Not an ELF driver library" }
        require(bytes[4] == 2.toByte() && bytes[5] == 1.toByte()) { "Requires a 64-bit little-endian Linux driver" }
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(header.getShort(16).toInt() == 3 && header.getShort(18).toInt() == 183) { "Requires an ARM64 shared library" }
        val strings = bytes.toString(Charsets.ISO_8859_1)
        require(strings.contains("vk_icdGetInstanceProcAddr")) { "Library is not a Vulkan ICD" }
        require(strings.contains("libc.so.6") && !strings.contains("libandroid.so") && !strings.contains("LIBC_N")) { "Use the Linux/glibc driver, not an Android/Adrenotools driver" }
        for (match in Regex("GLIBC_(\\d+)\\.(\\d+)").findAll(strings)) {
            val major = match.groupValues[1].toInt(); val minor = match.groupValues[2].toInt()
            require(major < 2 || major == 2 && minor <= 36) { "This driver requires glibc $major.$minor; Debian 12 provides 2.36" }
        }
        for (match in Regex("GLIBCXX_3\\.4\\.(\\d+)").findAll(strings))
            require(match.groupValues[1].toInt() <= 30) { "This driver requires a newer C++ runtime than Debian 12" }
    }
    fun stage(archive: File, directory: File, label: String, expectedSha: String = ""): String {
        require(archive.length() in 64..LIMIT) { "Invalid driver package size" }
        val packageHash = hash(archive)
        require(expectedSha.isBlank() || packageHash.equals(expectedSha.removePrefix("sha256:"), true)) { "SHA-256 mismatch; package rejected" }
        val temporary = File(directory, "candidate.so")
        directory.mkdirs()
        try {
            val signature = archive.inputStream().use { it.read() }
            if (signature == 0x7f) archive.inputStream().use { copyBounded(it, temporary) }
            else ZipFile(archive).use { zip ->
                // Never extract archive paths. Select one known Linux library.
                val entries = zip.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('/') == "libvulkan_freedreno.so" && !it.name.split('/').contains("android") }.toList()
                val linux = entries.filter { it.name.split('/').contains("linux") }
                val selected = (if (linux.isNotEmpty()) linux else entries).singleOrNull()
                    ?: error("Choose a ZIP containing one Linux libvulkan_freedreno.so")
                require(selected.size in 64..LIMIT) { "Invalid unpacked driver size" }
                zip.getInputStream(selected).use { copyBounded(it, temporary) }
            }
            validate(temporary.readBytes())
            val libraryHash = hash(temporary)
            temporary.copyTo(File(directory, "library.so"), overwrite = true)
            archive.copyTo(File(directory, "original.package"), overwrite = true)
            File(directory, "sha256").writeText(libraryHash)
            File(directory, "description").writeText(label.filter { !it.isISOControl() }.take(160) + "\nSHA-256: $packageHash\n")
            return packageHash
        } finally { temporary.delete() }
    }
}
