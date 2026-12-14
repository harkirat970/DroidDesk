"""Build per-session shortcuts. Never edit vendor launchers or user profiles."""
from pathlib import Path
import os
import re
import shutil
from gi.repository import Gio, GLib

source = Path('/usr/share/applications')
overrides = Path(os.environ['XDG_RUNTIME_DIR']) / 'drioddesk/applications'
overrides.mkdir(parents=True, exist_ok=True)
code = Path('/usr/share/code/code')
known = {'code', 'code-insiders', 'codium', 'electron', 'discord', 'slack', 'obsidian',
         'chromium', 'chromium-browser', 'google-chrome', 'brave-browser', 'spotify'}


def transform(line):
    if not line.startswith('Exec=') or '--disable-gpu' in line:
        return line
    match = re.match(r'Exec=("[^"]+"|\S+)(.*)', line)
    if not match:
        return line
    binary, rest = match.groups()
    path = Path(binary.strip('"'))
    if path.name.lower() in ('telegram', 'telegram-desktop'):
        # Keep the GNOME compositor on the GPU. Qt's fullscreen player needs
        # a separate, stable GL context on this copy-based X11 server.
        return 'Exec=/usr/local/bin/droiddesk-telegram ' + binary + rest
    if not path.is_absolute():
        found = shutil.which(str(path))
        if not found:
            return line
        path = Path(found)
    base = path.resolve().parent
    plugins = base / 'plugins'
    if not plugins.is_dir() and base.name == 'bin':
        plugins = base.parent / 'plugins'
    mixed_gtk = ((plugins / 'platformthemes/libqgtk3.so').is_file() and
                 (plugins / 'platformthemes/libqgtk2.so').is_file() and
                 (plugins / 'styles/libqgtk2style.so').is_file())
    if mixed_gtk or path.name.lower() == 'prismlauncher':
        # Keep GTK 2 and GTK 3 out of the same process. The setup wizard
        # otherwise gets taller than a phone display at automatic 2x scale.
        scale = ' QT_AUTO_SCREEN_SCALE_FACTOR=0 QT_SCALE_FACTOR=1.25 QT_FONT_DPI=96' if path.name.lower() == 'prismlauncher' else ''
        return 'Exec=/usr/bin/env QT_QPA_PLATFORMTHEME=gtk2 QT_STYLE_OVERRIDE=Fusion' + scale + ' ' + binary + rest
    if path.name.lower() in ('google-chrome', 'google-chrome-stable', 'chromium', 'chromium-browser'):
        return 'Exec=/usr/bin/env PULSE_LATENCY_MSEC=80 ' + binary + ' --disable-gpu --audio-buffer-size=2048' + rest
    if path.name.lower() not in known and not ((base / 'resources.pak').exists() and
            ((base / 'chrome-sandbox').exists() or (base / 'resources/app.asar').exists())):
        return line
    return 'Exec=' + binary + ' --disable-gpu' + rest


def sync():
    keep = set()
    for file in source.glob('*.desktop'):
        try:
            text = file.read_text()
            changed = '\n'.join(map(transform, text.splitlines())) + '\n'
            if file.name == 'vscode.desktop' and code.is_file() and '/opt/vscode/bin/code' in text:
                changed = changed.replace('/opt/vscode/bin/code', str(code)).replace(
                    'Icon=/opt/vscode/resources/app/resources/linux/code.png', 'Icon=vscode')
                if (source / 'com.microsoft.VSCode.desktop').exists():
                    changed = changed.replace('[Desktop Entry]', '[Desktop Entry]\nNoDisplay=true', 1)
            if text.rstrip() == changed.rstrip():
                continue
            out = overrides / file.name
            keep.add(out)
            if not out.exists() or out.read_text() != changed:
                temp = out.with_suffix('.part')
                temp.write_text(changed)
                temp.replace(out)
        except (OSError, UnicodeError, RuntimeError):
            continue
    for old in overrides.glob('*.desktop'):
        if old not in keep:
            old.unlink(missing_ok=True)
    return False


pending = 0
def schedule(*args):
    global pending
    if pending:
        GLib.source_remove(pending)
    def refresh():
        global pending
        pending = 0
        return sync()
    pending = GLib.timeout_add(500, refresh)


monitor = Gio.File.new_for_path(str(source)).monitor_directory(Gio.FileMonitorFlags.NONE, None)
monitor.connect('changed', schedule)
sync()
GLib.MainLoop().run()
