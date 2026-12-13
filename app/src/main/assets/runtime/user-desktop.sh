#!/bin/bash
set -euo pipefail
export USER=$(getent passwd 1000 | cut -d: -f1)
export HOME=$(getent passwd 1000 | cut -d: -f6) LOGNAME="$USER"
export XDG_RUNTIME_DIR=/run/user/1000
export DISPLAY=:0 XAUTHORITY=/run/androix/xauthority
export XDG_DATA_DIRS=/usr/local/share:/usr/share
cd "$HOME"
xdg-user-dirs-update || true
. /run/androix/audio.sh
rm -f "$XDG_RUNTIME_DIR/androix-gnome-ready" "$XDG_RUNTIME_DIR/androix-gpu-failed"
test -S /tmp/.X11-unix/X0 || { echo 'Embedded X11 is unavailable inside Debian.'; exit 1; }
echo 'Starting GNOME on the embedded X11 display.'
SESSION_PID=
stop_session() {
    [ -n "$SESSION_PID" ] || return 0
    kill -TERM -- "-$SESSION_PID" 2>/dev/null || true
    sleep 1
    kill -KILL -- "-$SESSION_PID" 2>/dev/null || true
    wait "$SESSION_PID" 2>/dev/null || true
    SESSION_PID=
}
trap stop_session EXIT
trap 'exit 130' TERM INT HUP
for pass in 1 2; do
rm -f "$XDG_RUNTIME_DIR/androix-gnome-ready"
setsid /bin/bash /run/androix/gnome-session.sh <&0 &
SESSION_PID=$!
for attempt in $(seq 1 100); do
    kill -0 "$SESSION_PID" 2>/dev/null || break
    if [ -f "$XDG_RUNTIME_DIR/androix-gnome-ready" ]; then
        echo 'GNOME Shell responded on its session bus.'
        echo 'ANDROIX_DESKTOP_READY'
        wait "$SESSION_PID" && exit 0
        break
    fi
    sleep 1
done
stop_session
if [ "$pass" = 1 ] && [ -f "$XDG_RUNTIME_DIR/androix-gpu-failed" ]; then
    export ANDROIX_GPU_FALLBACK=1
    echo 'Retrying GNOME with software rendering after a GPU failure.'
else
    break
fi
done
echo 'GNOME failed to become ready on X11. See the session errors above.'
exit 1
