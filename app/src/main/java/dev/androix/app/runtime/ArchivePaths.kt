package dev.androix.app.runtime

import java.nio.file.Path

object ArchivePaths {
    fun entry(root: Path, name: String): Path {
        require(name.isNotBlank() && !name.startsWith('/') && !name.contains('\\') && !name.contains('\u0000')) { "Invalid archive path" }
        val target = root.resolve(name).normalize()
        require(target.startsWith(root) && target != root) { "Archive path escapes root" }
        require(target.fileName.toString().startsWith(".wh.").not()) { "Unexpected layered image" }
        return target
    }
    fun symlink(root: Path, link: Path, name: String): Path {
        require(name.isNotBlank() && !name.contains('\\') && !name.contains('\u0000')) { "Invalid link" }
        val destination = if (name.startsWith('/')) root.resolve(name.trimStart('/')).normalize()
            else link.parent.resolve(name).normalize()
        require(destination.startsWith(root)) { "Archive link escapes root" }
        return link.parent.relativize(destination)
    }
}
