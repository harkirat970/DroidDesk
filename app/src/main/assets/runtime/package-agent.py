"""Debian Software authentication for desktops without a logind seat.

PolicyKit can register an agent for an individual process. Its own pkttyagent
and PAM handle authentication inside a local terminal. No credentials cross
the Android bridge, command line, files or session log.
"""
import os
from pathlib import Path
import signal

import gi
gi.require_version('Gtk', '3.0')
gi.require_version('Vte', '2.91')
from gi.repository import GLib, Gtk, Vte

agents = {}
trusted = {'/usr/bin/gnome-software', '/usr/bin/gpk-application', '/usr/bin/gpk-update-viewer'}


class Agent:
    def __init__(self, pid, start):
        self.target = (pid, start)
        self.window = Gtk.Window(title='Debian Software · Authentication')
        self.window.set_position(Gtk.WindowPosition.CENTER)
        self.window.set_keep_above(True)
        self.window.set_resizable(False)
        self.term = Vte.Terminal()
        self.term.set_size(60, 9)
        self.term.set_margin_start(12)
        self.term.set_margin_end(12)
        self.term.set_margin_top(12)
        self.term.set_margin_bottom(12)
        self.window.add(self.term)
        self.window.connect('delete-event', self.close)
        self.term.connect('contents-changed', self.changed)
        self.term.connect('child-exited', self.exited)
        self.term.set_scrollback_lines(0)
        self.term.show()
        self.window.realize()
        self.term.realize()
        self.challenge = False
        ok, self.child = self.term.spawn_sync(
            Vte.PtyFlags.DEFAULT, '/', ['/usr/bin/pkttyagent',
            '--process', f'{pid},{start}'], ['LC_ALL=C.UTF-8'], GLib.SpawnFlags.DEFAULT,
            None, None, None)
        if not ok:
            raise RuntimeError('PolicyKit agent failed to start')

    def changed(self, terminal):
        # Only react to pkttyagent's status lines. The PAM prompt has echo off.
        text = terminal.get_text(None, None)[0] or ''
        begin = text.rfind('==== AUTHENTICATING FOR')
        end = text.rfind('==== AUTHENTICATION ')
        if begin > end and not self.challenge:
            self.challenge = True
            self.window.show_all()
            self.window.present()
            terminal.grab_focus()
        elif end > begin and self.challenge:
            self.challenge = False
            self.window.hide()

    def close(self, *_):
        if self.child:
            try:
                os.kill(self.child, signal.SIGTERM)
            except ProcessLookupError:
                pass
        self.window.hide()
        return True

    def exited(self, *_):
        self.child = None
        self.window.destroy()
        agents.pop(self.target, None)


def scan():
    current = set()
    for process in Path('/proc').glob('[0-9]*'):
        try:
            if process.stat().st_uid != os.getuid():
                continue
            if (process / 'comm').read_text().strip() not in ('gnome-software', 'gpk-application', 'gpk-update-view'):
                continue
            if os.readlink(process / 'exe') not in trusted:
                continue
            start = int((process / 'stat').read_text().rsplit(')', 1)[1].split()[19])
            key = (int(process.name), start)
            current.add(key)
            if key not in agents:
                agents[key] = Agent(*key)
        except (OSError, IndexError, ValueError, GLib.Error):
            continue
    for key in set(agents) - current:
        agents[key].close()
    return True


if __name__ == '__main__':
    scan()
    GLib.timeout_add_seconds(2, scan)
    Gtk.main()
