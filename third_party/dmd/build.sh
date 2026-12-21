#!/bin/sh
# Build on ARM64 Debian 13 with git, make, gcc, libc6-dev, pkg-config, libdrm-dev, libva-dev.
set -eu
revision=4776d36d80a7f330e4461c5feb882cfa4237c6c3
test "$(uname -m)" = aarch64
dest="$PWD/msm_drm_drv_video.so"
patchdir=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
git init -q
git fetch --depth 1 https://github.com/Re-s/droidspaces-media-decode.git "$revision"
test "$(git rev-parse FETCH_HEAD)" = "$revision"
git archive FETCH_HEAD:vaapi-driver Makefile src | tar -xf -
test "$(git hash-object src/v4l2_backend.c)" = 862712c1c6c18f11a66298da5dcde1cac7675c5c
# This exact block is the Nabu vendor CID table and SECONDARY mode request.
# Taro reuses the private controls for different purposes, including metadata.
sed -i '496,566c\    /* Modified by DroidDesk for Taro. Use standard format negotiation only. */' src/v4l2_backend.c
test "$(git hash-object src/decode.c)" = b16b90cdb39d9aaff7a435a8368b1e3d3f7a3e56
sed -i -f "$patchdir/taro-vp9.sed" src/decode.c
make -j4 BUILD_ID=4776d36d-droiddesk-taro2
strip --strip-unneeded -o "$dest" build/msm_drm_drv_video.so
