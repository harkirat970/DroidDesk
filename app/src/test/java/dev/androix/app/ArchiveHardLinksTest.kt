package dev.androix.app

import dev.androix.app.runtime.ArchiveHardLinks
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.AccessDeniedException
import java.nio.file.Files

class ArchiveHardLinksTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun copiesPerlWhenAndroidDeniesHardLinks() {
        val directory = temporary.newFolder().toPath()
        val source = directory.resolve("perl")
        val destination = directory.resolve("perl5.36.0")
        val bytes = byteArrayOf(127, 69, 76, 70, 12, 99)
        Files.write(source, bytes)
        assertTrue(ArchiveHardLinks.create(destination, source) { a, b -> throw AccessDeniedException(a.toString(), b.toString(), "SELinux") })
        assertArrayEquals(bytes, Files.readAllBytes(destination))
        assertArrayEquals(bytes, Files.readAllBytes(source))
    }
    @Test fun refusesToOverwriteExistingDestination() {
        val source = temporary.newFile("source").toPath()
        val destination = temporary.newFile("existing").toPath()
        Files.write(destination, "keep".toByteArray())
        assertThrows(IllegalArgumentException::class.java) { ArchiveHardLinks.create(destination, source) }
        assertEquals("keep", String(Files.readAllBytes(destination)))
    }
    @Test fun rejectsMissingTarget() {
        val directory = temporary.newFolder().toPath()
        assertThrows(IllegalArgumentException::class.java) { ArchiveHardLinks.create(directory.resolve("link"), directory.resolve("missing")) }
    }
}
