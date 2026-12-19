#!/bin/bash
set -eu
cd "$HOME"
mkdir -p ~/.config
. /etc/profile.d/droiddesk-launchers.sh
dbus-update-activation-environment --systemd PATH XDG_DATA_DIRS 2>/dev/null || true
/usr/bin/python3 -E -s /usr/local/lib/drioddesk/launchers.py &
# Session bus and PipeWire sockets become ready independently of the broker.
for i in {1..100}; do
    gdbus call --session --dest org.freedesktop.DBus --object-path /org/freedesktop/DBus \
        --method org.freedesktop.DBus.NameHasOwner org.gnome.Shell 2>/dev/null | grep -q true && break
    sleep 1
done
if [ ! -f ~/.config/droiddesk-grid-v1 ]; then
    gsettings set org.gnome.desktop.wm.preferences button-layout ':minimize,maximize,close'
    gnome-extensions enable phone-grid@droiddesk && touch ~/.config/droiddesk-grid-v1
fi
python3 /run/androix/anland-scale.py &
for n in {1..30}; do
    if pactl list short sources 2>/dev/null | grep -q anland-mic; then
        case "$(pactl get-default-source)" in
            *.monitor|'') pactl set-default-source anland-mic ;;
        esac
        break
    fi
    sleep 1
done
if [ "$(cat /run/androix/steam-option)" = on ]; then
    python3 -I /usr/local/lib/drioddesk/steam-install.py || echo ANDROIX_STEAM_FAILED
fi
wait
