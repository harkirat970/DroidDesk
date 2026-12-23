#!/usr/bin/python3
"""Steam compatibility tool for ARM64 chroot and Droidspaces desktops."""
import hashlib
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time

TOOL = '''"compatibilitytools"
{
    "compat_tools"
    {
        "drioddesk-proton"
        {
            "install_path" "."
            "display_name" "DroidDesk Proton ARM64"
            "from_oslist" "windows"
            "to_oslist" "linux"
        }
    }
}
'''
# No nested pressure-vessel runtime. The Android kernel can lack USER_NS.
MANIFEST = '''"manifest"
{
    "version" "2"
    "commandline" "/launch %verb%"
}
'''
START = '''#!/bin/sh
unset LD_PRELOAD LD_LIBRARY_PATH PYTHONHOME PYTHONPATH
exec /usr/bin/python3 -I /usr/local/lib/drioddesk/proton.py "$@"
'''


def restore_wrapper(base):
    """Undo only our own launcher before Steam verifies or updates its files."""
    wrapper = base / 'linuxarm64/steam-launch-wrapper'
    if wrapper.is_symlink() or not wrapper.is_file():
        return
    current = wrapper.read_bytes()
    if not current.startswith(b"#!/bin/sh\n# DriodDesk ARM64 loader."):
        return
    saved = re.search(rb'steam-launch-wrapper\.valve-([a-f0-9]{16})', current)
    if not saved:
        raise ValueError('Cannot identify the original Steam launcher.')
    backup = wrapper.with_name(saved.group().decode())
    if backup.is_symlink() or not backup.is_file():
        raise ValueError('Steam launcher backup missing. Use the Steam client repair option.')
    data = backup.read_bytes()
    if not data.startswith(b'\x7fELF') or hashlib.sha256(data).hexdigest()[:16] != saved[1].decode():
        raise ValueError('Steam launcher backup checksum mismatch.')
    with tempfile.NamedTemporaryFile(dir=wrapper.parent, delete=False) as out:
        out.write(data)
    try:
        os.chmod(out.name, 0o755)
        if not wrapper.is_symlink() and wrapper.read_bytes() == current:
            os.replace(out.name, wrapper)
    finally:
        Path(out.name).unlink(missing_ok=True)


def client_ready(base, pid):
    # Loading both client libraries marks the handoff from the bootstrapper
    # to Steam. A previous launch's log or stale PID file is not sufficient.
    try:
        process = Path('/proc') / str(pid)
        if not (process / 'exe').samefile(base / 'steamrtarm64/steam'):
            return False
        maps = (process / 'maps').read_bytes()
        return all(b'/steamrtarm64/' + name + b'\n' in maps
                   for name in (b'steamui.so', b'steamclient.so'))
    except OSError:
        return False


