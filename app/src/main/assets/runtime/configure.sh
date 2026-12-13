#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
export LC_ALL=C.UTF-8
echo 'Preparing Debian package management…'
printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d
chmod 755 /usr/sbin/policy-rc.d
printf '127.0.0.1 localhost androix\n::1 localhost\n' > /etc/hosts
printf 'androix\n' > /etc/hostname
# apt checks signed Debian repository metadata. No insecure/trusted=yes options.
apt-get -o Acquire::Retries=3 update
dpkg --configure -a
apt-get -o Acquire::Retries=3 -y --fix-broken install
echo 'Installing GNOME, terminal, files and the local desktop transport…'
apt-get -o Acquire::Retries=3 -y --no-install-recommends install \
    ca-certificates dbus dbus-x11 gnome-session gnome-shell gnome-settings-daemon \
    gnome-control-center gnome-terminal nautilus tigervnc-standalone-server \
    tigervnc-tools novnc websockify procps util-linux fonts-dejavu-core \
    libgl1-mesa-dri mesa-utils x11-xserver-utils
getent group android_inet >/dev/null || groupadd -g 3003 android_inet
id androix >/dev/null 2>&1 || useradd -u 1000 -m -s /bin/bash -G android_inet androix
usermod -aG android_inet androix
dbus-uuidgen --ensure=/etc/machine-id
mkdir -p /var/lib/dbus
ln -sf /etc/machine-id /var/lib/dbus/machine-id
install -m 755 /run/androix/gnome-session.sh /usr/local/bin/androix-gnome
install -m 755 /run/androix/user-desktop.sh /usr/local/bin/androix-desktop
apt-get clean
/bin/bash /run/androix/apps.sh
# The setup UI can request only these optional Debian applications.
EXTRAS=()
while IFS= read -r name; do
    case "$name" in
        office) EXTRAS+=(libreoffice-writer libreoffice-calc) ;;
        gimp|gedit) EXTRAS+=("$name") ;;
    esac
done < /run/androix/extras
if [ "${#EXTRAS[@]}" -gt 0 ]; then
    apt-get -o Acquire::Retries=3 -y --no-remove --no-install-recommends install "${EXTRAS[@]}"
fi
# Verify actual binaries and package records, not just a progress flag.
dpkg-query -W gnome-shell gnome-session tigervnc-standalone-server novnc
test -x /usr/bin/gnome-shell
test -x /usr/bin/tigervncserver
test -s /usr/local/share/gnome-shell/extensions/grid@androix.local/extension.js
test -x /usr/local/lib/drioddesk/terminal.py
test -f /usr/share/androix/media-v1
echo 'ANDROIX_INSTALL_COMPLETE'
