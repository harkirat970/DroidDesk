#!/bin/bash
set -eu
umask 022
ACTION=$1
case "$ACTION" in configure|apps|media|account|gpu|driver-import|arm32|desktop|shell) ;; *) exit 2;; esac
if [ "$ACTION" = desktop ]; then
    # The desktop gets its own /run, including the nested control binding.
    if [ -e /run/systemd/seats ]; then
        echo 'PRoot could not isolate the desktop runtime directory.'
        exit 76
    fi
    mkdir -p /run/lock /run/log /run/proot-services
    for service in /usr/share/dbus-1/system-services/*.service; do
        [ -f "$service" ] || continue
        case "${service##*/}" in
            org.freedesktop.Accounts.service|org.freedesktop.ColorManager.service|org.freedesktop.PolicyKit1.service|org.freedesktop.UDisks2.service|org.freedesktop.UPower.service) continue ;;
        esac
        grep -q '^Exec=/bin/false' "$service" && continue
        ln -s "$service" /run/proot-services/
    done
    ln -s /dev/shm /run/shm
fi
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
