#!/bin/bash
set -euo pipefail
export DISPLAY=:0 XAUTHORITY=/run/androix/xauthority
USER=$(getent passwd 1000 | cut -d: -f1)
PID=$(pgrep -u 1000 -x gnome-shell | head -1)
test -n "$PID"
test ! -e /run/user/1000/androix-gpu-failed
tr '\0' '\n' < "/proc/$PID/environ" | grep -qx ANDROIX_GPU_ACTIVE=1
EXPECTED=$(cat /run/androix/resolution)
ACTUAL=$(runuser -u "$USER" -- env DISPLAY="$DISPLAY" XAUTHORITY="$XAUTHORITY" xrandr --current | sed -n 's/.*current \([0-9]*\) x \([0-9]*\),.*/\1x\2/p')
test "$EXPECTED" = "$ACTUAL" || { echo "Resolution changed: expected $EXPECTED, got $ACTUAL"; exit 1; }
# This diagnostic test requires gdb on the test device, not in the release app.
# Query the running compositor's GL context, not a separate glxinfo process.
timeout -k 2 20 gdb -q -batch -p "$PID" -ex 'set pagination off' -ex 'p (const char*)glGetString(0x1f01)' -ex detach > /tmp/androix-gnome-gl.txt 2>&1
REPORT=$(grep '^\$1 = ' /tmp/androix-gnome-gl.txt)
echo "$REPORT"
printf '%s\n' "$REPORT" | grep -Eiq 'Turnip|Adreno|Panfrost|Mali|radeon'
! printf '%s\n' "$REPORT" | grep -Eiq 'llvmpipe|softpipe|lavapipe|software'
kill -0 "$PID"
echo "GNOME_PID=$PID"
echo "FIXED_RESOLUTION=$ACTUAL"
