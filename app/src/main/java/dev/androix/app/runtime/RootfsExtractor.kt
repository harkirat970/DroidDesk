package dev.androix.app.runtime

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.zip.GZIPInputStream

object RootfsExtractor {
    /** Extract only into a fresh directory. Links are deferred so no archive entry can follow one. */
    fun extract(archive: File, destination: File, cancelled: () -> Boolean, report: (Int) -> Unit) {
        require(!destination.exists()) { "Extraction directory must be new" }
        check(destination.mkdirs())
        val root = destination.toPath().toAbsolutePath().normalize()
        val links = mutableListOf<Triple<Path, String, Boolean>>()
        val directories = mutableListOf<Pair<Path, Int>>()
        var count = 0
        var expanded = 0L
        TarArchiveInputStream(GZIPInputStream(archive.inputStream().buffered())).use { tar ->
            while (true) {
                check(!cancelled()) { "Cancelled" }
                val item = tar.nextEntry ?: break
                if (item.name == "." || item.name == "./") continue
                check(++count <= 200000) { "Too many archive entries" }
                val path = ArchivePaths.entry(root, item.name)
                Files.createDirectories(path.parent)
                when {
                    item.isDirectory -> { Files.createDirectories(path); directories += path to (item.mode and 1023) }
                    item.isSymbolicLink || item.isLink -> links += Triple(path, item.linkName, item.isSymbolicLink)
                    item.isFile -> {
                        expanded += item.size
                        check(item.size >= 0 && expanded <= 2L * 1024 * 1024 * 1024) { "Root filesystem exceeds limit" }
                        check(!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) { "Duplicate archive entry" }
                        Files.newOutputStream(path).use { output ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                check(!cancelled()) { "Cancelled" }
                                val read = tar.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                        Os.chmod(path.toString(), item.mode and 1023) // strip setuid/setgid
                    }
                    else -> error("Unsupported archive entry: ${item.name}")
                }
                if (count % 500 == 0) report(count)
            }
        }
        links.filter { !it.third }.forEach { (path, name, _) ->
            val target = ArchivePaths.entry(root, name)
            check(Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) { "Invalid hard link" }
            if (ArchiveHardLinks.create(path, target)) {
                Os.chmod(path.toString(), Os.stat(target.toString()).st_mode and 1023)
            }
        }
        links.filter { it.third }.forEach { (path, name, _) ->
            Files.createSymbolicLink(path, ArchivePaths.symlink(root, path, name))
        }
        directories.asReversed().forEach { (path, mode) -> Os.chmod(path.toString(), mode) }
        check(File(destination, "usr/bin/dpkg").isFile && File(destination, "etc/debian_version").isFile) { "Not a Debian root filesystem" }
        // Android's app umask creates this directory as 0700. It becomes /
        // inside chroot, so Debian's non-root users must be able to traverse it.
        // The Android app-private parent directories retain their permissions.
        Os.chmod(destination.path, 493) // 0755
    }
}
