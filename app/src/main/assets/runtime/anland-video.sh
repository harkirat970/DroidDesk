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
check_clip() {
    local clip=$1 frames=$2
    "${ff[@]}" -i "$clip" -pix_fmt nv12 -f framehash reference
    "${ff[@]}" -hwaccel vaapi -hwaccel_device /dev/dri/renderD128 -hwaccel_output_format vaapi \
        -i "$clip" -vf hwdownload,format=nv12 -f framehash decoded
    [[ $(grep -c '^0,' decoded) == "$frames" ]]
    cmp -s reference decoded
    rm -f reference decoded
}
"${ff[@]}" -f lavfi -i testsrc2=size=640x360:rate=30 -frames:v 12 -c:v libx264 -preset ultrafast avc.mkv
check_clip avc.mkv 12
# Two-pass VP9 includes invisible references. A short real-time encode does
# not exercise the surface reuse that used to stall 4K YouTube playback.
check_clip "$LIBVA_DRIVERS_PATH/vp9-altref.webm" 48
