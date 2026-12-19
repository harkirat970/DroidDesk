"""Build per-session shortcuts. Never edit vendor launchers."""
from pathlib import Path
import os
import re
import shutil
import sys
import tempfile
from gi.repository import Gio, GLib

source = Path('/usr/share/applications')
overrides = Path(os.environ['XDG_RUNTIME_DIR']) / 'drioddesk/applications'
overrides.mkdir(parents=True, exist_ok=True)
code = Path('/usr/share/code/code')
known = {'code', 'code-insiders', 'codium', 'electron', 'discord', 'slack', 'obsidian',
         'chatgpt', 'chromium', 'chromium-browser', 'google-chrome', 'brave-browser', 'spotify'}
runner = '/usr/bin/python3 -I /usr/local/lib/drioddesk/electron.py '
anland = os.environ.get('DROIDDESK_ANLAND_LAUNCHERS') == '1'
browsers = {'chromium', 'chromium-browser', 'google-chrome', 'google-chrome-stable'}
vulkan_flags = (' --ozone-platform=x11 --use-gl=angle --use-angle=vulkan --enable-features=Vulkan'
                ' --disable-vulkan-surface --ignore-gpu-blocklist --enable-gpu-rasterization')
readback_flags = (' --ozone-platform=x11 --use-gl=angle --use-angle=gl --ignore-gpu-blocklist'
                  ' --enable-gpu-rasterization --disable-gpu-compositing')


def graphics():
    if os.environ.get('ANDROIX_GPU_ACTIVE') != '1':
        return ' --disable-gpu'
    # Zink's GL window surface can be invisible here even after a successful
    # WebGL test. Use ANGLE on Turnip with offscreen Vulkan presentation.
    if (os.environ.get('GALLIUM_DRIVER') == 'zink' and
            os.environ.get('VK_DRIVER_FILES') == '/opt/androix-gpu/freedreno_icd.aarch64.json'):
        return vulkan_flags
    return readback_flags


def electron_command(path, binary):
    if os.environ.get('ANDROIX_PROOT') == '1':
        return binary
    target = path.resolve()
    if target == Path('/usr/lib/chatgpt/codex-launcher'):
        target = target.parent / 'ChatGPT'
    if not (target.parent / 'resources.pak').exists():
        return binary
    try:
        with target.open('rb') as f:
            if f.read(4) != b'\x7fELF':
                return binary  # Preserve shell wrappers and their environment.
    except OSError:
        return binary
    if target != path.resolve():
        return runner + str(target)
    return runner + (binary if binary.strip('"').startswith('/') else str(path))


def browser_graphics():
    flags = graphics()
    features = []
    if os.environ.get('DROIDDESK_PIPEWIRE') == '1':
        features.append('WebRtcPipeWireCamera')
    if os.environ.get('DROIDDESK_VA_DRM') == '1' and flags == vulkan_flags:
        features.append('AcceleratedVideoEncoder')
        flags += ' --hardware-video-device-path=/dev/dri/renderD128'
    if features:
        if '--enable-features=Vulkan' in flags:
            flags = flags.replace('--enable-features=Vulkan', '--enable-features=Vulkan,' + ','.join(features))
        else:
            flags += ' --enable-features=' + ','.join(features)
    return flags


def wayland_command(line):
    # This session already has working native browser, Qt and GL launchers.
    # Only adapt packaged Electron bundles without a usable sandbox helper.
    match = re.fullmatch(r'Exec=((?:/usr/bin/)?env +(?:[A-Za-z_]\w*=\S+ +)*)?("[^"]+"|\S+)(.*)', line)
    if not match:
        return line
    prefix, token, args = match.groups()
    name = token.strip('"')
    if not re.fullmatch(r'[A-Za-z0-9_./+ -]+', name) or '--no-sandbox' in args:
        return line
    found = shutil.which(name, path='/usr/local/bin:/usr/bin:/bin') if '/' not in name else name
    if not found or not Path(found).is_absolute():
        return line
    binary = Path(found).resolve()
    # Some packages point their desktop file at a one-line shell trampoline
    # next to the executable. Match only a literal, argument-preserving exec.
    if binary.is_file() and binary.stat().st_size <= 512:
        wrapper = re.fullmatch(
            rb'#!/bin/sh\nexec "\$\(dirname "\$\(readlink -f "\$0"\)"\)/([A-Za-z0-9_.+ -]+)" "\$@"\n?',
            binary.read_bytes())
        if wrapper:
            binary = binary.parent / wrapper[1].decode('ascii')
    bundle = binary.parent
    if not (binary.is_file() and (bundle / 'resources.pak').is_file() and (bundle / 'icudtl.dat').is_file()
            and ((bundle / 'resources/app.asar').is_file() or
                 (bundle / 'resources/app/package.json').is_file())):
        return line
    from electron import trusted_helper
    if trusted_helper(bundle / 'chrome-sandbox') or not re.fullmatch(r'[A-Za-z0-9_./+ -]+', str(binary)):
        return line
    with binary.open('rb') as executable:
        if executable.read(4) != b'\x7fELF':
            return line
    flags = '' if '--ozone-platform' in args else ' --ozone-platform=wayland'
    return 'Exec=' + (prefix or '') + runner + '"' + str(binary) + '"' + flags + args


