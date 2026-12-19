#!/system/bin/sh
# Executed ONLY via toybox unshare: private mounts, plus private PIDs where supported.
set -eu
umask 022
ROOT=$1
CONTROL=$2
ACTION=$3
[ "$(id -u)" = 0 ] || { echo 'Root authorization is required.'; exit 70; }
MODE=${4:-pid}
if [ "$MODE" = pid ]; then
    [ "$$" = 1 ] || { echo 'PID namespace unavailable; refusing to mount.'; exit 71; }
elif [ "$MODE" != mount ]; then exit 71; fi
case "$ACTION" in configure|apps|media|account|gpu|driver-import|arm32|container|desktop|shell|vm|anland) ;; *) exit 72;; esac
if [ "$ACTION" = vm ]; then
    [ -c /dev/kvm ] || { echo 'KVM is unavailable on this kernel. Use Chroot or PRoot.'; exit 73; }
fi
# Pin Android's implementation rather than a root manager's PATH override.
mount() { /system/bin/toybox mount "$@"; }
# An explicit type skips Toybox's filesystem/loop autodetection. The kernel
# ignores source and type for this propagation-only operation.
# No mount or unmount event may propagate back into Android.
echo 'Preparing private mount propagation.'
mount -t tmpfs -o rslave none /
cleanup() {
    if [ "$MODE" = mount ]; then
        # Only terminate processes in this newly created mount namespace.
        # Never use kill -1 without a private PID namespace.
        for SIGNAL in TERM KILL; do
            for ENTRY in /proc/[0-9]*; do
                PID=${ENTRY##*/}
                [ "$PID" != "$$" ] || continue
                # Builtin inode comparison avoids spawning readlink per process.
                if [ "$ENTRY/ns/mnt" -ef "/proc/$$/ns/mnt" ]; then
                    kill -"$SIGNAL" "$PID" 2>/dev/null || true
                fi
            done
            [ "$SIGNAL" = KILL ] || sleep 1
        done
    fi
}
trap cleanup EXIT
echo "Private namespace session established ($MODE)."
if [ "$ACTION" = configure ] && [ ! -f "$ROOT/.androix-owned" ]; then
    chown -Rh 0:0 "$ROOT"
    touch "$ROOT/.androix-owned"
fi
# Repair workspaces extracted by older builds under Android's 0077 umask.
# Only Debian's root changes; Android's app-private parents remain private.
chmod 755 "$ROOT"
# Only this new bind mount receives suid; /data and all Android mounts retain
# their flags. Required for Debian sudo, passwd, pkexec and D-Bus activation.
mount -o bind "$ROOT" "$ROOT"
# Some root managers filter /proc/mounts for app-originated processes. Toybox's
# remount lookup then misses this bind. Call mount(2) on the chroot's / directly;
# MS_BIND|MS_REMOUNT updates only that mount, never the backing filesystem.
if [ -x "$ROOT/usr/bin/python3" ]; then
    chroot "$ROOT" /usr/bin/python3 -c '
import ctypes, os
libc = ctypes.CDLL(None, use_errno=True)
libc.mount.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char_p, ctypes.c_ulong, ctypes.c_void_p]
if libc.mount(None, b"/", None, 4096 | 32 | 4, None) != 0:
    raise OSError(ctypes.get_errno(), os.strerror(ctypes.get_errno()))
'
elif [ "$ACTION" != configure ]; then
    echo 'Python is required to prepare the private Debian mount.'; exit 78
fi
mkdir -p "$ROOT/proc" "$ROOT/dev" "$ROOT/run" "$ROOT/tmp"
mount -t proc proc "$ROOT/proc"
if [ "$ACTION" = anland ]; then
    # libdrm follows /sys/dev/char to discover the render node's bus.
    # Mirror just that node's metadata, never the writable host sysfs.
    mount -t tmpfs -o mode=755,nosuid,nodev,noexec tmpfs "$ROOT/sys"
    RENDER=$(readlink -f /sys/class/drm/renderD128)
    case "$RENDER" in /sys/devices/*/drm/renderD128) ;; *) echo 'DRM render node unavailable'; exit 77;; esac
    GPU=${RENDER%/drm/renderD128}
    ID=$(cat "$RENDER/dev")
    mkdir -p "$ROOT$RENDER" "$ROOT/sys/dev/char" "$ROOT/sys/class/drm" "$ROOT/sys/bus/platform/drivers"
    ln -s "$RENDER" "$ROOT/sys/dev/char/$ID"
    ln -s "$RENDER" "$ROOT/sys/class/drm/renderD128"
    ln -s "$GPU" "$ROOT$RENDER/device"
    ln -s /sys/class/drm "$ROOT$RENDER/subsystem"
    ln -s /sys/bus/platform "$ROOT$GPU/subsystem"
    if [ -L "$GPU/driver" ]; then
        DRIVER=$(readlink -f "$GPU/driver")
        mkdir -p "$ROOT/sys/bus/platform/drivers/${DRIVER##*/}"
        ln -s "/sys/bus/platform/drivers/${DRIVER##*/}" "$ROOT$GPU/driver"
    fi
    for info in "$RENDER/dev" "$RENDER/uevent" "$GPU/uevent" "$GPU/modalias"; do
        cat "$info" > "$ROOT$info" || true
    done
