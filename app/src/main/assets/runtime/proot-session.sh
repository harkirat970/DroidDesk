#!/bin/bash
set -eu
umask 022
ACTION=$1
case "$ACTION" in configure|apps|media|account|gpu|driver-import|arm32|desktop|shell) ;; *) exit 2;; esac
# A guest supervisor keeps PRoot alive until all work is finished.
/bin/bash /run/androix/network.sh
exec 3<&0
bash "/run/androix/$ACTION.sh" <&3 &
CHILD=$!
trap 'kill "$CHILD" 2>/dev/null || true; exit 130' TERM INT HUP
# Count missed service updates while the guest is awake. Time spent in
# Android suspend or a wall-clock correction is not a crashed service.
PREVIOUS=
MISSED=0
while kill -0 "$CHILD" 2>/dev/null; do
    [ ! -e /run/androix/stop ] || { kill "$CHILD" 2>/dev/null || true; exit 130; }
    LAST=$(cat /run/androix/heartbeat 2>/dev/null || echo 0)
    if [ "$LAST" = "$PREVIOUS" ]; then MISSED=$((MISSED + 2)); else MISSED=0; fi
    PREVIOUS=$LAST
    [ "$MISSED" -le 45 ] || exit 131
    sleep 2
done
wait "$CHILD"