def transform(line):
    if anland:
        return wayland_command(line)
    if not line.startswith('Exec=') or '--disable-gpu' in line or '--use-angle=' in line:
        return line
    match = re.match(r'Exec=("[^"]+"|\S+)(.*)', line)
    if not match:
        return line
    binary, rest = match.groups()
    path = Path(binary.strip('"'))
    if path.name.lower() == 'blender' and ' -p ' not in line and '--window-' not in line:
        return 'Exec=/usr/bin/python3 -I /run/androix/window_fit.py ' + binary + rest
    if path.name.lower() in ('telegram', 'telegram-desktop'):
        # Keep the GNOME compositor on the GPU. Qt's fullscreen player needs
        # a separate, stable GL context on this copy-based X11 server.
        return 'Exec=/usr/local/bin/droiddesk-telegram ' + binary + rest
    if not path.is_absolute():
        found = shutil.which(str(path), path='/usr/bin:/usr/local/bin:/bin')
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
    if path.name.lower() in browsers:
        packaged = Path('/usr/bin') / path.name
        if packaged.is_file():
            binary = str(packaged)
        return 'Exec=/usr/bin/env PULSE_LATENCY_MSEC=80 ' + binary + browser_graphics() + ' --audio-buffer-size=2048' + rest
    if path.name.lower() not in known and not ((base / 'resources.pak').exists() and
            ((base / 'chrome-sandbox').exists() or (base / 'resources/app.asar').exists())):
        return line
    return 'Exec=' + electron_command(path, binary) + graphics() + rest


def session_commands(names=None):
    # Use the same commands for GNOME and its terminals. Never change the
    # program files in /usr/bin, root's PATH or the user's shell startup files.
    folder = overrides.parent / 'bin'
    folder.mkdir(exist_ok=True, mode=0o700)
    for name in (names if names is not None else browsers | known | {'telegram-desktop', 'blender'}):
        path = Path('/usr/bin') / name
        script = folder / name
        if not path.is_file():
            script.unlink(missing_ok=True)
            continue
        command = transform('Exec=' + str(path))[5:]
        if anland and not command.startswith(runner):
            script.unlink(missing_ok=True)
            continue
        write_launcher(script, '#!/bin/sh\nexec ' + command + ' "$@"\n')
        script.chmod(0o700)


def local_browser(line):
    # Chrome generates user-level PWA shortcuts which outrank the session's
    # .desktop directory. Preserve profile, app ID, URL and action arguments.
    match = re.fullmatch(r'Exec=(/usr/bin/(?:google-chrome(?:-stable)?|chromium)|/opt/google/chrome/google-chrome)( .*)?', line)
    if not match:
        return line
    binary, args = match.groups()
    args = args or ''
    for previous in (vulkan_flags.replace('=Vulkan', '=Vulkan,WebRtcPipeWireCamera,AcceleratedVideoEncoder') + ' --hardware-video-device-path=/dev/dri/renderD128',
                     vulkan_flags.replace('=Vulkan', '=Vulkan,AcceleratedVideoEncoder') + ' --hardware-video-device-path=/dev/dri/renderD128',
                     vulkan_flags.replace('=Vulkan', '=Vulkan,WebRtcPipeWireCamera'),
                     readback_flags + ' --enable-features=WebRtcPipeWireCamera', vulkan_flags, readback_flags):
        if args.startswith(previous):
            args = args[len(previous):]
            break
    if '--disable-gpu' in args or '--use-angle=vulkan' in args:
        return line
    args = re.sub(r' (?:--enable-zero-copy|--ignore-gpu-blocklist|--enable-gpu-rasterization|--use-gl=angle|--use-angle=gl)(?= |$)', '', args)
    if os.environ.get('ANDROIX_GPU_ACTIVE') != '1':
        return 'Exec=' + binary + args
    return 'Exec=' + binary + browser_graphics() + args


def browser_shortcuts(folder):
    for pattern in ('google-chrome*.desktop', 'chromium*.desktop', 'chrome-*-*.desktop'):
        for file in folder.glob(pattern):
            if file.is_symlink() or not file.is_file():
                continue
            text = file.read_text()
            if os.environ.get('ANDROIX_GPU_ACTIVE') != '1' and not any(
                    flags in text for flags in (vulkan_flags, readback_flags)):
                continue
            changed = '\n'.join(map(local_browser, text.splitlines())) + '\n'
            if changed.rstrip() == text.rstrip():
                continue
            backup = file.with_suffix('.desktop.before-droiddesk')
            if not backup.exists():
                with backup.open('x') as original:
                    backup.chmod(0o600)
                    original.write(text)
            with tempfile.NamedTemporaryFile('w', dir=folder, delete=False) as temp:
                temp.write(changed)
            Path(temp.name).replace(file)


