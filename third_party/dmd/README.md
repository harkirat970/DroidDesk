# Taro video decoding

[Re-s/droidspaces-media-decode](https://github.com/Re-s/droidspaces-media-decode/tree/4776d36d80a7f330e4461c5feb882cfa4237c6c3/vaapi-driver) supplies the VA-API driver, distributed under the [Apache License 2.0](../../app/src/main/assets/licenses/DroidspacesMediaDecode.txt). DroidDesk removes the Nabu-specific private control writes in `v4l2_backend.c`. The Taro kernel assigns different meanings to those IDs and can reject capture while waiting for a metadata stream.

The Taro decoder accepts hidden VP9 profile 0 reference frames but produces no display buffer for them. Waiting for these buffers on surface reuse caused multi-second stalls. [The patch](taro-vp9.sed) sends those frames to the decoder and preserves input sequence numbers while tracking only visible output. The build checks both source files against the pinned Git revision before applying edits.

Run `sh build.sh` on ARM64 Debian 13 with the dependencies listed in the script. Copy the resulting `msm_drm_drv_video.so` to `app/src/main/assets/runtime/taro-vaapi.so` before building the APK. The packaged binary has SHA-256 `93533ffae1d0c7fb9ce101b36f060154eb30e86b95fccec36911a8ec8d399bdd`.

The plugin resides in a separate directory. DroidDesk selects it for a Taro Debian 13 Droidspaces session only after 12 H.264 and 48 VP9 NV12 output frames match the software reference. The image's original driver stays in place.

## Regenerate the VP9 test clip

Run this in a temporary directory with FFmpeg and libvpx. Copy the resulting WebM into `app/src/main/assets/runtime/`. Verify that the trace includes at least one `show_frame` value of zero.

```sh
for pass in 1 2; do
    ffmpeg -v error -f lavfi -i testsrc2=size=320x180:rate=30 -frames:v 48 \
        -c:v libvpx-vp9 -deadline good -cpu-used 4 -lag-in-frames 16 -auto-alt-ref 1 \
        -pass "$pass" -passlogfile dd-alt -b:v 300k -y vp9-altref.webm
done
ffmpeg -i vp9-altref.webm -c copy -bsf:v vp9_superframe_split,trace_headers -f null - 2>&1 | grep ' show_frame .* = 0'
```
