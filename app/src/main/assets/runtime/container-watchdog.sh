#!/bin/bash
# systemd starts this independently of the Android client. Stop the container
# if the foreground service dies or its Stop marker appears.
# Count missed service updates while the guest is awake. Time spent in
# Android suspend or a wall-clock correction is not a crashed service.
PREVIOUS=
MISSED=0
LIMIT=46
if [ "${1:-}" = anland ]; then LIMIT=12; fi
while sleep 2; do
    LAST=$(cat /run/androix/heartbeat 2>/dev/null || echo 0)
    if [ "$LAST" = "$PREVIOUS" ]; then MISSED=$((MISSED + 2)); else MISSED=0; fi
    PREVIOUS=$LAST
    if [ -e /run/androix/stop ] || [ "$MISSED" -ge "$LIMIT" ]; then
        # Ask this container's PID 1 to tear down the whole session, including
        # GNOME and its GPU buffers. Retry if the service manager is still busy.
        systemctl --no-block start exit.target || continue
        exit 0
    fi
done
