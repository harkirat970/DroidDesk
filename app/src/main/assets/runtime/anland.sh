#!/bin/bash
# Only the separate, pinned Trixie image ships the Anland Mutter backend.
set -euo pipefail
[ -S /run/display.sock ] && [ -c /dev/dri/renderD128 ] && [ -c /dev/kgsl-3d0 ] || {
    echo "Missing Anland socket or GPU devices."; exit 77;
}
user=$(getent passwd 1000 | cut -d: -f1)
install_extras() {
    export DEBIAN_FRONTEND=noninteractive
    local packages=(ffmpeg gstreamer1.0-tools gstreamer1.0-libav gstreamer1.0-plugins-bad gstreamer1.0-plugins-ugly gstreamer1.0-pipewire)
    if [ "$(cat /run/androix/steam-option)" = on ]; then
        packages+=(binutils libopenal1 libsdl2-2.0-0 libatomic1 libxtst6 libxss1 libnss3 libcurl4t64 libgtk2.0-0t64)
    fi
    while read -r extra; do
        case "$extra" in office) packages+=(libreoffice);; gimp|gedit) packages+=("$extra");; esac
    done < /run/androix/extras
    local missing=() pkg
    for pkg in "${packages[@]}"; do
        # A foreign architecture (for example Steam's i386 libatomic1)
        # otherwise produces "installedinstalled" and repeats apt every boot.
        if ! dpkg-query -W -f='${Architecture} ${db:Status-Status}\n' "$pkg" 2>/dev/null |
            grep -Ex '(arm64|all) installed' >/dev/null; then
            missing+=("$pkg")
        fi
    done
    [ ${#missing[@]} -gt 0 ] || return 0
    local apt=(apt-get -o Acquire::Retries=1 -o Acquire::http::Timeout=15 -o DPkg::Lock::Timeout=30)
    echo "Preparing Debian 13 packages: ${missing[*]}"
    "${apt[@]}" update && "${apt[@]}" install --no-remove --no-install-recommends -y "${missing[@]}"
}
# Both Droidspaces and chroot launch this script. The optional helper scopes
# itself to this guest and reads the existing High performance preference.
python3 -I /run/androix/performance.py </dev/null &
if [ "${ANDROIX_CONTAINER:-0}" = 1 ]; then
    systemctl start droiddesk-session.service
    systemctl is-active --quiet droiddesk-session.service || { echo 'Debian session monitor unavailable.'; exit 77; }
    # Android kernels can omit user namespaces. Keep the units' remaining
    # isolation settings and scope this change to the current container boot.
    if ! unshare -U true 2>/dev/null; then
        for unit in colord upower; do
            mkdir -p /run/systemd/system/$unit.service.d
            printf '[Service]\nPrivateUsers=no\n' > "/run/systemd/system/$unit.service.d/droiddesk.conf"
        done
        systemctl daemon-reload
        systemctl reset-failed upower colord || true
        systemctl start upower colord || echo 'Display services unavailable.'
    fi
    # This image already has a systemd user session with PAM and D-Bus.
    # Starting a second gnome-shell would compete for the same broker.
    systemctl start desktop-session.service
    runuser -u "$user" -- env XDG_RUNTIME_DIR=/run/user/1000 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus /bin/bash /run/androix/anland-user.sh &
    install_extras || echo 'Could not install some Debian 13 packages. Restart to retry.'
    # On the first boot, run the deferred check as the desktop user. Publish
    # only the two verified VA-API settings to newly activated applications.
    if [ -f /usr/local/lib/droiddesk-vaapi/taro ] && [ -x /usr/bin/ffmpeg ]; then
        runuser -u "$user" -- env XDG_RUNTIME_DIR=/run/user/1000 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus /bin/bash -c '
            . /etc/profile.d/droiddesk-video.sh
            if [ "${LIBVA_DRIVERS_PATH:-}" = /usr/local/lib/droiddesk-vaapi ]; then
                dbus-update-activation-environment --systemd LIBVA_DRIVER_NAME LIBVA_DRIVERS_PATH
            fi
        ' || echo 'Video driver settings will apply on the next login.'
    fi
    while systemctl is-active --quiet desktop-session.service; do sleep 3; done
    journalctl -u desktop-session.service -n 12 --no-pager
    exit 1
fi
/bin/bash /run/androix/anland-setup.sh

if [ -e /run/androix/waiting-for-anland ]; then
    for i in {1..200}; do
        [ -e /run/androix/waiting-for-anland ] || break
        [ ! -e /run/androix/stop ] || exit 0
        sleep .1
    done
    sleep 1
fi
# Only the node copies in our private /dev receive the Debian group.
chgrp droidspaces-gpu /dev/dri/renderD128 /dev/kgsl-3d0
chmod 660 /dev/dri/renderD128 /dev/kgsl-3d0
install -d -m 1777 /tmp/.X11-unix /tmp/.ICE-unix
install -d -m 755 /run/dbus /run/user
install -d -o 1000 -g 1000 -m 700 /run/user/1000
dbus-uuidgen --ensure=/etc/machine-id
dbus-daemon --system --fork --nopidfile --nosyslog
install_extras &
exec runuser -u "$user" -- env XDG_RUNTIME_DIR=/run/user/1000 dbus-run-session -- /bin/bash -ec '
    cd "$HOME"
    set -a
    . /etc/environment
    set +a
    unset DISPLAY PULSE_SERVER
    export WAYLAND_DISPLAY=wayland-0
    . /etc/profile.d/droiddesk-launchers.sh
    dbus-update-activation-environment --all
    pipewire &
    wireplumber &
    pipewire-pulse &
    /bin/bash /run/androix/anland-user.sh &
    exec gnome-shell --wayland
'
