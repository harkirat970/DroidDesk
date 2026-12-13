#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive LC_ALL=C.UTF-8
echo 'Installing Debian Software, Firefox ESR and GDebi…'
printf '#!/bin/sh\n[ -d /run/systemd/system ] && exit 0\nexit 101\n' > /usr/sbin/policy-rc.d
chmod 755 /usr/sbin/policy-rc.d
dpkg --configure -a
apt-get -o Acquire::Retries=3 -o APT::Update::Error-Mode=any update
apt-get -o Acquire::Retries=3 -y --no-install-recommends install \
    gnome-software gnome-packagekit packagekit packagekit-tools appstream gnome-keyring \
    firefox-esr gdebi polkitd pkexec policykit-1-gnome gir1.2-vte-2.91 \
    gnome-backgrounds adwaita-icon-theme xdg-utils xdg-user-dirs shared-mime-info xkb-data \
    sudo curl unzip libvulkan1 vulkan-tools mesa-vulkan-drivers glmark2 libxtst6 \
    python3 python3-gi gir1.2-gtk-3.0 gir1.2-glib-2.0 dconf-cli desktop-file-utils neofetch x11-xserver-utils usbutils \
    evolution-data-server ibus ibus-typing-booster gjs zenity synaptic \
    pulseaudio pulseaudio-utils ffmpeg gstreamer1.0-libav gstreamer1.0-plugins-good vlc
# Container sessions have no logind seat. Only package management is authorized
# for Debian's desktop user. Android policy and root-manager settings are untouched.
install -d -m 755 /etc/polkit-1/rules.d
cat > /etc/polkit-1/rules.d/49-androix-packages.rules <<'RULES'
polkit.addRule(function(action, subject) {
    if (!subject.isInGroup('sudo')) return polkit.Result.NOT_HANDLED;
    if (action.id == 'org.freedesktop.packagekit.package-install' ||
        action.id == 'org.freedesktop.packagekit.package-remove' ||
        action.id == 'org.freedesktop.packagekit.system-update' ||
        action.id == 'org.freedesktop.packagekit.system-sources-refresh' ||
        action.id == 'com.ubuntu.pkexec.gdebi.gtk' ||
        action.id == 'org.debian.pkexec.gdebi-gtk') return polkit.Result.AUTH_ADMIN_KEEP;
});
polkit.addAdminRule(function(action, subject) { return ['unix-group:sudo']; });
RULES
chmod 644 /etc/polkit-1/rules.d/49-androix-packages.rules
cat > /usr/local/bin/androix-gpu <<'GPU'
#!/bin/bash
set -e
[ "$#" -gt 0 ] || { echo 'Usage: androix-gpu PROGRAM [ARGUMENTS...]'; exit 2; }
[ -r /run/androix/graphics.sh ] || { echo 'Start a Debian desktop session first.'; exit 1; }
. /run/androix/graphics.sh
exec "$@"
GPU
chmod 755 /usr/local/bin/androix-gpu
install -d -m 755 /usr/local/share/applications
cat > /usr/local/share/applications/androix-gpu-terminal.desktop <<'GPU'
[Desktop Entry]
Type=Application
Name=GPU Terminal
Comment=Start applications with tested hardware acceleration
Exec=gnome-terminal -- /usr/local/bin/androix-gpu /bin/bash
Icon=utilities-terminal
Terminal=false
Categories=System;
GPU
cat > /usr/local/share/applications/gdebi.desktop <<'DESKTOP'
[Desktop Entry]
Type=Application
Name=Debian Package Installer
Comment=Install a local Debian package
Exec=/usr/local/bin/androix-deb-installer %f
Icon=gnome-mime-application-x-deb
Terminal=false
Categories=System;PackageManager;
MimeType=application/vnd.debian.binary-package;application/x-deb;
DESKTOP
update-desktop-database /usr/local/share/applications
update-desktop-database /usr/share/applications
update-mime-database /usr/share/mime
dpkg-query -W gnome-software firefox-esr gdebi packagekit pulseaudio vlc sudo
python3 -c 'from gi.repository import Gio, GLib'
/bin/bash /run/androix/media.sh --fresh
/bin/bash /run/androix/workspace.sh
test -x /usr/bin/pkttyagent
test -x /usr/local/bin/androix-software
python3 -c 'import gi; gi.require_version("Vte", "2.91")'
install -d -m 755 /usr/share/androix
touch /usr/share/androix/desktop-apps-v4
echo ANDROIX_APPS_COMPLETE
