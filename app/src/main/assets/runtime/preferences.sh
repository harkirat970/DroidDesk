#!/bin/bash
set -eu
if [ ! -f "$HOME/.config/drioddesk-packages-v1" ]; then
    mkdir -p "$HOME/.config"
    xdg-mime default gdebi.desktop application/vnd.debian.binary-package application/x-deb &&
        touch "$HOME/.config/drioddesk-packages-v1"
fi
# Seed useful launchers once, preserving subsequent user customizations.
if [ ! -f "$HOME/.config/androix-desktop-v1" ]; then
    mkdir -p "$HOME/.config"
    gsettings set org.gnome.shell favorite-apps "['firefox-esr.desktop', 'org.gnome.Nautilus.desktop', 'org.gnome.Software.desktop', 'org.gnome.Terminal.desktop', 'gdebi.desktop']"
    gsettings set org.gnome.desktop.wm.preferences button-layout 'appmenu:minimize,maximize,close'
    xdg-mime default gdebi.desktop application/vnd.debian.binary-package || true
    xdg-mime default firefox-esr.desktop x-scheme-handler/https || true
    touch "$HOME/.config/androix-desktop-v1"
fi
if [ ! -f "$HOME/.config/drioddesk-software-v1" ]; then
    python3 - <<'FAVORITES'
from gi.repository import Gio
shell = Gio.Settings.new('org.gnome.shell')
apps = shell.get_strv('favorite-apps')
store = 'org.gnome.Software.desktop'
apps = [store if app == 'androix-software.desktop' else app for app in apps]
if store not in apps:
    apps.append(store)
if not shell.set_strv('favorite-apps', list(dict.fromkeys(apps))):
    raise SystemExit('Could not pin Software')
Gio.Settings.sync()
FAVORITES
    touch "$HOME/.config/drioddesk-software-v1"
fi
# Earlier installs disabled animations during first-run setup. Undo that once,
# then respect later changes from GNOME's Accessibility settings.
if [ ! -f "$HOME/.config/androix-animations-v1" ]; then
    gsettings set org.gnome.desktop.interface enable-animations true
    touch "$HOME/.config/androix-animations-v1"
fi
# Shell can turn off all extensions after a failed startup. A first-run
# marker can't tell us whether the grid and Steam input hooks are active.
python3 /run/androix/hardware.py --app-grid || echo 'GNOME will use its standard app grid.'
if [ ! -f "$HOME/.config/androix-display-v2" ]; then
    python3 /run/androix/hardware.py --display-settings && touch "$HOME/.config/androix-display-v2" ||
        echo 'Could not migrate GTK display settings.'
fi
gsettings set org.gnome.desktop.a11y.applications screen-keyboard-enabled "$(cat /run/androix/keyboard 2>/dev/null || echo false)"
