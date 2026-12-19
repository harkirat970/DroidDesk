#!/bin/bash
# Loaded by the desktop user, never install over a vendor VA driver.
droiddesk_video_driver() {
    [ -r /run/androix/media-session ] && [ -z "${LIBVA_DRIVER_NAME:-}" ] || return 0
    command -v gcc >/dev/null && command -v vainfo >/dev/null || return 0
    local drm=/dev/dri/renderD128 cache="$XDG_RUNTIME_DIR/droiddesk-va" source=/run/androix/va_android.c
    local -a options=()
    if [ -r "$drm" ] && [ -w "$drm" ]; then
        options=(--display drm --device "$drm")
        if timeout 4 vainfo "${options[@]}" 2>/dev/null | grep -q 'VAProfile'; then return 0; fi
    fi
    install -d -m 700 "$cache" || return 0
    local driver="$cache/droiddesk_drv_video.so"
    if ! cmp -s "$source" "$cache/build.c" || [ ! -f "$driver" ]; then
        gcc -shared -O2 -Wall -fPIC -Werror=incompatible-pointer-types -Wl,-z,relro,-z,now \
            -o "$driver.tmp" "$source" || return 0
        mv -f "$driver.tmp" "$driver" || return 0
        cp "$source" "$cache/build.c"
    fi
    if LIBVA_DRIVERS_PATH="$cache" LIBVA_DRIVER_NAME=droiddesk timeout 5 vainfo "${options[@]}" 2>/dev/null |
        grep -q 'VAProfileH264ConstrainedBaseline.*VAEntrypointEncSlice'; then
        export LIBVA_DRIVERS_PATH="$cache" LIBVA_DRIVER_NAME=droiddesk
        if [ "${#options[@]}" -gt 0 ]; then export DROIDDESK_VA_DRM=1; fi
        echo 'DroidDesk hardware H.264 encoder available through VA-API.'
    fi
}
droiddesk_video_driver
unset -f droiddesk_video_driver
