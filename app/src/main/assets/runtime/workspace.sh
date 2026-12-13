#!/bin/bash
set -euo pipefail
umask 022
# One set of managed files for new installations and existing workspaces.
# Desktop power/USB/logind services belong to Android. GNOME's stock required
# component list turns their absence into the unrecoverable-session screen.
install -d -m 755 /usr/local/share/gnome-session/sessions
install -d -m 755 /usr/local/share/applications
# Use the same sample rate at the browser, Pulse server, pipe and AudioTrack.
install -d -m 755 /etc/pulse/daemon.conf.d
cat > /etc/pulse/daemon.conf.d/60-drioddesk.conf <<'PULSE'
default-sample-rate = 48000
alternate-sample-rate = 48000
resample-method = speex-float-1
PULSE
if [ -d /etc/firefox-esr ]; then
    cat > /etc/firefox-esr/drioddesk.js <<'FIREFOX'
// Prefer VP9/H.264 over software AV1 in this Android X11 session.
pref("media.av1.enabled", false);
pref("general.smoothScroll", true);
pref("general.smoothScroll.msdPhysics.enabled", true);
FIREFOX
fi
install -D -m 755 /run/androix/steam-client.sh /usr/local/bin/androix-steam
GRID=/usr/local/share/gnome-shell/extensions/grid@androix.local
install -d -m 755 "$GRID"
install -m 644 /run/androix/app-grid.js "$GRID/extension.js"
cat > "$GRID/metadata.json" <<'GRID'
{"uuid":"grid@androix.local","name":"DroidDesk app grid","description":"Larger app icons for phone displays","shell-version":["43"]}
GRID
cat > /usr/local/share/applications/androix-hardware.desktop <<'HARDWARE'
[Desktop Entry]
Name=Phone Hardware
Comment=View the phone CPU, physical GPU and OpenGL renderer
Exec=/usr/bin/python3 /run/androix/hardware.py --show
Icon=computer
Type=Application
Categories=System;Utility;
HARDWARE
cat > /usr/local/share/gnome-session/sessions/androix.session <<'SESSION'
[GNOME Session]
Name=DroidDesk GNOME
RequiredComponents=org.gnome.Shell;org.gnome.SettingsDaemon.XSettings;
SESSION

install -D -m 755 /run/androix/terminal.py /usr/local/lib/drioddesk/terminal.py
install -D -m 755 /run/androix/steam-install.py /usr/local/lib/drioddesk/steam-install.py
install -D -m 755 /run/androix/proton.py /usr/local/lib/drioddesk/proton.py
install -D -m 755 /run/androix/preferences.sh /usr/local/lib/drioddesk/preferences.sh
install -D -m 755 /run/androix/launchers.py /usr/local/lib/drioddesk/launchers.py
install -D -m 755 /run/androix/package-agent.py /usr/local/lib/drioddesk/package-agent.py
install -D -m 755 /run/androix/software.py /usr/local/bin/drioddesk-software
for name in androix-software androix-deb-installer; do
    printf '#!/bin/sh\nexec /usr/local/bin/drioddesk-software "$@"\n' > "/usr/local/bin/$name"
    chmod 755 "/usr/local/bin/$name"
done
APPS=/usr/local/share/applications
cat > "$APPS/androix-software.desktop" <<'STORE'
[Desktop Entry]
Type=Application
Name=Debian Packages
Exec=/usr/local/bin/drioddesk-software
Icon=synaptic
Categories=System;PackageManager;
STORE
# Retain Debian's AppStream ID, D-Bus activation and action handlers.
sed -e 's/^Name=Software$/Name=Debian Software/' -e '/^NoDisplay=true$/d' \
    /usr/share/applications/org.gnome.Software.desktop > "$APPS/org.gnome.Software.desktop"
grep -q '^Exec=gnome-software' "$APPS/org.gnome.Software.desktop"
cat > "$APPS/gnome-software-local-file-packagekit.desktop" <<'DEB'
[Desktop Entry]
Type=Application
NoDisplay=true
Name=Debian Package Installer
Exec=/usr/local/bin/drioddesk-software %f
MimeType=application/vnd.debian.binary-package;application/x-deb;
DEB
update-desktop-database "$APPS" || true
python3 -c 'from gi.repository import Gio; import pty, termios, zipfile, hashlib; assert hasattr(hashlib, "file_digest")'
test -x /usr/bin/curl
test -s "$GRID/extension.js"
test -x /usr/local/bin/androix-steam
