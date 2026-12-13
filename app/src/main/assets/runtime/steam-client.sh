#!/bin/bash
set -eu
# Resolve only Steam's own unversioned ARM64 FFmpeg libraries. A program
# linked to a newer ABI must never pick up a renamed Debian system library.
if [ "$(id -u)" = 0 ] && [ "${ANDROIX_PROOT:-0}" != 1 ]; then echo 'Run androix-steam as your desktop user.' >&2; exit 1; fi
base="$HOME/.local/share/Steam"
[ -d "$base/steamrtarm64" ] || base="$HOME/.steam/steam"
lib="$base/steamrtarm64"
if [ -d "$lib" ]; then
    cache="${XDG_RUNTIME_DIR:?Start a desktop session first}/androix-steam"
    install -d -m 700 "$cache"
    for name in libavutil libavcodec; do
        file="$lib/$name.so"
        [ -f "$file" ] || continue
        LC_ALL=C readelf -h "$file" | grep -q 'Machine:.*AArch64' || continue
        soname=$(LC_ALL=C readelf -d "$file" | sed -n 's/.*(SONAME).*\[\([^]]*\)\].*/\1/p')
        [[ "$soname" =~ ^${name}\.so\.[0-9]+$ ]] || continue
        [ ! -e "$lib/$soname" ] || continue
        ln -sfnT "$file" "$cache/$soname"
        echo "Steam runtime: $soname"
    done
    export LD_LIBRARY_PATH="$cache${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
fi
if [ "${1:-}" = --check ]; then
    [ -x "$lib/steam" ] || { echo 'ARM64 Steam client not found.'; exit 1; }
    exit 0
fi
if [ -x "$lib/steam" ]; then
    # Steam's SDL3 web helper can crash in Mesa GLX on the embedded X server.
    # Limit these overrides to this client, leaving the desktop on Turnip.
    export SDL_VIDEO_FORCE_EGL=1 SDL_VIDEO_X11_FORCE_EGL=1
    export SDL_RENDER_DRIVER=software SDL_FRAMEBUFFER_ACCELERATION=0
    cd "$lib"
    client=("$lib/steam")
    if [ "$(id -u)" != 0 ] && [ "${ANDROIX_PROOT:-0}" != 1 ]; then
        client=(/usr/bin/python3 -I /usr/local/lib/drioddesk/proton.py --client "$base")
    fi
    # Valve returns 42 after installing an update. Retry the fresh binary,
    # but never leave a broken update restarting forever.
    for attempt in 1 2 3; do
        status=0
        "${client[@]}" -cef-disable-gpu "$@" || status=$?
        [ "$status" = 42 ] || exit "$status"
    done
    echo 'Steam requested repeated updates. Check logs/bootstrap_log.txt.' >&2
    exit 42
fi
if command -v steam >/dev/null; then exec steam "$@"; fi
if [ -x "$base/steam.sh" ]; then exec "$base/steam.sh" "$@"; fi
echo 'Install the Steam client first.' >&2
exit 1