fi
# Read-only CPU topology/frequency inventory for lscpu and system monitors.
# Bind-remount flags use mount(2), avoiding Toybox's remount autodetection.
if [ -d /sys/devices/system/cpu ] && [ -x "$ROOT/usr/bin/python3" ]; then
    mkdir -p "$ROOT/sys/devices/system/cpu"
    mount -o bind /sys/devices/system/cpu "$ROOT/sys/devices/system/cpu"
    chroot "$ROOT" /usr/bin/python3 - <<'PYCPU'
import ctypes
# The target is expressed inside the chroot, not through Android's path.
libc=ctypes.CDLL(None, use_errno=True)
libc.mount.argtypes=[ctypes.c_char_p,ctypes.c_char_p,ctypes.c_char_p,ctypes.c_ulong,ctypes.c_void_p]
if libc.mount(None,b'/sys/devices/system/cpu',None,4096|32|1|2|4|8,None):
    raise OSError(ctypes.get_errno(), 'Cannot protect CPU inventory mount')
PYCPU
fi
mount -t tmpfs -o mode=755,nosuid tmpfs "$ROOT/dev"
# Toybox cannot reliably bind a character device onto a regular file: it
# autodetects a loop mount instead. Recreate only the selected device nodes
# on the private tmpfs, preserving the host's device numbers and permissions.
copy_device() {
    SOURCE=$1
    TARGET=$2
    [ -c "$SOURCE" ] || { echo "Character device unavailable: $SOURCE"; return 1; }
    MAJOR=$(/system/bin/toybox stat -c %t "$SOURCE")
    MINOR=$(/system/bin/toybox stat -c %T "$SOURCE")
    MODE_BITS=$(/system/bin/toybox stat -c %a "$SOURCE")
    OWNER=$(/system/bin/toybox stat -c %u:%g "$SOURCE")
    /system/bin/toybox mknod -m "$MODE_BITS" "$TARGET" c "$((0x$MAJOR))" "$((0x$MINOR))" || return 1
    chown "$OWNER" "$TARGET" || return 1
}
echo 'Preparing private Debian devices.'
# /dev/tty is the controlling-terminal alias used by sudo/PAM, even when
# GNOME Terminal already has a working /dev/pts slave.
for node in null zero random urandom tty; do
    copy_device "/dev/$node" "$ROOT/dev/$node" || {
        echo "Cannot create Debian /dev/$node. Check root policy or use PRoot."; exit 74;
    }
done
if [ "$ACTION" = vm ]; then
    copy_device /dev/kvm "$ROOT/dev/kvm" || { echo 'Cannot expose KVM to Debian.'; exit 75; }
fi
if [ "$(cat "$CONTROL/graphics" 2>/dev/null)" = auto ] && [ -c /dev/dri/renderD128 ]; then
    mkdir -p "$ROOT/dev/dri"
    copy_device /dev/dri/renderD128 "$ROOT/dev/dri/renderD128" || echo 'GPU device unavailable; software rendering will be used.'
fi
if [ "$(cat "$CONTROL/graphics" 2>/dev/null)" = auto ] && [ -c /dev/kgsl-3d0 ]; then
    copy_device /dev/kgsl-3d0 "$ROOT/dev/kgsl-3d0" || echo 'Adreno access unavailable; using software rendering.'
fi
mkdir -p "$ROOT/dev/pts" "$ROOT/dev/shm"
if [ "$ACTION" = anland ] && [ -c /dev/dma_heap/system ]; then
    mkdir -p "$ROOT/dev/dma_heap"
    copy_device /dev/dma_heap/system "$ROOT/dev/dma_heap/system"
    chmod 444 "$ROOT/dev/dma_heap/system"
fi
mount -t devpts -o newinstance,ptmxmode=0666,mode=0620 devpts "$ROOT/dev/pts"
ln -s pts/ptmx "$ROOT/dev/ptmx"
ln -s /proc/self/fd "$ROOT/dev/fd"
ln -s /proc/self/fd/0 "$ROOT/dev/stdin"
ln -s /proc/self/fd/1 "$ROOT/dev/stdout"
ln -s /proc/self/fd/2 "$ROOT/dev/stderr"
mount -t tmpfs -o mode=1777,nosuid,nodev tmpfs "$ROOT/dev/shm"
mount -t tmpfs -o mode=755,nosuid,nodev tmpfs "$ROOT/run"
if [ "$ACTION" = anland ]; then
    SOCKET=/data/local/tmp/display_daemon.sock
    [ -S "$SOCKET" ] && grep -Fq " $SOCKET" /proc/net/unix || { echo 'Start anland-daemon or reboot after installing its module.'; exit 77; }
    touch "$ROOT/run/display.sock"
    # Toybox assumes a loop image when the source is a socket. Use the
    # mount syscall, with a directory FD held only by the mount helper.
    chroot "$ROOT" /usr/bin/python3 -I -c '
