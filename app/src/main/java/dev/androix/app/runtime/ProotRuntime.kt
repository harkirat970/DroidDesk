package dev.androix.app.runtime

import android.content.Context
import java.io.File

object ProotRuntime {
    fun builder(context: Context, rootfs: File, control: File, action: String): ProcessBuilder {
        val native = File(context.applicationInfo.nativeLibraryDir)
        val binary = File(native, "libproot.so")
        val loader = File(native, "libproot-loader.so")
        check(binary.isFile && loader.isFile) { "PRoot binaries are missing for this architecture. Rebuild the APK with native libraries." }
        File(rootfs, "tmp").mkdirs(); File(rootfs, "run/androix").mkdirs()
        val displayBind = if (action == "desktop") {
            File(rootfs, "tmp/.X11-unix").mkdirs()
            val run = ProotSession.prepareRun(context.cacheDir)
            val bus = ProotSession.prepareBus(rootfs, run)
            listOf("-b", "${run.path}:/run", "-b", "${bus.path}:/usr/share/dbus-1/system.conf",
                "-b", "${X11Runtime.socketDirectory(context).path}:/tmp/.X11-unix")
        } else emptyList()
        return ProcessBuilder(listOf(binary.path, "--kill-on-exit", "--link2symlink", "-0", "-r", rootfs.path,
            "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "/proc/self/fd:/dev/fd",
            "-b", "${File(rootfs, "tmp").path}:/dev/shm") + displayBind + listOf(
            "-b", "${control.path}:/run/androix",
            "-w", "/root", "/usr/bin/env", "-i", "HOME=/root", "USER=root", "LOGNAME=root",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "LANG=C.UTF-8", "TERM=dumb", "ANDROIX_PROOT=1",
            "/bin/bash", "/run/androix/proot-session.sh", action)).apply {
                environment().remove("LD_PRELOAD"); environment().remove("LD_LIBRARY_PATH")
                environment()["PROOT_LOADER"] = loader.path
                environment()["PROOT_TMP_DIR"] = File(context.cacheDir, "proot-tmp").apply { mkdirs() }.path
                redirectErrorStream(true)
            }
    }
}