def run_client(base, args):
    import fcntl
    command = [str(base / 'steamrtarm64/steam'), *args]
    # Secondary launches (including steam:// links) must leave the running
    # client's game launcher alone. The lock lives only for this session.
    with (Path(os.environ['XDG_RUNTIME_DIR']) / 'droiddesk-steam.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            os.execv(command[0], command)
        try:
            active = int((Path.home() / '.steam/steam.pid').read_text().strip())
        except (ValueError, OSError):
            active = 0
        if active > 0 and client_ready(base, active):
            os.execv(command[0], command)
        restore_wrapper(base)
        try:
            register(base)
        except (OSError, ValueError) as exc:
            print('DroidDesk Proton registration:', exc, file=sys.stderr)
        client = subprocess.Popen(command)
        try:
            deadline = time.monotonic() + 180
            while client.poll() is None and time.monotonic() < deadline:
                if client_ready(base, client.pid):
                    try:
                        register_wrapper(base)
                        offer_tools(base)
                    except (OSError, ValueError, subprocess.SubprocessError) as exc:
                        print('DroidDesk game compatibility:', exc, file=sys.stderr)
                    break
                time.sleep(.35)
            return client.wait()
        finally:
            restore_wrapper(base)


def register_wrapper(base):
    """Run Valve's ARM64 launch wrapper with its own loader on older Debian."""
    wrapper = base / 'linuxarm64/steam-launch-wrapper'
    if wrapper.is_symlink() or not wrapper.is_file():
        return
    current = wrapper.read_bytes()
    data = current
    managed = current.startswith(b"#!/bin/sh\n# DriodDesk ARM64 loader.")
    if managed:
        saved = re.search(rb'steam-launch-wrapper\.valve-[a-f0-9]{16}', current)
        if not saved:
            return
        data = wrapper.with_name(saved.group().decode()).read_bytes()
    if not data.startswith(b'\x7fELF') or b'GLIBC_2.38' not in data:
        return
    if tuple(map(int, os.confstr('CS_GNU_LIBC_VERSION').split()[-1].split('.')[:2])) >= (2, 38):
        return
    # Keep the unmodified binary for restoration, including across Steam updates.
    backup = wrapper.with_name(wrapper.name + '.valve-' + hashlib.sha256(data).hexdigest()[:16])
    if not os.path.lexists(backup) and not managed:
        with backup.open('xb') as out:
            out.write(data)
        backup.chmod(0o755)
    if backup.is_symlink() or backup.read_bytes() != data:
        raise ValueError('Cannot safely back up the Steam launch wrapper.')
    script = '''#!/bin/sh
# DriodDesk ARM64 loader. Valve's original binary is beside this file.
set -eu
dir=$(dirname "$0")
original="$dir/BACKUP_NAME"
tool="$dir/../compatibilitytools.d/DriodDesk/launch"
# Only replace the stock ARM64 Proton 11 container invocation on kernels
# lacking user namespaces. Preserve reaper, AppId, verb and all game arguments.
if [ "$#" -ge 11 ] && [ "$1" = -- ] && [ "$3" = SteamLaunch ] &&
   [ "$5" = -- ] && [ "$8" = -- ] && [ "$7" = "--verb=${10}" ] &&
   [ -x "$tool" ] && [ "${DRIODDESK_STOCK_PROTON:-0}" != 1 ]; then
    case "$2:$6:$9:${10}" in
        */steamrtarm64/reaper:*/SteamLinuxRuntime_4-arm64/_v2-entry-point:*/'Proton 11.0 (ARM64)'/proton:waitforexitandrun)
            if ! unshare -Ur true 2>/dev/null; then
                reaper=$2
                appid=$4
                shift 9
                set -- -- "$reaper" SteamLaunch "$appid" -- "$tool" "$@"
            fi ;;
    esac
fi
for ld in "$dir"/../steamapps/common/SteamLinuxRuntime_4-arm64/steamrt4_platform_*/files/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1; do
    [ -x "$ld" ] || continue
    # The wrapper puts the directory of /proc/self/exe in LD_LIBRARY_PATH.
    # Keep it separate from libc or the subsequent Debian processes will fail.
    cache="$XDG_RUNTIME_DIR/dd-steam-rt"
    mkdir -p -m 700 "$cache"
    cp "$ld" "$cache/ld.$$"
    mv -f "$cache/ld.$$" "$cache/ld"
    exec "$cache/ld" --library-path "$(dirname "$ld")" "$original" --no-audio-namespace --no-scope --no-journal "$@"
done
exec "$original" "$@"
'''.replace('BACKUP_NAME', backup.name)
    if script.encode() == current:
        return
    with tempfile.NamedTemporaryFile('w', newline='\n', dir=wrapper.parent, delete=False) as out:
        out.write(script)
    os.chmod(out.name, 0o755)
    if wrapper.read_bytes() == current:
        os.replace(out.name, wrapper)
    else:
        os.unlink(out.name)


def register(base):
    folder = base / 'compatibilitytools.d/DriodDesk'
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    for name, value in [('launch', START), ('toolmanifest.vdf', MANIFEST),
                        ('compatibilitytool.vdf', TOOL)]:
        target = folder / name
        if (target.is_file() and not target.is_symlink() and target.read_bytes() == value.encode()
                and (name != 'launch' or os.access(target, os.X_OK))):
            continue
        with tempfile.NamedTemporaryFile('w', newline='\n', dir=folder, delete=False) as out:
            out.write(value)
        os.chmod(out.name, 0o755 if name == 'launch' else 0o644)
        os.replace(out.name, folder / name)


def components(base):
    roots = [base / 'steamapps/common']
    for key in ('STEAM_COMPAT_LIBRARY_PATHS', 'STEAM_COMPAT_INSTALL_PATH'):
        for item in os.getenv(key, '').split(':'):
            if item and Path(item).is_absolute():
                root = Path(item)
                roots.extend([root / 'steamapps/common', root / 'common', root.parent])
    proton = next((p for root in roots for p in [root / 'Proton 11.0 (ARM64)']
                   if (p / 'files/bin-arm64/wine').is_file()), None)
    for root in roots:
        for lib in sorted((root / 'SteamLinuxRuntime_4-arm64').glob(
                'steamrt4_platform_*/files/lib/aarch64-linux-gnu'), reverse=True):
            if (lib / 'ld-linux-aarch64.so.1').is_file() and (lib / 'libc.so.6').is_file():
                return proton, lib
    return proton, None


def missing_tools(base):
    proton, runtime = components(base)
    missing = {}
    if not proton:
        missing['4628740'] = 'Proton 11.0 (ARM64)'
    if not runtime:
        missing['4185400'] = 'Steam Linux Runtime 4.0 - Arm64'
    return missing


def offer_tools(base):
    # Never count the x86 Experimental build or SteamLinuxRuntime_4 as ARM64.
    # Ask Steam to handle downloads, licenses, updates and library selection.
    missing = missing_tools(base)
    if not missing or not shutil.which('zenity'):
        return
    message = ('Windows games need these Steam tools:\n\n' + '\n'.join(missing.values()) +
               '\n\nInstall through Steam? Allow several GB of space. '
               'Wait for Downloads to finish before launching a game.')
    if subprocess.run(['zenity', '--question', '--no-markup', '--title=DroidDesk game setup',
                       '--text=' + message, '--ok-label=Install', '--cancel-label=Later']).returncode:
        return
    for app in missing:
        subprocess.run([str(base / 'steamrtarm64/steam'), 'steam://install/' + app], timeout=30)


def locate(base):
    proton, runtime = components(base)
    if not proton or not runtime:
        raise ValueError('Install ' + ' and '.join(missing_tools(base).values()) +
                         ' in Steam Library → Tools. Wait for Downloads to finish, then retry.')
    return proton, runtime


def wine_binary(data, loader):
    # Bookworm's loader cannot start Steam Runtime 4 glibc. Wine also
    # re-execs itself, so invoking ld.so once on the command line won't work.
    old = b'/lib/ld-linux-aarch64.so.1\0'
    path = os.fsencode(loader) + b'\0'
    if (data[:6] != b'\x7fELF\x02\x01' or data[18:20] != b'\xb7\0'
            or data.count(old) != 1 or len(path) > len(old)):
        raise ValueError('Unsupported ARM64 Wine loader. Verify Proton 11 in Steam.')
    return data.replace(old, path.ljust(len(old), b'\0'))


def prepare(proton, lib, runtime):
    # A short, versioned private path fits in the existing ELF PT_INTERP field.
    # Publish a complete tree atomically, including on simultaneous launches.
    version = (proton / 'version').read_bytes() + os.fsencode(proton) + os.fsencode(lib)
    dest = runtime / ('dp' + hashlib.sha256(version).hexdigest()[:6])
    if (dest / 'proton').is_file():
        return dest
    with tempfile.TemporaryDirectory(dir=runtime) as temp:
        stage = Path(temp) / 'tool'
        stage.mkdir(mode=0o700)

        def mirror(folder, skip):
            target = stage / folder
            target.mkdir(exist_ok=True)
            for entry in (proton / folder).iterdir():
                if entry.name not in skip:
                    (target / entry.name).symlink_to(entry)

        mirror('', {'files', 'dist.lock', '__pycache__', 'steampipe_fixups.json'})
        mirror('files', {'bin-arm64', 'lib', 'steampipe_fixups_mtime'})
        mirror('files/bin-arm64', {'wine', 'wineserver', 'msidb'})
        (stage / 'files/bin-arm64/msidb').symlink_to('wine')
        mirror('files/lib', {'wine', 'aarch64-linux-gnu'})
        mirror('files/lib/wine', {'aarch64-unix'})
        unix = 'files/lib/wine/aarch64-unix'
        mirror(unix, {'wine', 'wine-preloader', 'ntdll.so'})
        # Resolving the preloader through a symlink would restart the original
        # Wine with Debian's incompatible interpreter during wineboot.
        for name in ('ntdll.so', 'wine-preloader'):
            shutil.copy(proton / unix / name, stage / unix / name)
        (stage / 'l').symlink_to(lib / 'ld-linux-aarch64.so.1')
        for name in ('files/bin-arm64/wine', 'files/bin-arm64/wineserver', unix + '/wine'):
            (stage / name).write_bytes(wine_binary((proton / name).read_bytes(), dest / 'l'))
            (stage / name).chmod(0o755)
        # Proton adds this directory to the Wine process library path only.
        libs = 'files/lib/aarch64-linux-gnu'
        mirror(libs, set())
        for entry in lib.glob('*.so*'):
            link = stage / libs / entry.name
            if not os.path.lexists(link):
                link.symlink_to(entry)
        try:
            stage.rename(dest)
        except OSError:
            if not (dest / 'proton').is_file():
                raise
    return dest


def game_args(args, appid):
    # Unity 4 defaults to D3D9 here, which corrupts the dock on Adreno.
    if (appid == '356520' and len(args) >= 2 and args[0] in ('run', 'waitforexitandrun')
            and Path(args[1]).name.lower() == 'portofcall.exe'
            and not any(arg.lower().startswith('-force-') for arg in args[2:])):
        args = args + ['-force-d3d11']
    return args


def game_environment(env, appid):
    # The Taro Anland image ships a newer Turnip ICD than the Debian 12
    # workspace. Avoid WineD3D GPU page faults in Arkham Asylum's D3D9 thread.
    # Keep the compatibility path for other games, chipsets and driver stacks.
    if 'PROTON_USE_WINED3D' in env or 'PROTON_USE_WINED3D11' in env:
        return
    if (appid == '35140' and Path('/usr/local/lib/droiddesk-vaapi/taro').is_file()
            and Path('/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json').is_file()
            and Path('/dev/kgsl-3d0').is_char_device()
            and not env.get('VK_ICD_FILENAMES') and not env.get('VK_DRIVER_FILES')):
        env['PROTON_USE_WINED3D'] = '0'
        env['VK_DRIVER_FILES'] = '/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json'
        # Work around flickering with Turnip on this image. Keep the
        # uncompressed surfaces and shorter presentation queue game-local.
        env.setdefault('TU_DEBUG', 'noubwc')
        if 'DXVK_FRAME_RATE' not in env and 'DXVK_CONFIG_FILE' not in env:
            env.setdefault('DXVK_CONFIG', 'd3d9.maxFrameRate = 30; d3d9.maxFrameLatency = 1')
        return
    env['PROTON_USE_WINED3D'] = '1'


def main(args):
    if os.getuid() == 0 or os.getenv('ANDROIX_PROOT') == '1':
        raise ValueError('Use a non-root Debian desktop account in a chroot.')
    if args[:1] == ['--register']:
        base = Path(args[1]).resolve()
        if (base / 'steamrtarm64/steam').is_file():
            register(base)
        return
    if args[:1] == ['--client']:
        sys.exit(run_client(Path(args[1]).resolve(), args[2:]))

    base = Path(os.environ['STEAM_COMPAT_CLIENT_INSTALL_PATH']).resolve()
    data = Path(os.environ['STEAM_COMPAT_DATA_PATH'])
    if not data.is_absolute() or not args:
        raise ValueError('Start a Windows game from Steam.')
    runtime = Path(os.environ['XDG_RUNTIME_DIR'])
    if not runtime.is_absolute() or runtime.stat().st_uid != os.getuid() or runtime.stat().st_mode & 0o077:
        raise ValueError('Start a private DroidDesk desktop session first.')
    proton, lib = locate(base)
    overlay = prepare(proton, lib, runtime)
    data.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()
    for key in ('SDL_VIDEO_FORCE_EGL', 'SDL_VIDEO_X11_FORCE_EGL', 'SDL_RENDER_DRIVER',
                'SDL_FRAMEBUFFER_ACCELERATION', 'LD_LIBRARY_PATH', 'LD_PRELOAD',
                'MESA_VK_WSI_PRESENT_MODE', 'vblank_mode'):
        env.pop(key, None)
    env.update(WINELOADERNOEXEC='1', WINELOADER=str(overlay / 'files/bin-arm64/wine'),
               WINESERVER=str(overlay / 'files/bin-arm64/wineserver'))
    appid = env.get('SteamAppId') or env.get('STEAM_COMPAT_APP_ID')
    game_environment(env, appid)
    command = [str(overlay / 'proton'), *game_args(args, appid)]
    os.execve(command[0], command, env)


if __name__ == '__main__':
    try:
        main(sys.argv[1:])
    except (KeyError, OSError, ValueError) as exc:
        print('DroidDesk Proton:', exc, file=sys.stderr)
        if sys.argv[1:2] != ['--register'] and shutil.which('zenity'):
            subprocess.run(['zenity', '--error', '--no-markup', '--title=DroidDesk Proton',
                            '--text=' + str(exc)])
        sys.exit(1)
