#!/bin/bash
set -eu
if [ "${ANDROIX_PROOT:-0}" != 1 ]; then
    # Only the foreground unlock helper reads the private service pipe.
    timeout 15 python3 -I /run/androix/unlock-keyring.py || echo 'Keyring auto-unlock unavailable.'
fi
exec </dev/null
# The camera portal discovers PipeWire at startup. Keep PulseAudio in
# charge of playback and microphones in every backend, including PRoot.
if [ -f /run/androix/media-session ] && command -v pipewire >/dev/null && command -v wireplumber >/dev/null; then
    if ! timeout 2 pw-cli info 0 >/dev/null 2>&1; then
        pipewire > "$XDG_RUNTIME_DIR/droiddesk-pipewire.log" 2>&1 &
        for attempt in $(seq 1 20); do
            [ -S "$XDG_RUNTIME_DIR/pipewire-0" ] && break
            sleep .1
        done
        wireplumber > "$XDG_RUNTIME_DIR/droiddesk-wireplumber.log" 2>&1 &
    fi
    if [ -S "$XDG_RUNTIME_DIR/pipewire-0" ]; then
        export DROIDDESK_PIPEWIRE=1
        /usr/local/bin/droiddesk-video camera-service &
    fi
fi
# Prepare shortcuts before GNOME indexes them. Open X11 only after Mutter owns
# the display, so its startup reset cannot terminate the window watcher.
python3 /usr/local/lib/drioddesk/launchers.py --sync || echo 'Shortcut preparation failed.'
# A Droidspaces boot has logind, but "run" has no local login seat.
# Register per-application auth agents just as in a chroot.
if [ "${ANDROIX_PROOT:-0}" != 1 ]; then
    python3 /usr/local/lib/drioddesk/package-agent.py &
fi
/bin/bash /usr/local/lib/drioddesk/preferences.sh
printf '%s\n' "$DBUS_SESSION_BUS_ADDRESS" > "$XDG_RUNTIME_DIR/androix-session-bus"
python3 /run/androix/hardware.py || echo 'Hardware inventory configuration could not be updated.'
gnome-session --builtin --session=androix --autostart=/run/androix-autostart --disable-acceleration-check &
SESSION_PID=$!
trap 'kill "$SESSION_PID" 2>/dev/null || true' EXIT
for attempt in $(seq 1 90); do
    kill -0 "$SESSION_PID" 2>/dev/null || { wait "$SESSION_PID"; exit 1; }
    if gdbus call --session --timeout 2 --dest org.gnome.Shell --object-path /org/gnome/Shell \
        --method org.freedesktop.DBus.Properties.Get org.gnome.Shell ShellVersion >/dev/null 2>&1; then
        # A responding Shell can coexist with gnome-session-failed. Wait for the
        # required components to settle before declaring a usable session.
        sleep 5
        if pgrep -f '^/usr/libexec/gnome-session-failed|^gnome-session-failed' >/dev/null; then
            echo 'GNOME reported a fatal session-component failure.'
            [ "${ANDROIX_GPU_ACTIVE:-0}" != 1 ] || touch "$XDG_RUNTIME_DIR/androix-gpu-failed"
            exit 1
        fi
        touch "$XDG_RUNTIME_DIR/androix-gnome-ready"
        if [ "${ANDROIX_PROOT:-0}" = 1 ]; then
            # PRoot reports uid 0 to id, but /proc lists Android's app UID.
            # Ask this session's bus for the owner of the responding Shell.
            SHELL_PID=$(gdbus call --session --timeout 3 --dest org.freedesktop.DBus \
                --object-path /org/freedesktop/DBus \
                --method org.freedesktop.DBus.GetConnectionUnixProcessID org.gnome.Shell |
                sed -nE 's/^\(uint32 ([0-9]+),\)$/\1/p')
            [[ "$SHELL_PID" =~ ^[1-9][0-9]*$ ]] || { echo 'Could not identify PRoot GNOME Shell.'; exit 1; }
        else
            SHELL_PID=$(pgrep -u "$(id -u)" -x gnome-shell | head -1)
        fi
        break
    fi
    sleep 1
done
test -f "$XDG_RUNTIME_DIR/androix-gnome-ready" || { echo 'GNOME Shell did not become ready.'; exit 1; }
if [ -n "${DROIDDESK_PIPEWIRE:-}" ] && [ -x /usr/libexec/xdg-desktop-portal ]; then
    # Bookworm can activate the portal before the PipeWire monitor is ready.
    /usr/libexec/xdg-desktop-portal --replace > "$XDG_RUNTIME_DIR/droiddesk-portal.log" 2>&1 &
fi
python3 /usr/local/lib/drioddesk/launchers.py &
if [ -f /run/androix/media-session ] && [ -n "${PULSE_SERVER:-}" ]; then
    /usr/local/bin/droiddesk-video mic &
    /usr/local/bin/droiddesk-video volume &
fi
if [ -p /run/androix/terminal.in ]; then python3 /usr/local/lib/drioddesk/terminal.py & fi
(python3 /usr/local/lib/drioddesk/steam-install.py || echo ANDROIX_STEAM_FAILED) &
if [ "${ANDROIX_CONTAINER:-0}" != 1 ] || [ "$(cat /run/androix/container-files)" = on ]; then
    nautilus --new-window "$HOME" >/tmp/androix-files.log 2>&1 &
fi
INHIBITOR=
while kill -0 "$SESSION_PID" 2>/dev/null; do
    # Android and GNOME have independent idle timers. Hold a session-only
    # inhibitor while the visible app asks for it, leaving user settings alone.
    if [ -e /run/androix/awake ]; then
        if [ -z "$INHIBITOR" ] || ! kill -0 "$INHIBITOR" 2>/dev/null; then
            xset s off || true
            gnome-session-inhibit --app-id dev.androix.app --reason 'Keep screen awake' --inhibit idle --inhibit-only &
            INHIBITOR=$!
        fi
    elif [ -n "$INHIBITOR" ]; then
        kill "$INHIBITOR" 2>/dev/null || true
        wait "$INHIBITOR" 2>/dev/null || true
        INHIBITOR=
        xset s default || true
    fi
    if [ "${ANDROIX_GPU_ACTIVE:-0}" = 1 ] && ! kill -0 "$SHELL_PID" 2>/dev/null; then
        echo 'GPU compositor exited; recovering with software rendering.'
        touch "$XDG_RUNTIME_DIR/androix-gpu-failed"
        exit 79
    fi
    if pgrep -f '^/usr/libexec/gnome-session-failed|^gnome-session-failed' >/dev/null; then
        echo 'GNOME session failed after startup.'
        [ "${ANDROIX_GPU_ACTIVE:-0}" != 1 ] || touch "$XDG_RUNTIME_DIR/androix-gpu-failed"
        exit 1
    fi
    sleep 3
done
wait "$SESSION_PID"
