#!/bin/bash
# Trixie only. Called inside its root before boot, with no Android paths exposed.
set -eu
grep -q '^13' /etc/debian_version
test -x /usr/local/bin/start-desktop-session
base=/run/androix
# Wine requests 240 frames, which PipeWire can round down to 128. A 512
# frame minimum gives FEX games time to refill under CPU/GPU load. Leave
# native desktop apps and the user's own PipeWire configuration alone.
install -d -m 755 /etc/pipewire/pipewire-pulse.conf.d
cat > /etc/pipewire/pipewire-pulse.conf.d/70-droiddesk-wine.conf <<'PULSE'
pulse.rules = [
    {
        matches = [
            { application.process.binary = "wine-preloader" }
            { application.process.binary = "wine64-preloader" }
        ]
        actions = {
            update-props = {
                pulse.min.req = 512/48000
                pulse.min.quantum = 512/48000
            }
        }
    }
]
PULSE
# Droidspaces may outlive both the Android service and its su process.
# Install this before systemd boots, including on existing Trixie desktops.
if [[ -v DROIDDESK_PLATFORM ]]; then
    units=/etc/systemd/system
    install -d "$units/multi-user.target.wants"
    cat > "$units/droiddesk-session.service" <<'UNIT'
[Unit]
Description=Stop the DroidDesk container when Android ends its session
ConditionPathExists=/run/androix/container-watchdog.sh
After=local-fs.target
Before=desktop-session.service
[Service]
ExecStart=/bin/bash /run/androix/container-watchdog.sh anland
Restart=on-failure
RestartSec=2
[Install]
WantedBy=multi-user.target
UNIT
    ln -sfn ../droiddesk-session.service "$units/multi-user.target.wants/droiddesk-session.service"
fi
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
install -m 644 "$base/launchers.py" "$base/electron.py" /usr/local/lib/drioddesk/
# Put temporary launchers ahead of packaged entries for the desktop user only.
# Don't modify installed packages or add a user-writable directory to root's PATH.
cat > /etc/profile.d/droiddesk-launchers.sh <<'PROFILE'
if [ "$(id -u)" = 1000 ] && [ "${XDG_RUNTIME_DIR:-}" = /run/user/1000 ]; then
    dd_launchers=$XDG_RUNTIME_DIR/drioddesk
    export DROIDDESK_ANLAND_LAUNCHERS=1
    case ":${XDG_DATA_DIRS:-}:" in
        *:"$dd_launchers":*) ;;
        *) export XDG_DATA_DIRS="$dd_launchers:${XDG_DATA_DIRS:-/usr/local/share:/usr/share}" ;;
    esac
    case ":$PATH:" in
        *:"$dd_launchers/bin":*) ;;
        *) export PATH="$dd_launchers/bin:$PATH" ;;
    esac
    if [ ! -d "$dd_launchers/bin" ]; then
        /usr/bin/python3 -E -s /usr/local/lib/drioddesk/launchers.py --sync || echo 'Could not prepare app shortcuts.' >&2
    fi
    unset dd_launchers
fi
PROFILE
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
# Keep the image driver intact. The Taro build avoids the older Nabu-specific
# controls that turn on an unserved metadata queue on Snapdragon 8+ Gen 1.
va=/usr/local/lib/droiddesk-vaapi
install -d -m 755 "$va"
install -m 644 "$base/taro-vaapi.so" "$va/msm_drm_drv_video.so"
install -m 755 "$base/anland-video.sh" "$va/probe"
install -m 644 "$base/vp9-altref.webm" "$va/vp9-altref.webm"
# Remove the experimental compositor-only override on upgraded test installs.
rm -f /etc/systemd/user/org.gnome.Shell@wayland.service.d/90-droiddesk.conf
dropin=/etc/systemd/system/desktop-session.service.d
if [[ -v DROIDDESK_PLATFORM ]]; then
    install -d -m 755 "$dropin"
    cat > "$dropin/90-droiddesk.conf" <<'UNIT'
[Service]
ExecStartPre=/bin/bash -c 'if [ -e /run/androix/waiting-for-anland ]; then for i in {1..200}; do [ -e /run/androix/waiting-for-anland ] || break; [ ! -e /run/androix/stop ] || exit 0; sleep .1; done; sleep 1; fi'
UNIT
fi
if [[ ${DROIDDESK_PLATFORM:-} == taro ]]; then
    touch "$va/taro"
else
    rm -f "$va/taro"
fi
# The desktop starts via bash -lc. Cache only inside the current user's runtime
# directory. A failed or timed-out probe must never keep GNOME from starting.
cat > /etc/profile.d/droiddesk-video.sh <<'PROFILE'
if [ "$(id -u)" = 1000 ] && [ -f /usr/local/lib/droiddesk-vaapi/taro ] && [ -d /run/user/1000 ]; then
    dd_status=/run/user/1000/droiddesk-vaapi
    # The initial desktop can be up before apt has installed FFmpeg.
    # Leave this session eligible to probe as soon as the package is ready.
    if [ ! -f "$dd_status" ] && [ -x /usr/bin/ffmpeg ]; then
        if timeout -k 1 8 /usr/local/lib/droiddesk-vaapi/probe >"$dd_status.log" 2>&1; then
            echo hardware >"$dd_status"
        else
            echo software >"$dd_status"
        fi
    fi
    if [ -f "$dd_status" ] && grep -qx hardware "$dd_status"; then
        export LIBVA_DRIVER_NAME=msm_drm LIBVA_DRIVERS_PATH=/usr/local/lib/droiddesk-vaapi
    fi
    unset dd_status
fi
PROFILE
# Keep Chrome's IME and GBM setup. Handle both a fresh image and upgrades
# from the software workaround without accumulating flags across launches.
chrome=/usr/local/bin/google-chrome
if ! grep -q '^# DroidDesk decoder' "$chrome"; then
    sed -i -E \
        -e '/^enabled_keys=\(AcceleratedVideo(Decoder AcceleratedVideoDecodeLinuxGL AcceleratedVideoEncoder|Encoder WebRtcPipeWireCamera)\)$/c\
# DroidDesk decoder\
. /etc/profile.d/droiddesk-video.sh\
enabled_keys=(AcceleratedVideoEncoder WebRtcPipeWireCamera)\
if [[ ${LIBVA_DRIVERS_PATH:-} == /usr/local/lib/droiddesk-vaapi ]]; then\
    enabled_keys=(AcceleratedVideoDecoder AcceleratedVideoDecodeLinuxGL "${enabled_keys[@]}")\
fi' \
        -e '/^defaults=\((--disable-accelerated-video-decode --video-threads=4( --disable-gpu-memory-buffer-video-frames --enable-zero-copy)?)?\)$/c\
if [[ ${LIBVA_DRIVERS_PATH:-} == /usr/local/lib/droiddesk-vaapi ]]; then\
    defaults=(--hardware-video-device-path=/dev/dri/renderD128 --enable-zero-copy)\
else\
    defaults=(--disable-accelerated-video-decode --video-threads=4 --disable-gpu-memory-buffer-video-frames --enable-zero-copy)\
fi' "$chrome"
fi
# The image's desktop files point directly to /opt and skip its own wrapper.
for f in /usr/share/applications/google-chrome.desktop /usr/share/applications/com.google.Chrome.desktop; do
    if [ -f "$f" ]; then
        sed -i -E 's@^Exec=(/usr/bin/|/opt/google/chrome/)google-chrome(-stable)?( |$)@Exec=/usr/local/bin/google-chrome\3@' "$f"
    fi
done
