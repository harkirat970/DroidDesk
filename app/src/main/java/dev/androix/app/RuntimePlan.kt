package dev.androix.app

enum class RuntimeMode(val title: String, val subtitle: String, val details: String) {
    ROOTLESS("Rootless", "No root · no KVM", "Embedded PRoot is planned for Debian userspace. It shares Android’s kernel and adds system-call translation overhead. Native runtime packaging is not implemented yet."),
    ROOTED("Rooted", "Native chroot", "Planned for phones with granted root and compatible kernel features. This avoids PRoot translation. Root alone does not guarantee GPU or camera access."),
    VM("Virtual machine", "Separate Linux kernel", "Planned for phones with usable KVM or AVF. A visible device node or advertised feature is only a hint; VM creation and boot must succeed before this mode is available.");
}

object RootIdentity {
    // su may print banners. Only a successful command and an exact id -u result establish root.
    fun granted(result: ShellResult) = !result.timedOut && result.exitCode == 0 &&
        result.output.lineSequence().any { it.trim() == "0" }
}
