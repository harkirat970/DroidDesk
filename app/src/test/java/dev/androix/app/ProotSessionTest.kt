package dev.androix.app

import dev.androix.app.runtime.ProotSession
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class ProotSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun cleanRunBetweenStartsKeepsPackageFiles() {
        val cache = tmp.newFolder("cache")
        val packageSeats = tmp.newFolder("rootfs", "run", "systemd", "seats")
        val previous = ProotSession.prepareRun(cache)
        previous.resolve("systemd/seats").mkdirs()
        previous.resolve("dbus").mkdirs()
        previous.resolve("dbus/system_bus_socket").writeText("stale")
        previous.resolve("user/1000").mkdirs()
        previous.resolve("user/1000/androix-gnome-ready").createNewFile()
        val run = ProotSession.prepareRun(cache)
        assertEquals(listOf("androix"), run.list()?.toList())
        assertTrue(run.resolve("androix").isDirectory)
        assertTrue(packageSeats.isDirectory)
    }

    @Test fun onlyPrivateBusUsesFilteredActivation() {
        val rootfs = tmp.newFolder("rootfs")
        val config = rootfs.resolve("usr/share/dbus-1/system.conf")
        requireNotNull(config.parentFile).mkdirs()
        val original = "<standard_system_servicedirs/><includedir>system.d</includedir>"
        config.writeText(original)
        val run = ProotSession.prepareRun(tmp.newFolder("cache"))
        val overlay = ProotSession.prepareBus(rootfs, run)
        assertEquals(run, overlay.parentFile)
        assertTrue(overlay.readText().contains("/run/proot-services"))
        assertTrue(overlay.readText().contains("/usr/share/dbus-1/system.d"))
        assertEquals(original, config.readText())
    }

    @Test fun staleLinksNeverDeleteWorkspaceFiles() {
        val cache = tmp.newFolder("cache")
        val home = tmp.newFolder("home")
        val document = home.resolve("document").apply { writeText("keep") }
        val run = ProotSession.prepareRun(cache)
        try {
            Files.createSymbolicLink(run.resolve("link").toPath(), home.toPath())
        } catch (e: java.nio.file.FileSystemException) {
            org.junit.Assume.assumeNoException("Host does not support symlinks", e)
        }
        ProotSession.prepareRun(cache)
        assertEquals("keep", document.readText())
    }
}
