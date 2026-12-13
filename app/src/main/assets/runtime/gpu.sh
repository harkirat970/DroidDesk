#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
[ "$(dpkg --print-architecture)" = arm64 ] || { echo 'This Turnip build supports ARM64 only.'; exit 1; }
[ "$(. /etc/os-release; printf '%s' "$VERSION_CODENAME")" = bookworm ] || { echo 'This graphics package set is for Debian Bookworm.'; exit 1; }
# Upgrade the GL/EGL stack as one signed Debian package set. Mesa 22's Zink
# can pass a tiny GL test yet crash GNOME during swapchain/viewport changes.
printf 'deb [signed-by=/usr/share/keyrings/debian-archive-keyring.gpg] https://deb.debian.org/debian bookworm-backports main\n' > /etc/apt/sources.list.d/androix-graphics.list
apt-get -o Acquire::Retries=3 update
apt-get -o Acquire::Retries=3 -y --no-install-recommends -t bookworm-backports install \
    libgl1-mesa-dri libegl-mesa0 libglx-mesa0 libgbm1 mesa-vulkan-drivers
apt-get -o Acquire::Retries=3 -y --no-install-recommends install \
    ca-certificates curl unzip libvulkan1 mesa-vulkan-drivers mesa-utils vulkan-tools glmark2 \
    libdrm2 libwayland-client0 libxcb-dri3-0 libxcb-present0 libxcb-randr0 libxcb-shm0 libxcb-sync1 libxcb-xfixes0 libzstd1
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
echo 'Downloading the pinned ARM64 Linux Turnip driver.'
curl --fail --location --proto '=https' --tlsv1.2 --retry 3 --connect-timeout 30 --max-time 600 \
    https://github.com/MatrixhKa/mesa-turnip/releases/download/24.1.0/mesa-turnip-kgsl-24.1.0-devel.zip -o "$WORK/driver.zip"
printf '306cc26003eb4f86b7abff3f3b390b799173976a840192c1b6add15e0bc2a409  %s\n' "$WORK/driver.zip" | sha256sum --check --status
unzip -p "$WORK/driver.zip" libvulkan_freedreno.so > "$WORK/libvulkan_freedreno.so"
install -d -m 755 /opt/androix-gpu
if [ -f /opt/androix-gpu/libvulkan_freedreno.so ] && ! cmp -s "$WORK/libvulkan_freedreno.so" /opt/androix-gpu/libvulkan_freedreno.so; then
    install -d -m 755 /opt/androix-gpu/previous
    install -m 644 /opt/androix-gpu/libvulkan_freedreno.so /opt/androix-gpu/previous/library.so
    install -m 644 /opt/androix-gpu/turnip-v1 /opt/androix-gpu/previous/description
fi
install -m 644 "$WORK/libvulkan_freedreno.so" /opt/androix-gpu/libvulkan_freedreno.so
cat > /opt/androix-gpu/freedreno_icd.aarch64.json <<'ICD'
{"file_format_version":"1.0.0","ICD":{"api_version":"1.3.0","library_path":"/opt/androix-gpu/libvulkan_freedreno.so"}}
ICD
chmod 644 /opt/androix-gpu/freedreno_icd.aarch64.json
printf 'Turnip 24.1.0 KGSL; SHA-256 verified; installed separately from Debian Mesa.\n' > /opt/androix-gpu/turnip-v1
dpkg-query -W libgl1-mesa-dri libegl-mesa0 libglx-mesa0
touch /opt/androix-gpu/graphics-v2
echo 'Driver installed. Hardware acceleration is checked when GNOME starts.'
echo ANDROIX_GPU_COMPLETE
