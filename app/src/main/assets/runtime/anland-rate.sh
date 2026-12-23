#!/system/bin/sh
# Separate from the private Droidspaces namespace where cmd is masked.
# Android owns the display. Never change the user's peak or resolution.
set -eu
CONTROL=$1
RATE=$2
case "$RATE" in ''|*[!0-9]*) exit 1;; esac
[ "$RATE" -ge 60 ] && [ "$RATE" -le 240 ] || exit 1
android_user=$(am get-current-user)
case "$android_user" in ''|*[!0-9]*) exit 1;; esac
active=0
read_minimum() { settings --user "$android_user" get system min_refresh_rate; }
restore() {
    if [ "$active" = 1 ] && [ "$(read_minimum)" = "$RATE.0" ]; then
        if [ "$old" = null ]; then
            settings --user "$android_user" delete system min_refresh_rate >/dev/null
        else
            settings --user "$android_user" put system min_refresh_rate "$old"
        fi
    fi
    active=0
}
trap restore EXIT
trap 'exit 0' HUP INT TERM
last=
misses=0
while [ ! -f "$CONTROL/stop" ] && [ ! -f "$CONTROL/release-refresh" ]; do
    now=$(cat "$CONTROL/heartbeat") || break
    if [ "$last" = "$now" ]; then misses=$((misses + 1)); else misses=0; fi
    [ "$misses" -lt 6 ] || break
    last=$now
    if dumpsys window displays | grep -Eq 'mCurrentFocus=.* (u[0-9]+ )?com\.anland\.consumer/com\.anland\.consumer\.(MainActivity|SecondaryActivity)'; then
        if [ "$active" = 0 ]; then
            old=$(read_minimum)
            case "$old" in null) ;; ''|*[!0-9.]*) exit 0;; esac
            [ "$old" = null ] || [ "${old%%.*}" -lt "$RATE" ] || exit 0
            active=1
            settings --user "$android_user" put system min_refresh_rate "$RATE.0"
        elif [ "$(read_minimum)" != "$RATE.0" ]; then
            active=0
            exit 0
        fi
    elif [ "$active" = 1 ]; then
        restore
    fi
    # Give an already requested rate time to settle before GNOME imports
    # its first display. Keep the normal heartbeat cadence while waiting.
    if [ "$active" = 0 ] && [ -e "$CONTROL/waiting-for-anland" ]; then
        ticks=0
        while [ "$ticks" -lt 10 ] && [ -e "$CONTROL/waiting-for-anland" ] &&
                [ ! -e "$CONTROL/stop" ] && [ ! -e "$CONTROL/release-refresh" ]; do
            sleep .2
            ticks=$((ticks + 1))
        done
    else
        sleep 2
    fi
done