import ctypes, os
libc = ctypes.CDLL(None, use_errno=True)
if libc.mount(b"/proc/self/fd/7/display_daemon.sock", b"/run/display.sock", None, 4096, None):
    raise OSError(ctypes.get_errno(), "Cannot attach Anland socket")
' 7</data/local/tmp
    echo "ANDROIX_ANLAND_SOCKET=$SOCKET"
fi
if [ "$ACTION" = vm ]; then
    touch "$ROOT/run/guest.qcow2"
    mount -o bind "$CONTROL/../vm/guest.qcow2" "$ROOT/run/guest.qcow2"
fi
mount -t tmpfs -o mode=1777,nosuid,nodev tmpfs "$ROOT/tmp"
if [ "$ACTION" = desktop ]; then
    X11_SOCKET_DIR=$(cat "$CONTROL/x11-socket-dir")
    [ -S "$X11_SOCKET_DIR/X0" ] || { echo 'Embedded X11 socket is missing.'; exit 77; }
    mkdir -p "$ROOT/tmp/.X11-unix"
    mount -o bind "$X11_SOCKET_DIR" "$ROOT/tmp/.X11-unix"
fi
mkdir -p "$ROOT/run/androix"
mount -o bind "$CONTROL" "$ROOT/run/androix"
if [ "$ACTION" = desktop ] || [ "$ACTION" = shell ]; then
    . "$CONTROL/devices.sh"
    DEVICES=$(cat "$CONTROL/devices")
    sync_devices || echo 'Some controller or USB devices are unavailable.'
    if [ "$ACTION" = desktop ]; then
        chroot "$ROOT" /usr/bin/python3 -I /run/androix/performance.py &
    fi
fi
if [ "$ACTION" = desktop ]; then
    chroot "$ROOT" /usr/bin/python3 /run/androix/hardware.py --cpu-model || echo 'Using kernel CPU names.'
    # Export model information only, never writable KGSL driver controls.
    if [ -r /sys/class/kgsl/kgsl-3d0/gpu_model ]; then
        mkdir -p "$ROOT/sys/class/kgsl/kgsl-3d0"
        if mount -t tmpfs -o mode=755,nosuid,nodev,noexec tmpfs "$ROOT/sys/class/kgsl/kgsl-3d0"; then
            cat /sys/class/kgsl/kgsl-3d0/gpu_model > "$ROOT/sys/class/kgsl/kgsl-3d0/gpu_model" || true
            chmod 444 "$ROOT/sys/class/kgsl/kgsl-3d0/gpu_model"
        fi
    fi
fi
# Do not remount through Toybox: its bind/remount autodetection can select
# the backing filesystem instead of applying per-mount flags.
# No host /sys, block devices, binder or Android user files are exposed.
if [ "$ACTION" = configure ]; then
    chown 0:0 "$ROOT"
fi
exec 3<&0
if [ "$ACTION" = anland ]; then
    # This image already assigns Android GID 3003 to aid_inet.
    chroot "$ROOT" /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -ec 'rm -f /etc/resolv.conf; install -m 644 /run/androix/resolv.conf /etc/resolv.conf; usermod -aG aid_inet _apt' </dev/null 3<&-
else
    chroot "$ROOT" /usr/bin/env -i PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash /run/androix/network.sh </dev/null 3<&-
fi
chroot "$ROOT" /usr/bin/env -i HOME=/root USER=root LOGNAME=root \
    PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    TERM=xterm-256color LANG=C.UTF-8 /bin/bash "/run/androix/$ACTION.sh" <&3 3<&- &
CHILD=$!
exec 3<&- </dev/null
trap 'exit 130' INT TERM HUP
# Count missed service updates while the guest is awake. Time spent in
# Android suspend or a wall-clock correction is not a crashed service.
PREVIOUS=
MISSED=0
while kill -0 "$CHILD" 2>/dev/null; do
    if [ -e "$CONTROL/stop" ]; then
        echo 'Stopping this Debian session.'
        # This is PID 1 in a separate PID namespace; exiting terminates its descendants.
        exit 130
    fi
    LAST=$(cat "$CONTROL/heartbeat" 2>/dev/null || echo 0)
    if [ "$ACTION" = desktop ] || [ "$ACTION" = shell ]; then
        if [ "$ACTION" = desktop ]; then
            sync_keyboard
        fi
        CURRENT=$(cat "$CONTROL/devices" 2>/dev/null || true)
        if [ "$CURRENT" != "$DEVICES" ]; then
            sync_devices || echo 'Device access could not be refreshed.'
            DEVICES=$CURRENT
        fi
    fi
    if [ "$LAST" = "$PREVIOUS" ]; then MISSED=$((MISSED + 1)); else MISSED=0; fi
    PREVIOUS=$LAST
    if [ "$MISSED" -gt 45 ]; then
        echo 'DroidDesk stopped responding; ending the guest session.'
        exit 131
    fi
    sleep 1
done
set +e
wait "$CHILD"
RESULT=$?
exit "$RESULT"
