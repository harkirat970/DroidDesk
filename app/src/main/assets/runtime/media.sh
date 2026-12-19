#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive LC_ALL=C.UTF-8
if [ "$#" -eq 0 ] && [ -e /usr/share/androix/media-v1 ] && [ ! -e /usr/share/androix/media-v3 ] &&
   command -v gcc >/dev/null && command -v vainfo >/dev/null && [ -e /usr/include/va/va_backend.h ] &&
   command -v pipewire >/dev/null && command -v wireplumber >/dev/null &&
   [ -x /usr/libexec/xdg-desktop-portal ] && gst-inspect-1.0 pipewiresink >/dev/null 2>&1; then
    touch /usr/share/androix/media-v3
    echo ANDROIX_MEDIA_COMPLETE
    exit 0
fi
apt=(apt-get -o Acquire::Retries=2 -o Acquire::http::Timeout=25 -o DPkg::Lock::Timeout=30)
if [ "$#" -eq 0 ]; then
    "${apt[@]}" update
fi
# Keep Debian's existing FFmpeg ABI and the user's driver stack. Never
# remove a working package to satisfy a media or foreign-architecture install.
install_packages() {
    "${apt[@]}" -y --no-remove --no-install-recommends install "$@"
}
install_armhf() {
    local -a target=()
    if [ -s /etc/apt/sources.list.d/androix-graphics.list ]; then
        target=(-t bookworm-backports)
    fi
    install_packages "${target[@]}" --no-upgrade \
        libgl1:armhf libegl1:armhf libvulkan1:armhf libdrm2:armhf libgbm1:armhf \
        libglx-mesa0:armhf libegl-mesa0:armhf mesa-vulkan-drivers:armhf \
        libsdl2-2.0-0:armhf libudev1:armhf libcolord2:armhf libpulse0:armhf \
        libopenal1:armhf libasound2:armhf libcurl4:armhf libx11-6:armhf libxrandr2:armhf
}
if [ "${1:-}" = --armhf ]; then
    install_armhf
    exit 0
fi
echo 'Installing playback codecs, audio output and desktop client libraries…'
install_packages pipewire-bin wireplumber gstreamer1.0-pipewire xdg-desktop-portal xdg-desktop-portal-gtk \
    gcc libc6-dev libva-dev vainfo
install_packages \
    gstreamer1.0-alsa gstreamer1.0-pulseaudio gstreamer1.0-plugins-bad \
    gstreamer1.0-plugins-ugly gstreamer1.0-gl gstreamer1.0-x gstreamer1.0-tools \
    gstreamer1.0-plugins-base gstreamer1.0-plugins-good gstreamer1.0-libav \
    ffmpeg libasound2-plugins fonts-noto-color-emoji fonts-liberation2 \
    libgtk2.0-0 libibus-1.0-5 libva2 libvdpau1 libopenal1 libpulse0 libpipewire-0.3-0 \
    libnm0 libudev1 libxrandr2 libxi6 libxtst6 libxcomposite1 libxdamage1 libxrender1 \
    libxss1 libxkbcommon0 libnss3 libgl1 libgles2 libegl1 libvulkan1 libsdl2-2.0-0 \
    libgbm1 libdrm2 libcurl4 libcurl3-gnutls libatomic1 xdg-utils binutils
if dpkg --print-foreign-architectures | grep -qx armhf; then
    install_armhf
fi
install -d -m 755 /usr/share/androix /usr/local/bin
install -m 755 /run/androix/steam-client.sh /usr/local/bin/androix-steam
export GST_REGISTRY=/tmp/androix-codec-registry.bin
for element in avdec_h264 avdec_h265 avdec_aac opusdec vp9dec pulsesink ximagesink; do
    gst-inspect-1.0 "$element" >/dev/null || { echo "Missing GStreamer element: $element"; exit 1; }
done
gst-launch-1.0 -q videotestsrc num-buffers=4 ! videoconvert ! fakesink
gst-launch-1.0 -q audiotestsrc num-buffers=4 ! audioconvert ! fakesink
touch /usr/share/androix/media-v1 /usr/share/androix/media-v3
echo ANDROIX_MEDIA_COMPLETE
