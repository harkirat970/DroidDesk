#!/bin/bash
# Run as the desktop account, with only the decoder already passed by Droidspaces.
set -euo pipefail
[[ $EUID == 1000 && -c /dev/video32 && -r /dev/video32 && -w /dev/video32 ]]
[[ -c /dev/dri/renderD128 && -r /dev/dma_heap/system ]]
export LIBVA_DRIVER_NAME=msm_drm LIBVA_DRIVERS_PATH=/usr/local/lib/droiddesk-vaapi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
ff=(ffmpeg -nostdin -v error -xerror)
for codec in libx264 libvpx-vp9; do
    options=(-preset ultrafast)
    if [[ $codec == libvpx-vp9 ]]; then options=(-deadline realtime -cpu-used 8); fi
    "${ff[@]}" -f lavfi -i testsrc2=size=640x360:rate=30 -frames:v 12 -c:v "$codec" "${options[@]}" "$codec.mkv"
    "${ff[@]}" -i "$codec.mkv" -pix_fmt nv12 -f framehash "$codec.sw"
    "${ff[@]}" -hwaccel vaapi -hwaccel_device /dev/dri/renderD128 -hwaccel_output_format vaapi \
        -i "$codec.mkv" -vf hwdownload,format=nv12 -f framehash "$codec.hw"
    [[ $(grep -c '^0,' "$codec.hw") == 12 ]]
    cmp -s "$codec.sw" "$codec.hw"
done