def obsidian(keep):
    from electron import OBS_FILES, OBS_ID, CONSENT, helper, user_namespaces
    home = Path.home() / '.local/share'
    name = OBS_ID + '.desktop'
    export = home / 'flatpak/exports/share/applications' / name
    shortcut = home / 'applications' / name
    target = home / 'droiddesk' / name
    enabled = (os.environ.get('ANDROIX_PROOT') != '1' and (OBS_FILES / 'obsidian').is_file()
               and export.is_file() and helper() and not user_namespaces())
    if enabled:
        text = export.read_text()
        command = 'Exec=' + runner + '--native-obsidian' + graphics() + ' %U'
        text = re.sub(r'^Exec=.*$', command, text, count=1, flags=re.M)
        text = re.sub(r'^DBusActivatable=true$', 'DBusActivatable=false', text, flags=re.M)
        if not CONSENT.exists():
            # Offer native access separately until the user grants it.
            out = overrides / 'droiddesk-native-obsidian.desktop'
            text = re.sub(r'^Name(\[.*?\])?=.*$', 'Name=Obsidian (native)', text, flags=re.M)
            keep.add(out)
        elif not shortcut.is_symlink():
            out = overrides / name
            keep.add(out)
        else:
            out = target
        write_launcher(out, text)
    # Only switch the exact Flatpak export symlink. Keep custom files intact.
    if shortcut.is_symlink():
        current = shortcut.readlink()
        destination = target if enabled and CONSENT.exists() else export
        if current in (export, target) and current != destination:
            temp = shortcut.with_suffix('.droiddesk-link')
            temp.symlink_to(destination)
            temp.replace(shortcut)


def write_launcher(out, text):
    if not out.exists() or out.read_text() != text:
        out.parent.mkdir(parents=True, exist_ok=True)
        temp = out.with_suffix('.part')
        temp.write_text(text)
        temp.replace(out)


def sync():
    keep = set()
    commands = set()
    if __name__ == '__main__' and not anland:
        for update in (session_commands, lambda: browser_shortcuts(Path.home() / '.local/share/applications'),
                       lambda: obsidian(keep)):
            try:
                update()
            except (OSError, UnicodeError, RuntimeError) as error:
                print('Shortcut update unavailable:', error)
    for file in source.glob('*.desktop'):
        try:
            text = file.read_text()
            changed = '\n'.join(map(transform, text.splitlines())) + '\n'
            if anland and changed.rstrip() != text.rstrip():
                changed = re.sub(r'^DBusActivatable=true$', 'DBusActivatable=false', changed, flags=re.M)
                for entry in re.findall(r'^Exec=(?:/usr/bin/)?([a-zA-Z0-9_][a-zA-Z0-9_.+-]*)(?: |$)', text, re.M):
                    commands.add(entry)
            if not anland and file.name == 'vscode.desktop' and code.is_file() and '/opt/vscode/bin/code' in text:
                changed = changed.replace('/opt/vscode/bin/code', str(code)).replace(
                    'Icon=/opt/vscode/resources/app/resources/linux/code.png', 'Icon=vscode')
                if (source / 'com.microsoft.VSCode.desktop').exists():
                    changed = changed.replace('[Desktop Entry]', '[Desktop Entry]\nNoDisplay=true', 1)
            if text.rstrip() == changed.rstrip():
                continue
            out = overrides / file.name
            keep.add(out)
            write_launcher(out, changed)
        except (OSError, UnicodeError, RuntimeError):
            continue
    for old in overrides.glob('*.desktop'):
        if old not in keep:
            old.unlink(missing_ok=True)
    if anland:
        session_commands(commands)
        for old in (overrides.parent / 'bin').iterdir():
            if old.name not in commands and old.is_file():
                old.unlink()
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


if __name__ == '__main__':
    if sys.argv[1:] == ['--sync']:
        sync()
        sys.exit(0)
    monitors = []
    for folder in (source, Path.home() / '.local/share/applications',
                   Path.home() / '.local/share/flatpak/exports/share/applications'):
        monitor = Gio.File.new_for_path(str(folder)).monitor_directory(Gio.FileMonitorFlags.NONE, None)
        monitor.connect('changed', schedule)
        monitors.append(monitor)
    sync()
    try:
        if not anland:
            import window_fit
            window_fit.watch()
    except (ImportError, OSError, RuntimeError, TypeError) as error:
        print('Window size adjustment unavailable:', error)
    GLib.MainLoop().run()
