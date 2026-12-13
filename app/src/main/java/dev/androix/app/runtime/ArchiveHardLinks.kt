package dev.androix.app.runtime

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

object ArchiveHardLinks {
    /** Some Android app SELinux domains deny link(2). A new regular copy is equivalent for these immutable base files. */
    fun create(path: Path, target: Path, link: (Path, Path) -> Unit = { dest, source -> Files.createLink(dest, source); Unit }): Boolean {
        require(Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) { "Invalid hard-link target: $target" }
        require(!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) { "Duplicate hard-link destination: $path" }
        try { link(path, target); return false }
        catch (failure: IOException) {
            // Never replace a pre-existing path, including one created by a failed provider.
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw failure
            try { Files.copy(target, path); return true }
            catch (copyFailure: IOException) { copyFailure.addSuppressed(failure); throw copyFailure }
        }
    }
}
