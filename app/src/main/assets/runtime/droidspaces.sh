#!/system/bin/sh
# This supervisor itself runs in a private mount namespace. Never proxy these
# commands to an existing daemon in Android's mount namespace.
set -eu
# Keep the optional keyring pipe away from the boot daemon and its helpers.
prepare_container() {
ROOT=$1
CONTROL=$2
ENGINE=/data/local/Droidspaces/bin/droidspaces
NAME=$3
export DS_NO_PROXY=1
case "$NAME" in androix-[0-9]*) ;; *) exit 72;; esac
/system/bin/toybox mount -t tmpfs -o rslave none /
# The installed engine invokes cmd/dumpsys for global Android power tweaks.
# Mask only those executables in this private namespace; DroidDesk handles its
# own foreground service/wakelock and preserves the user's Android settings.
printf '#!/system/bin/sh\nexit 0\n' > "$CONTROL/host-noop"
chmod 755 "$CONTROL/host-noop"
for target in /system/bin/cmd /system/bin/dumpsys; do
    /system/bin/toybox mount -o bind "$CONTROL/host-noop" "$target"
done
# Inherit a private suid-enabled root, without remounting Android's /data.
/system/bin/toybox mount -o bind "$ROOT" "$ROOT"
chroot "$ROOT" /usr/bin/python3 -c '
import ctypes, os
libc = ctypes.CDLL(None, use_errno=True)
libc.mount.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char_p, ctypes.c_ulong, ctypes.c_void_p]
if libc.mount(None, b"/", None, 4096 | 32 | 4, None) != 0:
    raise OSError(ctypes.get_errno(), os.strerror(ctypes.get_errno()))
'
CONFIG="$CONTROL/droidspaces.config"
# Refuse to adopt a same-named container created outside this app.
REGISTRY="/data/local/Droidspaces/Containers/$NAME/container.config"
if [ -f "$REGISTRY" ]; then
    REGISTERED_ROOT=$(sed -n 's/^rootfs_path=//p' "$REGISTRY")
    [ "$REGISTERED_ROOT" -ef "$ROOT" ] || { echo 'Container name belongs to another workspace; refusing to change it.'; exit 72; }
fi
if "$ENGINE" --name="$NAME" pid 2>/dev/null | grep -Eq '^[0-9]+$'; then
    echo 'DroidDesk container is already running. Stop it in Droidspaces first.'; exit 73
fi
BINDS="$CONTROL:/run/androix"
ANLAND=0
case "$NAME" in
    *-wayland) ANLAND=1 ;;
    *)
        SOCKET=$(cat "$CONTROL/x11-socket-dir")
        [ -S "$SOCKET/X0" ] || { echo 'Embedded display socket is unavailable.'; exit 74; }
        BINDS="$BINDS,$SOCKET:/tmp/.X11-unix:ro" ;;
esac
# Only pass nodes for Android-approved accessories. The source lives on a
# private, executable-device tmpfs, never on Android's nodev data partition.
BRIDGE="$CONTROL/../container-devices"
[ ! -L "$BRIDGE" ] || exit 74
mkdir -p "$BRIDGE"
BRIDGE=$(cd -P "$BRIDGE" && pwd -P)
/system/bin/toybox mount -t tmpfs -o mode=755,nosuid,noexec,size=1m tmpfs "$BRIDGE"
. "$CONTROL/devices.sh"
copy_device() {
    local MAJOR MINOR
    [ -c "$1" ] && [ ! -e "$2" ] || return 1
    MAJOR=$(/system/bin/toybox stat -c %t "$1") || return 1
    MINOR=$(/system/bin/toybox stat -c %T "$1") || return 1
    /system/bin/toybox mknod -m 600 "$2" c "$((0x$MAJOR))" "$((0x$MINOR))"
}
refresh_accessories() (
    ROOT="$BRIDGE"
    sync_devices
)
DEVICES=$(cat "$CONTROL/devices")
refresh_accessories || echo 'Some USB or controller devices are unavailable.'
for part in dev/input dev/bus/usb run/udev/data; do
    BINDS="$BINDS,$BRIDGE/$part:/$part:ro"
done
printf 'name=%s\nrootfs_path=%s\nnet_mode=host\nselinux_permissive=0\nenable_hw_access=0\nenable_gpu_mode=%s\nbind_mounts=%s\n' \
    "$NAME" "$ROOT" "$([ "$(cat "$CONTROL/graphics")" = auto ] && echo 1 || echo 0)" "$BINDS" > "$CONFIG"
