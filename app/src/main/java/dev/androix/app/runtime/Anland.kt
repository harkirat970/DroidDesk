package dev.androix.app.runtime

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.StatFs
import dev.androix.app.ShellRunner
import java.io.File

object Anland {
    private const val PACKAGE = "com.anland.consumer"
    const val GLOBAL = "/data/local/tmp/display_daemon.sock"
    const val GUIDE = "https://github.com/SuperTurtleDev/anland/blob/legacy/doc/UserManual/anland_guide.md"
    const val RELEASES = "https://github.com/SuperTurtleDev/anland/releases/tag/5.24"
    const val SOURCE = "https://github.com/Goldzxcbug/Droidspaces-rootfs-Desktop-builder/releases/tag/droidspaces-rootfs-all-wayland"
    private const val URL = "https://github.com/Goldzxcbug/Droidspaces-rootfs-Desktop-builder/releases/download/droidspaces-rootfs-all-wayland/Debian-13-gnome-Wayland-Droidspaces-rootfs-aarch64-v20261129-232350-en.tar.xz"
    private val image = DebianImage("arm64", "d92bd0b023c11356d6ea1891444f7611c7bf8b8f1568aaee91ad2cd9fc1cf2d0", 1032313956)
    fun directory(context: Context) = File(context.noBackupFilesDir, "debian13")
    fun version(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0).versionName }.getOrNull()
    fun validSocket(path: String, container: Boolean) = if (container)
        path.matches(Regex("/data/local/(tmp|Droidspaces/Net)/anland-[a-zA-Z0-9_-]{1,80}[.]sock")) else path == GLOBAL

    fun open(context: Context, path: String) {
        require(validSocket(path, path != GLOBAL))
        context.startActivity(Intent(Intent.ACTION_MAIN).apply {
            setClassName(PACKAGE, "$PACKAGE.SecondaryActivity")
            putExtra("socket_path", path)
            putExtra("window_name", "DroidDesk · Debian 13")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        })
        // Let the compositor start with the consumer's actual orientation.
        File(directory(context), "control/waiting-for-anland").delete()
    }

    suspend fun problem(context: Context, container: Boolean): String? {
        if (version(context)?.startsWith("5.") != true) return "Install Anland 5.x and grant it root access."
        val probe = if (container) "'${DroidspacesRuntime.BINARY}' --help 2>&1 | grep -q -- --anland"
                    else "test -S '$GLOBAL' && grep -Fq ' $GLOBAL' /proc/net/unix"
        val r = ShellRunner.run("test -c /dev/dri/renderD128 && test -c /dev/kgsl-3d0 && ($probe)", context.filesDir, true)
        return if (!r.timedOut && r.exitCode == 0) null else if (container)
            "Check root, the Adreno GPU devices and Droidspaces support for --anland."
        else "Check root and Adreno devices. Install anland-daemon and reboot for chroot."
    }

    fun configure(context: Context, install: Boolean, username: String, password: String, cancelled: () -> Boolean) {
        check(AccountInput.validUsername(username)) { "Choose a lowercase username." }
        check(AccountInput.validPassword(password)) { "Choose a password of 8–128 characters." }
        val dir = directory(context)
        val base = File(context.noBackupFilesDir, "debian/rootfs")
        val archive = File(dir, "debian.tar.gz.part")
        if (install) {
            check("arm64-v8a" in Build.SUPPORTED_ABIS) { "Debian 13 requires ARM64." }
            check(!File(dir, "installed").exists()) { "Debian 13 already installed." }
            check(StatFs(dir.path).availableBytes >= (8L shl 30)) { "Free at least 8 GiB for Debian 13." }
            RuntimeStore.change { it.copy(stage = "Checking Debian 13 download") }
            if (!DebianDownload.verified(image, archive)) {
                DebianDownload.download(image, archive, cancelled, { fraction ->
                    RuntimeStore.change { it.copy(stage = "Downloading Debian 13", progress = fraction) }
                }, URL)
            }
            RuntimeStore.log("Verified Debian 13 GNOME Wayland · SHA-256 ${image.sha256}")
        }
        check(!cancelled())
        var stage = "Starting Debian 13 installer"
        RuntimeStore.change { it.copy(stage = stage, progress = null) }
        val args = listOf("/system/bin/unshare", "-m", "/system/bin/sh", File(dir, "control/anland-install.sh").path,
            base.path, dir.path, if (install) "install" else "password", username)
        val process = ProcessBuilder("su", "-c", "exec " + args.joinToString(" ", transform = DebianService::shellQuote))
            .redirectErrorStream(true).start()
        try {
            // Wait for su and private mounts before sending credentials. Keep
            // stdin open until termination, as some su proxies hang up on EOF.
            var configured = false
            var sent = false
            var detail = ""
            process.outputStream.bufferedWriter().use { input ->
                process.inputStream.bufferedReader().forEachLine { line ->
                    when (line) {
                        "ANDROIX_ANLAND_CONFIGURED" -> configured = true
                        "ANDROIX_INSTALL_STAGE=credentials" -> {
                            check(!sent)
                            input.write(password)
                            input.newLine()
                            input.flush()
                            sent = true
                        }
                        "ANDROIX_INSTALL_STAGE=mount" -> stage = "Preparing private mounts"
                        "ANDROIX_INSTALL_STAGE=extract" -> stage = "Extracting Debian 13"
                        "ANDROIX_INSTALL_STAGE=account" -> stage = "Setting up the Debian account"
                        "ANDROIX_INSTALL_STAGE=finish" -> stage = "Finishing Debian 13 setup"
                        else -> {
                            detail = (detail + line.replace(password, "[redacted]") + "\n").takeLast(600)
                            return@forEachLine
                        }
                    }
                    RuntimeStore.change { it.copy(stage = stage) }
                }
            }
            val status = process.waitFor()
            check(status == 0 && configured && sent) {
                "$stage failed (exit $status). " + detail.trim().ifEmpty { "Check root access and retry setup." }
            }
            if (install) {
                File(dir, "installed").writeText(image.sha256)
                archive.delete()
            }
            RuntimeStore.change { it.copy(stage = if (install) "Debian 13 installed" else "Debian 13 password changed") }
        } finally { if (process.isAlive) process.destroy() }
    }
}
