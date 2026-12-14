#!/bin/bash
set -euo pipefail
umask 022
mkdir -p /run/dbus /run/user/1000
DESKTOP_USER=$(getent passwd 1000 | cut -d: -f1)
[ -n "$DESKTOP_USER" ] || { echo 'Set up your Debian user first.'; exit 1; }
# Repair only managed account settings, preserving the existing password/home.
# GPU device nodes here are private copies, never Android's original devices.
if [ "${ANDROIX_PROOT:-0}" != 1 ]; then
    getent group androix_gpu >/dev/null || groupadd --system androix_gpu
    usermod -aG android_inet,androix_gpu "$DESKTOP_USER"
    if [ -f /etc/androix-user ]; then
        usermod -aG sudo "$DESKTOP_USER"
        chown root:root /usr/bin/sudo /usr/bin/pkexec
        chmod 4755 /usr/bin/sudo /usr/bin/pkexec
        visudo -c >/dev/null
    fi
    for device in /dev/kgsl-3d0 /dev/dri/renderD*; do
        [ -c "$device" ] || continue
        chown root:androix_gpu "$device"
        chmod 660 "$device"
    done
    [ -c /dev/tty ] || { echo 'Missing controlling terminal device; restart Debian after updating DroidDesk.'; exit 76; }
fi
chmod 755 /run/dbus /run/user
chown 1000:1000 /run/user/1000
chmod 700 /run/user/1000
if [ "$(cat /run/androix/audio 2>/dev/null)" = on ]; then
    # Android owns the pipe and opens it before this process starts. Replacing
    # it here strands AudioTrack on an unlinked FIFO and paplay blocks forever.
    [ -p /run/androix/audio.pipe ] || { echo 'Android audio pipe is missing.'; exit 76; }
fi
mkdir -p /tmp/.X11-unix
install -d -m 1777 /tmp/.ICE-unix
# PRoot cannot provide real setuid. Rooted sessions use Debian's normal helper
# on the private suid-enabled root mount, keeping Debian's bus policy intact.
if [ "${ANDROIX_CONTAINER:-0}" = 1 ]; then
    [ -S /run/dbus/system_bus_socket ] || { echo 'Container system bus is unavailable.'; exit 76; }
elif [ "${ANDROIX_PROOT:-0}" = 1 ]; then
    rm -f /run/dbus/pid
    sed -e 's@<user>messagebus</user>@<user>root</user>@' \
        -e '\@<servicehelper>.*</servicehelper>@d' \
        /usr/share/dbus-1/system.conf > /run/androix-system-bus.conf
    dbus-daemon --config-file=/run/androix-system-bus.conf --fork --nopidfile --nosyslog
else
    rm -f /run/dbus/pid
    chown root:messagebus /usr/lib/dbus-1.0/dbus-daemon-launch-helper
    chmod 4754 /usr/lib/dbus-1.0/dbus-daemon-launch-helper
    dbus-daemon --system --fork --nopidfile --nosyslog
fi
/bin/bash /run/androix/workspace.sh
if [ "${ANDROIX_CONTAINER:-0}" = 1 ]; then
    python3 -I /run/androix/performance.py &
fi
install -d -m 755 /run/androix-autostart
for component in A11ySettings Keyboard XSettings; do
    cp "/etc/xdg/autostart/org.gnome.SettingsDaemon.$component.desktop" /run/androix-autostart/
done
if [ "${ANDROIX_PROOT:-0}" = 1 ]; then
    exec /bin/bash /run/androix/user-desktop.sh
fi
if ! runuser -u "$DESKTOP_USER" -- /bin/bash -c 'test -r /run/androix/user-desktop.sh && test -x /run/user/1000'; then
    echo 'Desktop user cannot access its launcher or runtime directory.'
    namei -l /bin/bash /run/androix/user-desktop.sh /run/user/1000 || true
    exit 76
fi
exec runuser -u "$DESKTOP_USER" -- /bin/bash /run/androix/user-desktop.sh
