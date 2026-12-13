package dev.androix.app.runtime

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes

/** A private /run for the single active PRoot desktop. Package installs can
 * leave /run/systemd/seats in the image even though logind never ran. */
internal object ProotSession {
    // PRoot can't start a system service manager. Debian's systemd-only
    // activation files run /bin/false, and hardware daemons can stall Shell
    // for 25 seconds per call. Restrict activation on this private bus only.
    fun prepareBus(rootfs: File, run: File): File {
        val source = rootfs.resolve("usr/share/dbus-1/system.conf")
        check(Files.isRegularFile(source.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            source.canonicalFile.toPath().startsWith(rootfs.canonicalFile.toPath()) &&
            source.length() <= 1024 * 1024) { "Missing or invalid PRoot D-Bus configuration" }
        val config = source.readText()
            .replace("<standard_system_servicedirs/>", "<servicedir>/run/proot-services</servicedir>")
            .replace("<includedir>system.d</includedir>", "<includedir>/usr/share/dbus-1/system.d</includedir>")
        return run.resolve("proot-bus.conf").apply { writeText(config) }
    }

    fun clearRun(cache: File) {
        val run = cache.toPath().resolve("proot-run")
        // Never follow guest symlinks when discarding stale sockets and PIDs.
        if (Files.exists(run, LinkOption.NOFOLLOW_LINKS)) {
            Files.walkFileTree(run, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }

    fun prepareRun(cache: File): File {
        clearRun(cache)
        val run = cache.toPath().resolve("proot-run")
        Files.createDirectory(run)
        Files.createDirectory(run.resolve("androix"))
        return run.toFile()
    }
}
