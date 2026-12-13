package dev.androix.app

import dev.androix.app.runtime.ArchivePaths
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Paths

class ArchivePathsTest {
    private val root = Paths.get("test-rootfs").toAbsolutePath().normalize()
    @Test fun normalEntriesStayInsideRoot() {
        assertEquals(root.resolve("usr/bin/bash"), ArchivePaths.entry(root, "./usr/bin/bash"))
    }
    @Test fun rejectsTraversalAndAbsolutePaths() {
        for (name in listOf("../escape", "usr/../../escape", "/system/bin/sh", "usr\\..\\escape", "./")) {
            assertThrows(IllegalArgumentException::class.java) { ArchivePaths.entry(root, name) }
        }
    }
    @Test fun convertsGuestAbsoluteLinkToInternalRelativeLink() {
        val link = root.resolve("etc/mtab")
        assertEquals(Paths.get("../proc/mounts"), ArchivePaths.symlink(root, link, "/proc/mounts"))
    }
    @Test fun rejectsLinkEscape() {
        assertThrows(IllegalArgumentException::class.java) { ArchivePaths.symlink(root, root.resolve("bin/link"), "../../outside") }
    }
    @Test fun permitsUsualMergedUsrLinks() {
        assertEquals(Paths.get("usr/bin"), ArchivePaths.symlink(root, root.resolve("bin"), "usr/bin"))
    }
    @Test fun rejectsLayerWhiteouts() {
        assertThrows(IllegalArgumentException::class.java) { ArchivePaths.entry(root, "etc/.wh.passwd") }
    }
}
