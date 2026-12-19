# Taro video decoding

[Re-s/droidspaces-media-decode](https://github.com/Re-s/droidspaces-media-decode/tree/4776d36d80a7f330e4461c5feb882cfa4237c6c3/vaapi-driver) supplies the VA-API driver, distributed under the [Apache License 2.0](../../app/src/main/assets/licenses/DroidspacesMediaDecode.txt). DroidDesk removes the Nabu-specific private control writes in `v4l2_backend.c`. The Taro kernel assigns different meanings to those IDs and can reject capture while waiting for a metadata stream.

Run `sh build.sh` on ARM64 Debian 13 with the dependencies listed in the script. Copy the resulting `msm_drm_drv_video.so` to `app/src/main/assets/runtime/taro-vaapi.so` before building the APK. The packaged binary has SHA-256 `6d218e3e3880ea645da633f56dd8526579b156b66cb81fb34581408adbe03e97`.

The plugin resides in a separate directory. DroidDesk selects it for a Taro Debian 13 Droidspaces session only after the desktop user can decode both sample clips and match all 24 NV12 frames. No device permissions are changed for this test. The image's original driver stays in place.
