"""Prioritize selected UI threads in this Debian mount namespace only."""
import os
from pathlib import Path
import time

config = Path('/run/androix/devices')
namespace = os.stat('/proc/self/ns/mnt').st_ino
targets = {'gnome-shell', 'Xwayland', 'firefox-esr', 'RDD Process', 'Web Content',
           'Isolated Web Co', 'code', 'steamwebhelper', 'vlc', 'mpv', 'chrome',
           'chromium', 'prismlauncher', 'pulseaudio', 'telegram-deskto'}
adjusted = {}
active = False
while config.is_file() and not Path('/run/androix/stop').exists():
    enabled = 'performance' in config.read_text().splitlines()
    if enabled or adjusted:
        seen = {}
        for entry in Path('/proc').glob('[0-9]*'):
            try:
                if entry.stat().st_uid != 1000 or (entry / 'ns/mnt').stat().st_ino != namespace:
                    continue
                process = (entry / 'comm').read_text().strip()
                if process not in targets:
                    continue
                for thread in (entry / 'task').iterdir():
                    tid = int(thread.name)
                    # Only boost browser presentation and audio threads.
                    # Avoid competing with Mutter by promoting all tabs.
                    if process in {'chrome', 'chromium', 'pulseaudio'} and (
                            thread / 'comm').read_text().strip() not in {
                            'Compositor', 'VizCompositorTh', 'AudioThread', 'AudioOutputDevi',
                            'CrAudioMain', 'threaded-ml', 'alsa-sink', 'pipe-sink'}:
                        continue
                    key = (tid, (thread / 'stat').read_text().rsplit(')', 1)[1].split()[19])
                    current = os.getpriority(os.PRIO_PROCESS, tid)
                    if enabled and key in adjusted:
                        seen[key] = adjusted[key]
                    elif enabled and 0 <= current < 5:
                        os.setpriority(os.PRIO_PROCESS, tid, -4)
                        seen[key] = current
                    elif not enabled and key in adjusted and current == -4:
                        os.setpriority(os.PRIO_PROCESS, tid, adjusted[key])
            except (OSError, IndexError, ValueError):
                continue
        adjusted = seen
    if (enabled and (active is False or (adjusted and active == 'waiting'))) or (not enabled and active):
        print('Desktop performance: ' + (str(len(adjusted)) + ' UI threads prioritized' if enabled else 'normal'), flush=True)
        active = enabled if not enabled or adjusted else 'waiting'
    time.sleep(4)
