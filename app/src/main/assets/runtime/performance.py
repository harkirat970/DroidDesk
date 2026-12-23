"""Prioritize desktop presentation threads only within this Debian session."""
import os
from pathlib import Path
import time

targets = {'gnome-shell', 'Xwayland', 'pipewire', 'pipewire-pulse', 'firefox-esr', 'RDD Process', 'Web Content',
           'Isolated Web Co', 'code', 'steamwebhelper', 'vlc', 'mpv', 'chrome',
           'chromium', 'prismlauncher', 'pulseaudio', 'telegram-deskto', 'wineserver'}
presentation = {'Compositor', 'VizCompositorTh', 'AudioThread', 'AudioOutputDevi',
                'CrAudioMain', 'threaded-ml', 'alsa-sink', 'pipe-sink', 'VideoFrameCompo',
                'CrGpuMain', 'CompositorTileW'}
game_threads = ('wined3d_cs', 'dxvk-submit', 'dxvk-cs', 'RenderThread', 'RHIThread',
                'UnityGfxDeviceW', 'FAudio_AudioCli', 'GameThread')


def priority(process, thread):
    if process in {'pipewire', 'pipewire-pulse'}:
        return -4 if thread == process or thread.startswith('data-loop') else None
    if process in {'gnome-shell', 'Xwayland'}:
        # Avoid boosting background GLib jobs and shader compiler pools
        # alongside the actual compositor. Thread names are truncated at 15.
        return -4 if thread == process or thread.startswith(('KMS thread', 'Clutter', 'gdrv', 'mesa_glthread')) else None
    if process in {'chrome', 'chromium', 'pulseaudio', 'steamwebhelper'}:
        return -4 if thread in presentation else None
    if process == 'wineserver':
        return -2 if thread == process else None
    if process in targets:
        return -4
    return -3 if thread.startswith(game_threads) else None


def desktop_processes():
    namespace = os.stat('/proc/self/ns/mnt').st_ino
    # In Droidspaces /proc is private to the systemd PID namespace. Its
    # root cannot dereference another user's ns/mnt without CAP_SYS_PTRACE.
    private = (os.getenv('ANDROIX_CONTAINER') == '1' and
               Path('/proc/1/comm').read_text().strip() == 'systemd' and
               os.stat('/proc/1/ns/mnt').st_ino == namespace)
    for entry in Path('/proc').glob('[0-9]*'):
        try:
            if entry.stat().st_uid != 1000:
                continue
            if not private and (entry / 'ns/mnt').stat().st_ino != namespace:
                continue
            process = (entry / 'comm').read_text().strip()
            if process in targets or process == 'steam' or process.lower().endswith('.exe') or (
                    len(process) == 15 and '-win64-' in process.lower()):
                yield entry, process
        except OSError:
            continue


def steam_cpus(allowed, current):
    # Valve's ARM64 script pins helpers to 0x7c, excluding the prime
    # core on Snapdragon. Respect tighter masks and Steam's own cpuset.
    if allowed and current == allowed.intersection(range(2, 7)) and current < allowed:
        return allowed
    return None


def update(enabled, previous):
    processes = list(desktop_processes())
    allowed = None
    for entry, process in processes:
        if process == 'steam':
            try:
                allowed = os.sched_getaffinity(int(entry.name))
            except OSError:
                pass
            break
    seen = {}
    for entry, process in processes:
        if process == 'steam':
            continue
        try:
            tasks = list((entry / 'task').iterdir())
        except OSError:
            continue
        for thread in tasks:
            try:
                tid = int(thread.name)
                name = (thread / 'comm').read_text().strip()
                target = priority(process, name)
                if enabled and target is None and process != 'steamwebhelper':
                    continue
                key = (tid, (thread / 'stat').read_text().rsplit(')', 1)[1].split()[19])
                if key in previous:
                    if enabled:
                        seen[key] = previous[key]
                    else:
                        nice, mask = previous[key]
                        if nice and os.getpriority(0, tid) == nice[1]:
                            os.setpriority(0, tid, nice[0])
                        if mask and os.sched_getaffinity(tid) == mask[1]:
                            os.sched_setaffinity(tid, mask[0])
                    continue
                if not enabled:
                    continue
                if process == 'steamwebhelper' and allowed and (target is not None or name == process):
                    current = os.sched_getaffinity(tid)
                    expanded = steam_cpus(allowed, current)
                    if expanded:
                        os.sched_setaffinity(tid, expanded)
                        seen[key] = (None, (current, os.sched_getaffinity(tid)))
                if target is not None:
                    current = os.getpriority(0, tid)
                    if 0 <= current < 5:
                        os.setpriority(0, tid, target)
                        seen[key] = ((current, target), seen.get(key, (None, None))[1])
            except (OSError, IndexError, ValueError):
                continue
    return seen


def main():
    config = Path('/run/androix/devices')
    adjusted = {}
    active = False
    try:
        while config.is_file() and not Path('/run/androix/stop').exists():
            enabled = ('performance' in config.read_text().splitlines() and
                       not Path('/run/androix/release-refresh').exists())
            if enabled or adjusted:
                adjusted = update(enabled, adjusted)
            if enabled != bool(active) or (active == 'waiting' and adjusted):
                print('Desktop performance: ' + (str(len(adjusted)) + ' threads adjusted' if enabled else 'normal'), flush=True)
                active = 'waiting' if enabled and not adjusted else enabled
            time.sleep(4)
    finally:
        if adjusted:
            update(False, adjusted)


if __name__ == '__main__':
    main()
