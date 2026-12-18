"""Run desktop Electron bundles with an existing, packaged Chromium sandbox."""
import os
from pathlib import Path
import shutil
import signal
import stat
import subprocess
import sys
import tempfile

OBS_ID = 'md.obsidian.Obsidian'
OBS_FILES = Path.home() / '.local/share/flatpak/app' / OBS_ID / 'current/active/files'
CONSENT = Path.home() / '.config/droiddesk/native-obsidian'
HELPERS = (Path('/opt/google/chrome/chrome-sandbox'), Path('/usr/lib/chromium/chrome-sandbox'))


def trusted_helper(file):
    try:
        info = file.stat()
        return (stat.S_ISREG(info.st_mode) and info.st_uid == 0 and
                stat.S_IMODE(info.st_mode) == 0o4755 and os.access(file, os.X_OK))
    except OSError:
        return False


def helper():
    return next((p for p in HELPERS if trusted_helper(p)), None)


def user_namespaces():
    try:
        return subprocess.run(['/usr/bin/unshare', '-Ur', 'true'], stderr=subprocess.DEVNULL,
                              timeout=3).returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


def confirm_native():
    if CONSENT.is_file():
        return True
    import gi
    gi.require_version('Gtk', '3.0')
    from gi.repository import Gtk
    prompt = Gtk.MessageDialog(text='Run Obsidian as a native Debian app?',
                               message_type=Gtk.MessageType.QUESTION,
                               buttons=Gtk.ButtonsType.CANCEL)
    prompt.format_secondary_text('This kernel cannot start Flatpak. The native launcher uses the Chromium '
                                 'sandbox helper. Obsidian and its plugins will have your Debian account’s '
                                 'file access outside Flatpak. Only continue if you trust them.')
    prompt.add_button('Allow native launch', Gtk.ResponseType.OK)
    accepted = prompt.run() == Gtk.ResponseType.OK
    prompt.destroy()
    if accepted:
        CONSENT.parent.mkdir(parents=True, exist_ok=True)
        CONSENT.touch(mode=0o600)
    return accepted


def stage(binary, directory, sandbox):
    # Electron looks beside /proc/self/exe. A symlink to the executable
    # resolves back to the broken bundle. Link the inode, or copy only it.
    for item in binary.parent.iterdir():
        dest = directory / item.name
        if item == binary:
            try:
                os.link(item, dest)
            except OSError:
                shutil.copyfile(item, dest)
                dest.chmod(0o700)
        elif item.name != 'chrome-sandbox':
            dest.symlink_to(item)
    (directory / 'chrome-sandbox').symlink_to(sandbox)
    return directory / binary.name


def main(command, *args):
    if not os.getuid():
        raise SystemExit('Run the desktop app as your Debian user.')
    flatpak = command == '--native-obsidian'
    binary = (OBS_FILES / 'obsidian' if flatpak else Path(command)).resolve(strict=True)
    sandbox = helper()
    if flatpak:
        if not sandbox or not confirm_native():
            return 1
        profile = Path.home() / '.var/app' / OBS_ID
        for key in ('CONFIG', 'CACHE', 'DATA', 'STATE'):
            os.environ['XDG_' + key + '_HOME'] = str(profile / key.lower())
    elif trusted_helper(binary.parent / 'chrome-sandbox') or user_namespaces() or not sandbox:
        os.execv(binary, [str(binary), *args])
    cache = Path.home() / '.cache/droiddesk'
    cache.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=cache) as tmp:
        app = stage(binary, Path(tmp), sandbox)
        with subprocess.Popen([app, *args]) as child:
            # Let the client exit before removing its links during logout.
            for sig in (signal.SIGTERM, signal.SIGHUP):
                signal.signal(sig, lambda number, frame: child.send_signal(number))
            return child.wait()


if __name__ == '__main__':
    sys.exit(main(*sys.argv[1:]))
