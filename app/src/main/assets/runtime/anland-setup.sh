#!/bin/bash
# Trixie only. Called inside its root before boot, with no Android paths exposed.
set -eu
grep -q '^13' /etc/debian_version
test -x /usr/local/bin/start-desktop-session
base=/run/androix
ext=/usr/share/gnome-shell/extensions/phone-grid@droiddesk
install -d -m 755 "$ext" /usr/local/lib/drioddesk /usr/local/bin
install -m 644 "$base/grid48.js" "$ext/extension.js"
printf '%s\n' '{"uuid":"phone-grid@droiddesk","name":"DroidDesk phone layout","description":"Size the app grid for a phone","shell-version":["48"]}' > "$ext/metadata.json"
cat > "$ext/stylesheet.css" <<'CSS'
.icon-grid .overview-tile { padding: 4px; }
.icon-grid .overview-tile .overview-icon { icon-size: 48px; }
.icon-grid .overview-tile .overview-icon .app-grid-running-dot { margin-bottom: 1px; }
.icon-grid .overview-tile .overview-icon StLabel { font-size: 11pt; }
CSS
install -m 755 "$base/steam-client.sh" /usr/local/bin/androix-steam
install -m 755 "$base/proton.py" "$base/steam-install.py" /usr/local/lib/drioddesk/
# Repaint the entire composited target. Old producer buffers sometimes contain
# an unrelated frame. Use Mesa GL for GTK and Chrome on these KGSL drivers.
sed -i '/^# DroidDesk graphics$/,/^# End DroidDesk graphics$/d' /etc/environment
cat >> /etc/environment <<'ENV'
# DroidDesk graphics
CLUTTER_PAINT=disable-clipped-redraws
GSK_RENDERER=ngl
GDK_DISABLE=dmabuf
DMD_VULKAN=off
# End DroidDesk graphics
ENV
# Keep the image's launcher, IME setup and GBM shims. Force the correct RGB
# upload path for YUV video while retaining GPU compositing.
if grep -q '^enabled_keys=(AcceleratedVideoDecoder ' /usr/local/bin/google-chrome; then
    sed -i -e 's/^enabled_keys=(AcceleratedVideoDecoder AcceleratedVideoDecodeLinuxGL AcceleratedVideoEncoder)/enabled_keys=(AcceleratedVideoEncoder WebRtcPipeWireCamera)/' \
        -e 's/^defaults=()$/defaults=(--disable-accelerated-video-decode --video-threads=4)/' /usr/local/bin/google-chrome
fi
# Keep GPU compositing but avoid importing decoder YUV planes as RGB textures.
sed -i 's/^defaults=(--disable-accelerated-video-decode --video-threads=4)$/defaults=(--disable-accelerated-video-decode --video-threads=4 --disable-gpu-memory-buffer-video-frames --enable-zero-copy)/' /usr/local/bin/google-chrome
# The image's desktop files point directly to /opt and skip its own wrapper.
for f in /usr/share/applications/google-chrome.desktop /usr/share/applications/com.google.Chrome.desktop; do
    if [ -f "$f" ]; then
        sed -i -E 's@^Exec=(/usr/bin/|/opt/google/chrome/)google-chrome(-stable)?( |$)@Exec=/usr/local/bin/google-chrome\3@' "$f"
    fi
done
