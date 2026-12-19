#!/bin/bash
set -euo pipefail
umask 022
# One set of managed files for new installations and existing workspaces.
# Desktop power/USB/logind services belong to Android. GNOME's stock required
# component list turns their absence into the unrecoverable-session screen.
install -d -m 755 /usr/local/share/gnome-session/sessions
install -d -m 755 /usr/local/share/applications
if grep -qx 'Exec=/usr/local/bin/droiddesk-video youtube' /usr/local/share/applications/droiddesk-youtube.desktop 2>/dev/null; then
    rm -f /usr/local/share/applications/droiddesk-youtube.desktop
fi
install -D -m 755 /run/androix/video.py /usr/local/bin/droiddesk-video
cat > /usr/local/share/applications/droiddesk-player.desktop <<'PLAYER'
[Desktop Entry]
Type=Application
Name=DroidDesk Player
Exec=/usr/local/bin/droiddesk-video play %f
Icon=multimedia-video-player
Categories=AudioVideo;Player;
MimeType=video/mp4;video/webm;video/x-matroska;video/3gpp;
Actions=Export;

[Desktop Action Export]
Name=Export H.264 video
Exec=/usr/local/bin/droiddesk-video convert
PLAYER
cat > /usr/local/share/applications/droiddesk-export.desktop <<'EXPORT'
[Desktop Entry]
Type=Application
Name=Export Video
Exec=/usr/local/bin/droiddesk-video convert %f
Icon=video-x-generic
Categories=AudioVideo;Video;
EXPORT
cat > /usr/local/share/applications/droiddesk-camera.desktop <<'CAMERA'
[Desktop Entry]
Type=Application
Name=Phone Camera
Exec=/usr/local/bin/droiddesk-video camera --preview
Icon=camera-web
Categories=AudioVideo;Video;
CAMERA
update-desktop-database /usr/local/share/applications || true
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
cat > "$GRID/stylesheet.css" <<'STYLE'
/* Reserve space for app names independently of icon texture size. */
.droiddesk-grid .app-well-app .overview-icon.overview-icon-with-label {
    padding: 4px;
    min-width: 100px;
    font-size: 12px;
}
.droiddesk-grid .app-well-app .overview-icon.overview-icon-with-label > StBoxLayout {
    spacing: 3px;
}
.droiddesk-grid .app-well-app .overview-icon.overview-icon-with-label StLabel {
    max-height: 32px;
}
STYLE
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
install -D -m 644 /run/androix/electron.py /usr/local/lib/drioddesk/electron.py
install -D -m 644 /run/androix/window_fit.py /usr/local/lib/drioddesk/window_fit.py
cat > /usr/local/bin/droiddesk-telegram <<'TELEGRAM'
#!/bin/sh
# Qt otherwise doubles the window minimum size on GNOME's 2x phone display.
unset MESA_LOADER_DRIVER_OVERRIDE VK_ICD_FILENAMES VK_DRIVER_FILES TU_DEBUG MESA_VK_WSI_DEBUG LIBGL_KOPPER_DRI2 LIBGL_KOPPER_DISABLE ZINK_DESCRIPTORS glx_extension_override vblank_mode
export QT_AUTO_SCREEN_SCALE_FACTOR=0 QT_ENABLE_HIGHDPI_SCALING=0 QT_SCALE_FACTOR=1 QT_FONT_DPI=96
export QT_QPA_PLATFORM=xcb QT_X11_NO_MITSHM=1 QT_OPENGL=software QT_QUICK_BACKEND=software
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LP_NUM_THREADS=3
exec "$@"
TELEGRAM
chmod 755 /usr/local/bin/droiddesk-telegram
install -D -m 755 /run/androix/package-agent.py /usr/local/lib/drioddesk/package-agent.py
# Reapply the managed package policy on upgrades and repairs as well as
# fresh installs. Do not reload polkit when the policy is unchanged.
install -d -m 755 /etc/polkit-1/rules.d
RULE=/etc/polkit-1/rules.d/49-androix-packages.rules
TEMP_RULE=$(mktemp /etc/polkit-1/rules.d/.androix.XXXXXX)
cat > "$TEMP_RULE" <<'RULES'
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
chmod 644 "$TEMP_RULE"
if cmp -s "$TEMP_RULE" "$RULE"; then
    rm -f "$TEMP_RULE"
else
    mv -f "$TEMP_RULE" "$RULE"
fi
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
