"""Opt-in Steam ARM64 bootstrap, run as the desktop account inside Debian."""
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

CDN = 'https://client-update.steamstatic.com/'
PACKAGES = ('steam_linuxarm64', 'bins_linuxarm64_linuxarm64')


def fetch(filename, path, limit):
    subprocess.run(['curl', '--fail', '--silent', '--show-error', '--proto', '=https',
                    '--connect-timeout', '20', '--max-time', '900', '--retry', '2',
                    '--max-filesize', str(limit), '--output', str(path), CDN + filename], check=True)


def extract(manifest, package, archive, stage):
    section = re.search(r'"' + package + r'"\s*\{([^{}]*)\}', manifest)
    if not section:
        raise ValueError('Valve manifest lacks ' + package)
    fields = dict(re.findall(r'"(\w+)"\s+"([^"]+)"', section[1]))
    filename = fields['file']
    if not re.fullmatch(package + r'\.zip\.[a-fA-F0-9]{40}', filename):
        raise ValueError('Unexpected Steam archive name')
    fetch(filename, archive, 512 << 20)
    with archive.open('rb') as stream:
        if hashlib.file_digest(stream, 'sha256').hexdigest() != fields['sha2'].lower():
            raise ValueError('Steam archive checksum mismatch')
    with zipfile.ZipFile(archive) as files:
        if sum(f.file_size for f in files.infolist()) > 1 << 30:
            raise ValueError('Steam package too large')
        for member in files.infolist():
            relative = Path(member.filename.replace('\\', '/'))
            if relative.is_absolute() or '..' in relative.parts or not relative.parts:
                raise ValueError('Unexpected Steam archive path')
            if member.filename.endswith(('/', '\\')):
                continue
            target = stage / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            with files.open(member) as src, target.open('wb') as dst:
                shutil.copyfileobj(src, dst)
            target.chmod(0o755)


def check_binary(path):
    with path.open('rb') as binary:
        header = binary.read(20)
    if header[:6] != b'\x7fELF\x02\x01' or header[18:20] != b'\xb7\x00' or not os.access(path, os.X_OK):
        raise ValueError('Expected a runnable ARM64 Steam client')


def update_existing_launcher(home):
    # Only migrate the exact direct launch command. Preserve custom commands,
    # icon, desktop actions, and an original copy alongside the shortcut.
    original = home / '.local/share/applications/steam.desktop'
    binary = home / '.local/share/Steam/steamrtarm64/steam'
    if not binary.is_file() or not original.is_file() or original.is_symlink():
        return False
    old = 'Exec=' + str(binary) + ' %U\n'
    new = 'Exec=/usr/local/bin/androix-steam %U\n'
    text = original.read_text()
    if old in text.splitlines(keepends=True):
        backup = original.with_suffix('.desktop.before-drioddesk')
        if not os.path.lexists(backup):
            with backup.open('x') as saved:
                saved.write(text)
        with tempfile.NamedTemporaryFile('w', dir=original.parent, delete=False) as tmp:
            tmp.write(text.replace(old, new, 1))
        os.chmod(tmp.name, original.stat().st_mode & 0o777)
        os.replace(tmp.name, original)
        return True
    return new in text.splitlines(keepends=True)


def install(home):
    data = home / '.local/share'
    data.mkdir(parents=True, exist_ok=True)
    client = Path('steamrtarm64/steam')
    base = data / 'Steam'
    links = home / '.steam'
    if not (base / client).is_file() and (links / 'steam' / client).is_file():
        base = (links / 'steam').resolve()
    if not (base / client).is_file():
        # Some launchers opt into a beta before the ARM64 client exists.
        # Keep the channel file in place. Never merge into a real install.
        seed = base / 'package'
        seeded = (base.is_dir() and not base.is_symlink() and list(base.iterdir()) == [seed]
                  and not seed.is_symlink() and seed.is_dir()
                  and list(seed.iterdir()) == [seed / 'beta']
                  and not (seed / 'beta').is_symlink() and (seed / 'beta').is_file())
        if base.is_symlink() or (base.exists() and not seeded and any(base.iterdir())) or os.path.lexists(links / 'steam'):
            raise ValueError('Existing Steam data found. Kept it unchanged.')
        print('ANDROIX_STEAM_DOWNLOAD', flush=True)
        with tempfile.TemporaryDirectory(dir=data) as directory:
            work = Path(directory)
            stage = work / 'client'
            fetch('steam_client_linuxarm64', work / 'manifest', 2 << 20)
            manifest = (work / 'manifest').read_text(encoding='utf-8', errors='replace')
            for package in PACKAGES:
                extract(manifest, package, work / 'package.zip', stage)
            check_binary(stage / client)
            if seeded:
                if any(os.path.lexists(base / path.name) for path in stage.iterdir()):
                    raise ValueError('Steam files changed during the download.')
                for path in sorted(stage.iterdir(), key=lambda item: item.name == 'steamrtarm64'):
                    path.rename(base / path.name)
            else:
                stage.rename(base)
    check_binary(base / client)
    if os.name == 'posix' and os.getuid() != 0 and os.getenv('ANDROIX_PROOT') != '1':
        tool = Path(__file__).with_name('proton.py')
        if tool.is_file() and subprocess.run(['/usr/bin/python3', '-I', str(tool),
                                               '--register', str(base)]).returncode:
            print('Steam will retry ARM64 compatibility setup at startup.', flush=True)
    links.mkdir(exist_ok=True)
    for name, target in [('root', base), ('steam', base), ('sdkarm64', base / 'linuxarm64')]:
        if not os.path.lexists(links / name):
            (links / name).symlink_to(target)
    apps = data / 'applications'
    apps.mkdir(exist_ok=True)
    launcher = apps / 'drioddesk-steam.desktop'
    if not update_existing_launcher(home) and not os.path.lexists(launcher):
        launcher.write_text('[Desktop Entry]\nType=Application\nName=Steam ARM64\n'
                            'Exec=/usr/local/bin/androix-steam\nIcon=steam\nCategories=Game;\n')


if __name__ == '__main__':
    if os.getuid() == 0 and os.getenv('ANDROIX_PROOT') != '1':
        raise SystemExit('Run Steam setup as the Debian user')
    if Path('/run/androix/steam-option').read_text().strip() == 'on':
        install(Path.home())
    elif not update_existing_launcher(Path.home()):
        raise SystemExit(0)
    print('ANDROIX_STEAM_READY', flush=True)