chmod 600 "$CONFIG"
if [ "$ANLAND" = 1 ]; then printf 'enable_anland=1\n' >> "$CONFIG"; fi
DNS=$(sed -n 's/^nameserver //p' "$CONTROL/resolv.conf" | tr '\n' ',' | sed 's/,$//')
printf 'dns_servers=%s\n' "$DNS" >> "$CONFIG"
MEMORY=$(cat "$CONTROL/container-memory" 2>/dev/null || echo 0)
case "$MEMORY" in 2|4|6|8) printf 'memory_limit=%s\n' "$((MEMORY * 1073741824))" >> "$CONFIG";; esac
CPU=$(cat "$CONTROL/container-cpu" 2>/dev/null || echo 0)
case "$CPU" in 1|2|4|6) printf 'cpu_quota=%s\ncpu_period=100000\n' "$((CPU * 100000))" >> "$CONFIG";; esac
OWNED=0
cleanup() {
    if [ "$OWNED" = 1 ]; then
        /system/bin/timeout -k 3 20 "$ENGINE" --name="$NAME" stop || true
    fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM HUP
OWNED=1
if [ "$ANLAND" = 1 ]; then
    # Use a temporary mount only in the private supervisor namespace.
    mkdir -p "$ROOT/run/androix"
    /system/bin/toybox mount -o bind "$CONTROL" "$ROOT/run/androix"
    PLATFORM=
    if [ "$(cat "$CONTROL/graphics")" = auto ]; then PLATFORM=$(/system/bin/getprop ro.board.platform); fi
    chroot "$ROOT" /usr/bin/env -i PATH=/usr/bin:/bin DROIDDESK_PLATFORM="$PLATFORM" /bin/bash /run/androix/anland-setup.sh
    /system/bin/toybox umount "$ROOT/run/androix"
fi
"$ENGINE" --config="$CONFIG" start
INIT=$("$ENGINE" --name="$NAME" pid)
case "$INIT" in ''|*[!0-9]*) echo 'Droidspaces did not report its init PID.'; exit 74;; esac
KEYBOARD_ROOT="/proc/$INIT/root"
[ "$KEYBOARD_ROOT" -ef "$ROOT" ] || { echo 'Unexpected Droidspaces root.'; exit 74; }
echo 'Droidspaces container started; waiting for Debian login services.'
"$ENGINE" --name="$NAME" run /bin/bash -c 'for i in {1..45}; do [ -S /run/dbus/system_bus_socket ] && systemctl is-active --quiet systemd-logind && exit 0; sleep 1; done; echo "Debian login services did not start"; exit 1'
}
prepare_container "$@" </dev/null
# Droidspaces can export en_US.UTF-8 even when the minimal Debian image only
# provides C.UTF-8. The terminal server inherits the bus locale at startup.
if [ "$ANLAND" = 1 ]; then
    SOCKET=$("$ENGINE" --name="$NAME" --json info | sed -n 's/.*"anland_sock" *: *"\([^"]*\)".*/\1/p')
    case "$SOCKET" in /data/local/tmp/anland-*.sock|/data/local/Droidspaces/Net/anland-*.sock) ;; *) echo 'Missing Anland socket.'; exit 77;; esac
    [ -S "$SOCKET" ] && [ "$SOCKET" -ef "$KEYBOARD_ROOT/run/display.sock" ] || { echo 'Anland broker unavailable.'; exit 77; }
    echo "ANDROIX_ANLAND_SOCKET=$SOCKET"
    SESSION=anland
else
    SESSION=desktop
fi
"$ENGINE" --name="$NAME" run /usr/bin/env ANDROIX_CONTAINER=1 LANG=C.UTF-8 LC_ALL=C.UTF-8 /bin/bash "/run/androix/$SESSION.sh" <&0 &
CHILD=$!
exec </dev/null
# Count missed service updates while the guest is awake. Time spent in
# Android suspend or a wall-clock correction is not a crashed service.
PREVIOUS=
MISSED=0
LIMIT=46
if [ "$ANLAND" = 1 ]; then LIMIT=12; fi
while kill -0 "$CHILD" 2>/dev/null; do
    [ ! -e "$CONTROL/stop" ] || exit 130
    if [ "$KEYBOARD_ROOT" -ef "$ROOT" ] && [ "$KEYBOARD_ROOT/run/androix" -ef "$CONTROL" ]; then
        sync_keyboard
    fi
    CURRENT=$(cat "$CONTROL/devices" 2>/dev/null || true)
    if [ "$CURRENT" != "$DEVICES" ]; then
        refresh_accessories || echo 'Could not refresh the selected accessories.'
        DEVICES=$CURRENT
    fi
    LAST=$(cat "$CONTROL/heartbeat" 2>/dev/null || echo 0)
    if [ "$LAST" = "$PREVIOUS" ]; then MISSED=$((MISSED + 1)); else MISSED=0; fi
    PREVIOUS=$LAST
    [ "$MISSED" -lt "$LIMIT" ] || exit 131
    sleep 1
done
wait "$CHILD"
