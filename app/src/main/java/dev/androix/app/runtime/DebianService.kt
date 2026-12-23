package dev.androix.app.runtime

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import android.net.ConnectivityManager
import android.system.Os
import dev.androix.app.MainActivity
import dev.androix.app.WorkspaceDevices
import dev.androix.app.RootIdentity
import dev.androix.app.ShellRunner
import kotlinx.coroutines.*
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.FileVisitResult
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class DebianService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)
    private var job: Job? = null
    private var latestStartId = 0
    private var wake: PowerManager.WakeLock? = null
    private lateinit var directory: File
    private lateinit var control: File
    private var proot = false
    private var container = false
    private var audio: AudioBridge? = null
    private var media: MediaBridge? = null
    private var pidNamespace = true
    private var removing = false
    private var wayland = false
    private var stopWithDesktopTask = false
    private var monitorRefresh = false

    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        directory = RuntimeStore.directory(this)
        proot = RuntimeStore.mode(this) == "PROOT"
        container = RuntimeStore.mode(this) == "DROIDSPACES"
        control = File(directory, "control").apply { mkdirs() }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("debian", "Debian sessions", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Stop and duplicate launch intents also advance Android's start ID.
        // stopSelf with the original launch ID would leave the service alive.
        latestStartId = startId
        val action = intent?.action ?: return START_NOT_STICKY
        if (action == STOP) { requestStop(); if (job == null) stopSelf(startId); return START_NOT_STICKY }
        if (job != null) return START_NOT_STICKY
        wayland = action in listOf(INSTALL13, START13, PASSWORD13, REMOVE13)
        if (!wayland && action !in listOf(INSTALL, START, SHELL, VM, ACCOUNT, MEDIA, GPU, ARM32, DRIVER_IMPORT, DRIVER_RESTORE, REMOVE)) { stopSelf(); return START_NOT_STICKY }
        proot = RuntimeStore.mode(this) == "PROOT"
        container = RuntimeStore.mode(this) == "DROIDSPACES"
        if (wayland && proot) { stopSelf(); return START_NOT_STICKY }
        removing = action == REMOVE || action == REMOVE13
        if (removing && (intent.getStringExtra("confirmedMode") != RuntimeStore.mode(this) ||
                RuntimeStore.state.value.busy)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (action == VM) { proot = false; container = false; directory = File(noBackupFilesDir, "debian"); control = File(directory, "control").apply { mkdirs() } }
        if (action != VM) {
            directory = if (wayland) Anland.directory(this) else RuntimeStore.directory(this)
            control = File(directory, "control").apply { mkdirs() }
        }
        val password = intent.getStringExtra("password").orEmpty()
        val username = intent.getStringExtra("username").orEmpty()
        intent.removeExtra("password")
        val requestedResolution = intent.getStringExtra("resolution").orEmpty().takeIf {
            DesktopResolution.valid(it)
        } ?: "1280x720"
        val resolution = if (requestedResolution == "native" || requestedResolution == "balanced") {
            val metrics = android.util.DisplayMetrics()
            getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
            val size = DesktopResolution.landscape(metrics.widthPixels, metrics.heightPixels, requestedResolution == "balanced")
            "${size.width}x${size.height}"
        } else requestedResolution
        cancelled.set(false)
        stopWithDesktopTask = action == START13 || action == START || action == SHELL || action == VM
        if (!removing) File(control, "stop").delete()
        RuntimeStore.refresh(this)
        val stage = when {
            removing -> "Deleting installation…"
            proot -> "Starting PRoot"
            else -> "Requesting root access"
        }
        RuntimeStore.change { it.copy(busy = true, removing = removing, error = null, log = "", anlandSocket = null,
            waylandSession = wayland, nativeDisplay = action != VM && !wayland, stage = stage, progress = null) }
        RuntimeStore.change { it.copy(sessionResolution = resolution) }
        val notification = notification(when (action) {
            INSTALL, INSTALL13 -> "Installing Debian + GNOME"
            START13 -> "Debian 13 · Anland"
            REMOVE -> stage
            SHELL -> "Debian shell"
            else -> "Debian workspace"
        })
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, notification,
            if (action == INSTALL || action == INSTALL13) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(7, notification)
        if (action in listOf(INSTALL, INSTALL13, MEDIA, GPU, ARM32, ACCOUNT, REMOVE, REMOVE13)) wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidDesk:Debian").apply { acquire(6 * 60 * 60 * 1000L) }
        job = scope.launch {
            try {
                if (removing) {
                    deleteInstallation()
                    RuntimeStore.change { RuntimeState(busy = true, removing = true, stage = "Installation deleted") }
                    return@launch
                }
                if (!proot) {
                    val identity = ShellRunner.run("id -u", filesDir, root = true)
                    check(RootIdentity.granted(identity)) { "Root was not granted. Allow DroidDesk in your root manager, or choose PRoot in Settings. ${identity.output.take(300)}" }
                    val probe = ShellRunner.run("/system/bin/unshare -m -p -f /system/bin/true", filesDir, true)
                    pidNamespace = probe.exitCode == 0 && !probe.timedOut
                    if (!pidNamespace) {
                        val mounts = ShellRunner.run("/system/bin/unshare -m /system/bin/true", filesDir, true)
                        check(mounts.exitCode == 0 && !mounts.timedOut) { "Kernel cannot create a private mount namespace. Use PRoot. ${mounts.output}" }
                        RuntimeStore.log("PID namespaces unavailable; using a private mount namespace with scoped process cleanup.")
                    }
                }
                prepareControl(resolution)
                if (wayland) {
                    if (action != START13) {
                        if (action == INSTALL13) {
                            val tools = ShellRunner.run("test -x /data/local/Droidspaces/bin/busybox || test -x " +
                                shellQuote(File(noBackupFilesDir, "debian/rootfs/usr/bin/xz").path), filesDir, true)
                            check(tools.exitCode == 0) { "Install Droidspaces or rooted Debian 12 first for the XZ extraction tools." }
                        }
                        Anland.configure(this@DebianService, action == INSTALL13, username, password, cancelled::get)
                    } else {
                        check(File(directory, "installed").isFile) { "Install Debian 13 in Settings first." }
                        Anland.problem(this@DebianService, container)?.let { error(it) }
                        if (container) {
                            prepareDroidspaces()
                            check(File(control, "graphics").readText() == "auto") { "Enable GPU passthrough in Droidspaces options." }
                        }
                        File(control, "waiting-for-anland").writeText("1")
                        RuntimeStore.change { it.copy(stage = "Starting Anland") }
                        val request = getSharedPreferences("androix", MODE_PRIVATE).getInt("waylandHz", 0)
                        File(control, "release-refresh").delete()
                        monitorRefresh = request in 60..240
                        checkRefreshBudget()
                        val helper = if (monitorRefresh) {
                            RuntimeStore.log("Anland requested $request Hz. Check the current rate in GNOME Displays.")
                            val args = listOf("/system/bin/sh", File(control, "anland-rate.sh").path, control.path, request.toString())
                            ProcessBuilder("su", "-c", "exec " + args.joinToString(" ", transform = ::shellQuote)).start()
                        } else null
                        try {
                            runGuest("desktop")
                        } finally {
                            monitorRefresh = false
                            signalStop()
                            helper?.waitFor(4, TimeUnit.SECONDS)
                        }
                    }
                    return@launch
                }
                if (action == START || action == SHELL) {
                    for (name in listOf("terminal.in", "terminal.out")) {
                        val pipe = File(control, name)
                        pipe.delete()
                        Os.mkfifo(pipe.path, 438)
                        Os.chmod(pipe.path, 438)
                    }
                }
                if (action == INSTALL) install() else if (action == ACCOUNT) {
                    check(AccountInput.validUsername(username) && AccountInput.validPassword(password)) { "Enter a valid username and a password of 8–128 characters." }
                    check(File(directory, "installed").isFile) { "Install Debian first." }
                    upgradeApps()
                    RuntimeStore.change { it.copy(stage = "Setting up your Debian account") }
                    runGuest("account", "$username\n$password\n".toByteArray())
                    RuntimeStore.refresh(this@DebianService)
                    RuntimeStore.change { it.copy(stage = "Debian account ready") }
                } else if (action == GPU) {
                    check(File(directory, "installed").isFile) { "Install Debian first." }
                    RuntimeStore.change { it.copy(stage = "Installing Adreno driver") }
                    runGuest("gpu")
                    RuntimeStore.refresh(this@DebianService)
                    RuntimeStore.change { it.copy(stage = "Adreno driver installed") }
                } else if (action == DRIVER_IMPORT || action == DRIVER_RESTORE) {
                    val rootfs = File(directory, "rootfs")
                    check(File(directory, "installed").isFile) { "Install Debian first." }
                    if (action == DRIVER_IMPORT) {
                        val imported = File(directory, "driver-import")
                        val library = File(imported, "library.so")
                        GpuDriverPackage.validate(library.readBytes())
                        check(GpuDriverPackage.hash(library) == File(imported, "sha256").readText()) { "Imported driver changed; import it again" }
                        for ((source, target) in listOf("library.so" to "driver-library.so", "sha256" to "driver-sha256", "description" to "driver-description", "original.package" to "driver-package"))
                            File(imported, source).copyTo(File(control, target), overwrite = true)
                        if (!File(rootfs, "opt/androix-gpu/graphics-v2").isFile) runGuest("gpu")
                    }
                    File(control, "driver-operation").writeText(if (action == DRIVER_RESTORE) "restore" else "install")
                    RuntimeStore.change { it.copy(stage = "Updating GPU driver") }
                    runGuest("driver-import")
                    RuntimeStore.refresh(this@DebianService)
                } else if (action == SHELL) {
                    check(RuntimeStore.state.value.username != null) { "Finish Debian account setup first." }
                    RuntimeStore.change { it.copy(stage = "Starting Debian shell") }
                    runGuest("shell")
                } else if (action == MEDIA) {
                    check(File(directory, "installed").isFile) { "Install Debian first." }
                    prepareMedia(manual = true)
                } else if (action == ARM32) {
                    check(File(directory, "installed").isFile) { "Install Debian first." }
                    RuntimeStore.change { it.copy(stage = "Preparing ARM32 compatibility") }
                    runGuest("arm32")
                    RuntimeStore.change { it.copy(stage = "ARM32 compatibility ready") }
                } else if (action == VM) {
                    check(password.length == 8 && password.all { it.code in 33..126 }) { "Enter an eight-character VM viewer password" }
                    check(File(directory, "installed").exists()) { "Install the rooted Debian workspace first; it provides QEMU's host tools." }
                    check(File(directory, "vm/guest.qcow2").exists()) { "Import a bootable QCOW2 image in Settings first." }
                    File(control, "password").apply { writeText(password); Os.chmod(path, 384) }
                    runGuest("vm")
                } else desktop()
            } catch (e: Exception) {
                val message = if (cancelled.get()) {
                    if (action == INSTALL || action == INSTALL13) "Installation stopped." else "Operation stopped."
                } else e.message ?: "Operation failed"
                RuntimeStore.log(message)
                RuntimeStore.change { it.copy(stage = if (cancelled.get()) "Stopped" else "Needs attention", error = if (cancelled.get()) null else message) }
            } finally {
                // A full filesystem or a dead display binder must never strand
                // the service in "Stopping" or keep its wake lock held.
                cleanupStep("Media") { media?.close() }
                media = null
                cleanupStep("Audio") { withContext(NonCancellable) { audio?.stop() } }
                audio = null
                cleanupStep("Display") { X11Runtime.stop(this@DebianService) }
                if (!removing) {
                    cleanupStep("Credentials") { File(control, "password").delete() }
                    cleanupStep("Display cookie") { File(control, "xauthority").delete() }
                    cleanupStep("Session log") { File(directory, "last.log").writeText(RuntimeStore.state.value.log) }
                }
                if (removing || action == INSTALL || wayland) cleanupStep("Workspace") { RuntimeStore.refresh(this@DebianService) }
                // Publish idle on the service thread after cleanup. A new action
                // must not observe idle while the previous job still rejects it.
                withContext(NonCancellable + Dispatchers.Main) {
                    releaseWakeLock()
                    job = null
                    cleanupStep("Notification") { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf(latestStartId)
                    RuntimeStore.change { it.finished() }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun deleteInstallation() {
        val name = if (wayland) "debian13" else if (proot) "debian-proot" else "debian"
        check(directory == File(noBackupFilesDir, name) && directory.absoluteFile == directory.canonicalFile &&
            RuntimeStore.hasInstallation(directory)) { "Check the selected installation and retry." }
        val args = listOf("/system/bin/sh", "-s", "--", directory.path, name)
        val command = if (proot) args + File(applicationInfo.nativeLibraryDir, "libproot.so").path
            else listOf("su", "-c", args.joinToString(" ") { shellQuote(it) })
        val script = assets.open("runtime/delete-installation.sh").bufferedReader().use { it.readText() }
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(script.replace("\r\n", "\n")) }
        val output = process.inputStream.bufferedReader().useLines { lines ->
            lines.fold("") { tail, line -> (tail + line + "\n").takeLast(500) }
        }
        check(process.waitFor() == 0 && !RuntimeStore.hasInstallation(directory)) {
            output.trim().ifEmpty { "Deletion incomplete. Check permissions and retry." }
        }
        if (wayland) return
        if (proot) ProotSession.clearRun(cacheDir) else KeyringVault.entries.forEach { it.forget(this) }
    }

    private suspend fun prepareControl(resolution: String) {
        Os.chmod(control.path, 493)
        if (wayland) {
            for (asset in listOf("taro-vaapi.so", "vp9-altref.webm")) {
                val file = File(control, asset)
                assets.open("runtime/$asset").use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                Os.chmod(file.path, 420)
            }
        }
        if (wayland) for (name in listOf("anland-install.sh", "anland.sh", "anland-setup.sh", "anland-video.sh", "anland-user.sh", "anland-scale.py", "grid48.js", "anland-rate.sh")) {
            val script = assets.open("runtime/$name").bufferedReader().use { it.readText() }
            File(control, name).writeText(script.replace("\r\n", "\n"))
            Os.chmod(File(control, name).path, 493)
        }
        for (name in listOf("namespace.sh", "network.sh", "devices.sh", "performance.py", "package-agent.py", "software.py", "launchers.py", "window_fit.py", "electron.py", "workspace.sh", "preferences.sh", "configure.sh", "apps.sh", "media.sh", "steam-client.sh", "steam-install.py", "proton.py", "shell.sh", "terminal.py", "app-grid.js", "account.sh", "gpu.sh", "driver-import.sh", "hardware.py", "arm32.sh", "graphics.sh", "audio.sh", "video.py", "va_android.c", "video-acceleration.sh", "container.sh", "container-watchdog.sh", "droidspaces.sh", "desktop.sh", "user-desktop.sh", "gnome-session.sh", "gnome-ready.sh", "unlock-keyring.py", "keyboard-grab.py", "proot-session.sh", "vm.sh")) {
            // Android's shell does not accept CRLF from Windows checkouts.
            val script = assets.open("runtime/$name").bufferedReader().use { it.readText() }
            File(control, name).writeText(script.replace("\r\n", "\n"))
            Os.chmod(File(control, name).path, 493)
        }
        val extras = getSharedPreferences("androix", MODE_PRIVATE).getStringSet("setupExtras", emptySet()).orEmpty()
        File(control, "extras").writeText(extras.filter { it in setOf("office", "gimp", "gedit") }.joinToString("\n", postfix = "\n"))
        Os.chmod(File(control, "extras").path, 420)
        File(control, "resolution").writeText(resolution)
        Os.chmod(File(control, "resolution").path, 420)
        val prefs = getSharedPreferences("androix", MODE_PRIVATE)
        val gpu = !container || prefs.getBoolean("containerGpu", true)
        File(control, "graphics").writeText(if (gpu) "auto" else "software")
        if (container) {
            File(control, "container-files").apply {
                writeText(if (prefs.getBoolean("containerFiles", false)) "on" else "off")
                Os.chmod(path, 420)
            }
        }
        Os.chmod(File(control, "graphics").path, 420) // Read by Debian uid 1000, not Android's app UID.
        File(control, "x11-socket-dir").writeText(X11Runtime.socketDirectory(this).path)
        File(control, "audio").writeText(if (getSharedPreferences("androix", MODE_PRIVATE).getBoolean("audio", true)) "on" else "off")
        Os.chmod(File(control, "audio").path, 420)
        File(control, "keyboard").writeText(getSharedPreferences("androix", MODE_PRIVATE).getBoolean("debianKeyboard", false).toString())
        Os.chmod(File(control, "keyboard").path, 420)
        File(control, "unlock-keyring").delete()
        control.listFiles()?.filter { it.name.startsWith("key-focus-") }?.forEach { it.delete() }
        val steam = getSharedPreferences("androix", MODE_PRIVATE).getBoolean("steamArm64", false)
        File(control, "steam-option").apply { writeText(if (steam) "on" else "off"); Os.chmod(path, 420) }
        HardwareInventory.write(this, control, !proot)
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val dns = connectivity.getLinkProperties(connectivity.activeNetwork)?.dnsServers.orEmpty()
            .filter { !it.isLoopbackAddress && !it.isAnyLocalAddress }.mapNotNull { it.hostAddress }.distinct().take(3)
            .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        File(control, "resolv.conf").writeText(dns.joinToString("\n", postfix = "\noptions timeout:2 attempts:2\n") { "nameserver $it" })
        Os.chmod(File(control, "resolv.conf").path, 420)
        heartbeat()
    }

    // Release our minimum once per session. Reclaiming it every time the
    // phone cools could trigger repeated Anland monitor rebuilds.
    private fun checkRefreshBudget() {
        if (!monitorRefresh || Build.VERSION.SDK_INT < 29) return
        val status = runCatching { getSystemService(PowerManager::class.java).currentThermalStatus }
            .getOrNull() ?: return
        if (status >= PowerManager.THERMAL_STATUS_SEVERE) {
            File(control, "release-refresh").createNewFile()
            monitorRefresh = false
            RuntimeStore.log("Phone is hot. Anland will follow Android’s refresh rate until the next session.")
        }
    }

    private fun heartbeat() {
        checkRefreshBudget()
        if (!proot) WorkspaceDevices.sync(this, control, container)
        val awake = File(control, "awake")
        if (RuntimeStore.visible && getSharedPreferences("androix", MODE_PRIVATE).getBoolean("keepAwake", false)) {
            if (!awake.exists()) awake.createNewFile()
        } else if (awake.exists()) awake.delete()
        val temporary = File(control, "heartbeat.new")
        temporary.writeText((System.currentTimeMillis() / 1000).toString())
        Os.rename(temporary.path, File(control, "heartbeat").path)
    }

    private suspend fun install() {
        check(!File(directory, "installed").exists()) { "Debian is already installed. Start the desktop instead." }
        check(StatFs(directory.path).availableBytes >= 8L * 1024 * 1024 * 1024) { "Free at least 8 GiB in internal storage before installing GNOME." }
        val image = when {
            "arm64-v8a" in Build.SUPPORTED_ABIS -> DebianDownload.arm64
            "x86_64" in Build.SUPPORTED_ABIS -> DebianDownload.amd64
            else -> error("This installer currently supports 64-bit ARM and x86 phones/emulators.")
        }
        val rootfs = File(directory, "rootfs")
        // Once extraction succeeds, retain the rootfs for dpkg recovery after interruption.
        if (!File(directory, "extracted").exists()) {
            val archive = File(directory, "debian.tar.gz.part")
            RuntimeStore.change { it.copy(stage = "Downloading Debian ${image.arch}", progress = 0f) }
            RuntimeStore.log("Source: Docker Official Image library/debian:bookworm-slim; pinned SHA-256 ${image.sha256}")
            if (!DebianDownload.verified(image, archive)) DebianDownload.fetch(image, archive, cancelled::get) { percent -> RuntimeStore.change { it.copy(progress = percent) } }
            else RuntimeStore.log("Reusing the checksum-verified download.")
            RuntimeStore.log("SHA-256 verified. Extracting Debian userspace.")
            RuntimeStore.change { it.copy(stage = "Extracting Debian", progress = null) }
            val staging = File(directory, "extracting")
            // This staging path is never mounted. Walk without FOLLOW_LINKS so guest symlinks stay untouched.
            if (staging.exists()) Files.walkFileTree(staging.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
                override fun postVisitDirectory(dir: Path, error: java.io.IOException?): FileVisitResult {
                    if (error != null) throw error
                    Files.delete(dir); return FileVisitResult.CONTINUE
                }
            })
            RootfsExtractor.extract(archive, staging, cancelled::get) { entries ->
                RuntimeStore.change { it.copy(stage = "Extracting Debian · $entries files") }
            }
            check(!rootfs.exists()) { "Existing filesystem lacks its extraction marker; preserve it and inspect the installation logs." }
            check(staging.renameTo(rootfs)) { "Could not commit extracted filesystem" }
            File(directory, "extracted").writeText(image.sha256)
            archive.delete()
        } else RuntimeStore.log("Reusing verified base filesystem; recovering interrupted package installation.")
        RuntimeStore.change { it.copy(stage = "Installing GNOME packages", progress = null) }
        RuntimeStore.log("Debian will download signed packages. This may take a while; you can leave DroidDesk open or use another app.")
        runGuest("configure")
        prepareGraphics()
        check(!cancelled.get()) { "Stopped" }
        File(directory, "installed").writeText("Debian 12 bookworm + GNOME\n${image.arch}\n")
        RuntimeStore.refresh(this)
        RuntimeStore.change { it.copy(stage = "Create your Debian account") }
    }

    private fun upgradeApps() {
        val rootfs = File(directory, "rootfs")
        if (!File(rootfs, "usr/share/androix/desktop-apps-v4").exists()) {
            RuntimeStore.change { it.copy(stage = "Adding Software, Firefox and package installer") }
            runGuest("apps")
        }
    }
    private fun prepareMedia(manual: Boolean = false) {
        val marker = File(directory, "rootfs/usr/share/androix/media-v3")
        val retry = File(directory, "media-retry")
        if (!manual && (marker.isFile || (retry.isFile && System.currentTimeMillis() - retry.lastModified() in 0L..86_400_000L))) return
        RuntimeStore.change { it.copy(stage = "Adding codecs and desktop libraries") }
        try {
            runGuest("media")
            retry.delete()
            RuntimeStore.change { it.copy(stage = "Media libraries ready") }
        } catch (failure: IllegalStateException) {
            if (cancelled.get() || manual) throw failure
            retry.writeText("retry")
            RuntimeStore.log("Media setup could not finish. Retry in Settings → Media & game libraries.")
        }
    }
    private fun prepareGraphics() {
        val rootfs = File(directory, "rootfs")
        val retry = File(directory, "graphics-retry")
        if ("arm64-v8a" in Build.SUPPORTED_ABIS && File("/dev/kgsl-3d0").exists() &&
            !File(rootfs, "opt/androix-gpu/graphics-v2").isFile) {
            // A temporary download failure must not block every offline launch.
            if (retry.isFile && System.currentTimeMillis() - retry.lastModified() in 0L..86_400_000L) {
                RuntimeStore.log("Driver setup deferred. Retry in Settings → GPU drivers → Recommended.")
                return
            }
            RuntimeStore.change { it.copy(stage = "Updating Debian graphics compatibility") }
            try {
                runGuest("gpu")
                retry.delete()
                RuntimeStore.refresh(this)
            } catch (failure: IllegalStateException) {
                if (cancelled.get()) throw failure
                retry.writeText("retry")
                RuntimeStore.log("GPU setup failed. Trying available rendering. Retry in Settings → GPU drivers → Recommended.")
            }
        }
    }

    private suspend fun prepareDroidspaces() {
        val support = DroidspacesRuntime.probe(this)
        val prefs = getSharedPreferences("androix", MODE_PRIVATE)
        support.writeLimits(control, prefs.getInt("containerMemory", 0), prefs.getInt("containerCpu", 0))
        RuntimeStore.log(support.detail)
    }

    private suspend fun desktop() {
        check(File(directory, "installed").exists()) { "Install Debian first." }
        val rootfs = File(directory, "rootfs")
        upgradeApps()
        if (!container || File(control, "graphics").readText() == "auto") prepareGraphics()
        prepareMedia()
        if (container) {
            prepareDroidspaces()
            if (!File(rootfs, "usr/share/androix/container-v1").isFile) {
                RuntimeStore.change { it.copy(stage = "Preparing container login services") }
                runGuest("container")
            }
        }
        check(!cancelled.get()) { "Stopped" }
        if (!proot) {
            val sockets = X11Runtime.socketDirectory(this)
            // Older container starts let systemd-tmpfiles take ownership of
            // the shared socket directory. Repair only this app-owned path.
            val temporary = sockets.parentFile!!
            val base = temporary.parentFile!!
            val paths = listOf(base, temporary, sockets).joinToString(" ") { shellQuote(it.path) }
            val repair = ShellRunner.run("mkdir -p ${shellQuote(sockets.path)} && chown ${Process.myUid()}:${Process.myUid()} $paths && chmod 700 ${shellQuote(base.path)} && chmod 755 ${shellQuote(temporary.path)} && chmod 777 ${shellQuote(sockets.path)}", filesDir, true)
            check(repair.exitCode == 0 && !repair.timedOut) { "Could not prepare the private display socket: ${repair.output}" }
        }
        X11Runtime.start(this, rootfs, control, cancelled::get)
        if (File(control, "audio").readText() == "on") {
            val pipe = File(control, "audio.pipe")
            if (pipe.exists() && !pipe.delete()) {
                check(!proot) { "Could not replace the previous audio pipe" }
                val removal = ShellRunner.run("rm -f -- ${shellQuote(pipe.path)}", filesDir, true)
                check(removal.exitCode == 0) { "Could not replace the previous audio pipe" }
            }
            Os.mkfifo(pipe.path, 438)
            Os.chmod(pipe.path, 438)
            audio = AudioBridge(this, control).also { it.start(scope) }
        }
        runCatching {
            media = MediaBridge(this, control, rooted = !proot)
            media!!.start()
        }.onFailure { RuntimeStore.log("Android media bridge unavailable · " + it.javaClass.simpleName) }
        RuntimeStore.change { it.copy(stage = "Starting GNOME", desktop = false) }
        val secret = if (proot) null else runCatching { KeyringVault.forMode(container).read(this) }
            .onFailure { RuntimeStore.log("Keyring password unavailable. Unlock the phone or update Settings.") }.getOrNull()
        try { runGuest("desktop", secret) } finally { secret?.fill(0) }
        RuntimeStore.change { it.copy(stage = "Desktop stopped") }
    }

    private fun runGuest(action: String, input: ByteArray? = null) {
        check(!cancelled.get()) { "Stopped" }
        // A completed package-upgrade stage leaves its supervisor stop marker.
        // Clear it before starting the next stage, preserving explicit cancellation.
        File(control, "stop").delete()
        if (cancelled.get()) { signalStop(); error("Stopped") }
        val arguments = if (container && action == "desktop") listOf("/system/bin/unshare", "-m", "/system/bin/sh",
            File(control, "droidspaces.sh").path, File(directory, "rootfs").path, control.path, "androix-${Process.myUid()}" + if (wayland) "-wayland" else "")
        else listOf("/system/bin/unshare", "-m") + (if (pidNamespace) listOf("-p", "-f") else emptyList()) +
            listOf("/system/bin/sh", File(control, "namespace.sh").path, File(directory, "rootfs").path, control.path, if (wayland) "anland" else action, if (pidNamespace) "pid" else "mount")
        val process = if (proot) ProotRuntime.builder(this, File(directory, "rootfs"), control, action).start()
            else ProcessBuilder("su", "-c", "exec " + arguments.joinToString(" ", transform = ::shellQuote)).redirectErrorStream(true).start()
        val completed = AtomicBoolean(false)
        val reader = Executors.newSingleThreadExecutor()
        val result = reader.submit {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (line.endsWith("ANDROIX_POINTER=mouse") || line.endsWith("ANDROIX_POINTER=default")) {
                        RuntimeStore.change { it.copy(steamFocus = line.endsWith("=mouse")) }
                        return@forEach
                    }
                    RuntimeStore.log(line)
                    if (wayland && line.startsWith("ANDROIX_ANLAND_SOCKET=") && !cancelled.get()) {
                        val path = line.substringAfter('=')
                        if (Anland.validSocket(path, container)) {
                            completed.set(true)
                            RuntimeStore.change { it.copy(desktop = true, anlandSocket = path, stage = "Open Anland to connect") }
                        }
                    }
                    if (line in listOf("ANDROIX_INSTALL_COMPLETE", "ANDROIX_APPS_COMPLETE", "ANDROIX_ACCOUNT_COMPLETE", "ANDROIX_MEDIA_COMPLETE", "ANDROIX_GPU_COMPLETE", "ANDROIX_DRIVER_COMPLETE", "ANDROIX_ARM32_COMPLETE", "ANDROIX_CONTAINER_COMPLETE")) completed.set(true)
                    if (line.startsWith("ANDROIX_RENDERER=")) RuntimeStore.change { it.copy(renderer = line.substringAfter('=').take(180)) }
                    if (line == "ANDROIX_SHELL_READY" && !cancelled.get()) {
                        if (action == "shell") completed.set(true)
                        RuntimeStore.change { it.copy(shellReady = true, stage = if (action == "shell") "Debian shell is running" else it.stage) }
                    }
                    if (line == "ANDROIX_STEAM_DOWNLOAD") RuntimeStore.change { it.copy(steamStatus = "Downloading from Valve") }
                    if (line == "ANDROIX_STEAM_READY") RuntimeStore.change { it.copy(steamStatus = "Ready in Applications") }
                    if (line == "ANDROIX_STEAM_FAILED") RuntimeStore.change { it.copy(steamStatus = "Install failed · see session logs") }
                    if (!wayland && line == "ANDROIX_DESKTOP_READY" && !cancelled.get()) {
                        completed.set(true)
                        RuntimeStore.change { it.copy(desktop = true, stage = if (action == "vm") "KVM virtual machine is running" else "GNOME desktop is running") }
                    }
                }
            }
        }
        val start = SystemClock.elapsedRealtime()
        var stopRequested = 0L
        try {
            // A failed write to a guest that exited during startup must take
            // the same cleanup path as any other failed launch.
            try { process.outputStream.use { if (input != null) it.write(input) } }
            finally { input?.fill(0) }
            while (!process.waitFor(1000, TimeUnit.MILLISECONDS)) {
                heartbeat()
                val elapsed = SystemClock.elapsedRealtime() - start
                if (cancelled.get() || (action in listOf("configure", "apps", "media", "gpu", "driver-import", "arm32", "container") && elapsed > 5 * 60 * 60 * 1000L) ||
                    (action == "account" && elapsed > (if (File(control, "steam-option").readText() == "on") 3600000L else 90000L)) ||
                    (action == "shell" && !completed.get() && elapsed > 45000) ||
                    (action == "desktop" && !completed.get() && elapsed > (if (container) 240000 else 120000)) ||
                    (action == "vm" && !completed.get() && elapsed > 1800000)) {
                    signalStop()
                    if (stopRequested == 0L) stopRequested = SystemClock.elapsedRealtime()
                    if (SystemClock.elapsedRealtime() - stopRequested > (if (container) 30000 else 15000)) break
                }
            }
            runCatching { result.get(3, TimeUnit.SECONDS) }
            check(!cancelled.get()) { "Stopped" }
            if (proot && Build.VERSION.SDK_INT >= 31 && !process.isAlive && process.exitValue() == 137) {
                getSharedPreferences("androix", MODE_PRIVATE).edit().remove("prootProcessTipSeen").apply()
                error("PRoot was stopped (exit 137). Android process limits or low memory can cause this. See Settings → PRoot process limits.")
            }
            check(!process.isAlive && process.exitValue() == 0 && completed.get()) {
                "Debian session failed. Check the live log for root, namespace, SELinux, package or GNOME errors. Android security policy was not changed."
            }
        } finally {
            signalStop()
            cleanupStep("Guest process") {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            }
            runCatching { process.inputStream.close() }
            result.cancel(true); reader.shutdownNow()
        }
    }

    private fun signalStop() = cleanupStep("Stop signal") {
        // All supervisors watch for existence. No contents are needed and a
        // repeated Stop must not truncate or follow an existing file.
        File(control, "stop").createNewFile()
    }

    private fun releaseWakeLock() {
        val lock = wake ?: return
        wake = null
        cleanupStep("Wake lock") { if (lock.isHeld) lock.release() }
    }

    private fun requestStop() {
        if (removing || job == null) return
        cancelled.set(true)
        if (RuntimeStore.state.value.busy) RuntimeStore.change { it.stopping() }
        signalStop()
    }
    // Opening Anland or pressing Home only backgrounds the activity. Swiping
    // DroidDesk out of Recents ends a session, never a package installation.
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (stopWithDesktopTask && job?.isActive == true) requestStop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() { requestStop(); scope.cancel(); releaseWakeLock(); super.onDestroy() }
    override fun onTimeout(startId: Int, fgsType: Int) { requestStop(); stopSelf() }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, DebianService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val exitFullscreen = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).setAction(MainActivity.EXIT_FULLSCREEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "debian").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("DroidDesk").setContentText(text).setContentIntent(open).setOngoing(true)
            .apply {
                if (!removing) {
                    addAction(Notification.Action.Builder(null, "Exit fullscreen", exitFullscreen).build())
                    addAction(Notification.Action.Builder(null, "Stop", stop).build())
                }
            }.build()
    }
    companion object {
        const val INSTALL = "dev.androix.INSTALL"
        const val INSTALL13 = "dev.androix.INSTALL13"
        const val START13 = "dev.androix.START13"
        const val PASSWORD13 = "dev.androix.PASSWORD13"
        const val REMOVE13 = "dev.androix.REMOVE13"
        const val REMOVE = "dev.androix.REMOVE"
        const val START = "dev.androix.START"
        const val SHELL = "dev.androix.SHELL"
        const val STOP = "dev.androix.STOP"
        const val VM = "dev.androix.VM"
        const val ACCOUNT = "dev.androix.ACCOUNT"
        const val GPU = "dev.androix.GPU"
        const val MEDIA = "dev.androix.MEDIA"
        const val ARM32 = "dev.androix.ARM32"
        const val DRIVER_IMPORT = "dev.androix.DRIVER_IMPORT"
        const val DRIVER_RESTORE = "dev.androix.DRIVER_RESTORE"
        fun launch(context: Context, action: String, password: String = "", resolution: String = "1280x720", username: String = "") {
            val intent = Intent(context, DebianService::class.java).setAction(action)
                .putExtra("password", password).putExtra("resolution", resolution).putExtra("username", username)
            if (action == REMOVE13) intent.putExtra("confirmedMode", RuntimeStore.mode(context))
            if (action == STOP) context.startService(intent) else context.startForegroundService(intent)
        }
        fun shellQuote(value: String) = "'" + value.replace("'", "'\\''") + "'"
    }
}
