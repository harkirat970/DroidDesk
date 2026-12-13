#!/usr/bin/python3
"""Browse Debian packages as the session user. Only apt runs through sudo."""
import os
from pathlib import Path
import re
import subprocess
import sys


def terminal(op, arg=''):
    subprocess.Popen(['gnome-terminal', '--title=Debian Software', '--',
                      '/usr/local/bin/drioddesk-software', '--transaction', op, arg])


def transaction(op, arg):
    if op == 'update':
        command = ['update']
    elif op == 'install' and re.fullmatch(r'[a-z0-9][a-z0-9+.-]+(:armhf|:arm64)?', arg) and not arg.endswith('-'):
        command = ['--no-remove', 'install', arg]
    elif op == 'file' and Path(arg).is_absolute() and Path(arg).is_file() and arg.endswith('.deb'):
        subprocess.run(['/usr/bin/dpkg-deb', '--show', arg], check=True)
        command = ['--no-remove', 'install', arg]
    else:
        raise ValueError('Invalid package selection')
    sudo = [] if os.getuid() == 0 else ['/usr/bin/sudo', '--']
    # A real controlling terminal handles PAM, prompts and dependency review.
    return subprocess.run(sudo + ['/usr/bin/apt-get', '-o', 'DPkg::Lock::Timeout=45'] + command).returncode


def browse():
    import gi
    gi.require_version('Gtk', '3.0')
    from gi.repository import Gtk, GLib
    from concurrent.futures import ThreadPoolExecutor
    workers = ThreadPoolExecutor(max_workers=1)
    win = Gtk.Window(title='Debian Packages')
    win.set_default_size(680, 410)
    win.connect('destroy', Gtk.main_quit)
    panel = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, margin=16)
    win.add(panel)
    bar = Gtk.Box(spacing=8)
    panel.pack_start(bar, False, False, 0)
    search = Gtk.SearchEntry(placeholder_text='Find a package by name')
    bar.pack_start(search, True, True, 0)
    for title, action in [('Search', lambda *_: query()), ('Refresh lists', lambda *_: terminal('update'))]:
        button = Gtk.Button(label=title)
        button.connect('clicked', action)
        bar.pack_start(button, False, False, 0)
    model = Gtk.ListStore(str, str)
    results = Gtk.TreeView(model=model)
    for index, label in enumerate(['Package', 'Description']):
        results.append_column(Gtk.TreeViewColumn(label, Gtk.CellRendererText(), text=index))
    scroll = Gtk.ScrolledWindow()
    scroll.add(results)
    panel.pack_start(scroll, True, True, 0)
    footer = Gtk.Box(spacing=8)
    panel.pack_start(footer, False, False, 0)
    status = Gtk.Label(xalign=0)
    footer.pack_start(status, True, True, 0)
    install = Gtk.Button(label='Install')
    footer.pack_start(install, False, False, 0)
    def select(*_):
        _, row = results.get_selection().get_selected()
        if row is not None:
            terminal('install', model[row][0])
    install.connect('clicked', select)
    results.connect('row-activated', select)
    def render(lines, message):
        model.clear()
        for line in lines:
            name, _, description = line.partition(' - ')
            model.append([name, description])
        status.set_text(message)
        search.set_sensitive(True)
        search.grab_focus()
        return False
    def lookup(term):
        pattern = re.escape(term) if term else '^(vlc|gimp|gedit|mpv|chromium|inkscape|libreoffice|audacity|krita|blender)$'
        try:
            result = subprocess.run(['apt-cache', 'search', '--names-only', '--', pattern],
                                    capture_output=True, text=True, check=True, timeout=50)
            lines = result.stdout.splitlines()
            lines.sort(key=lambda l: not l.startswith(term + ' - '))
            msg = 'Select an app to review it in Terminal.' if lines else 'No matches. Try refreshing the lists.'
            GLib.idle_add(render, lines[:200], msg)
        except (OSError, subprocess.SubprocessError):
            GLib.idle_add(render, [], 'Could not read APT. Refresh the lists and try again.')
    def query(*_):
        if search.get_sensitive():
            status.set_text('Searching…')
            search.set_sensitive(False)
            workers.submit(lookup, search.get_text().strip().lower()[:80])
    search.connect('activate', query)
    win.show_all()
    query()
    Gtk.main()


if __name__ == '__main__':
    if len(sys.argv) == 4 and sys.argv[1] == '--transaction':
        try:
            rc = transaction(*sys.argv[2:])
            print('\nDone.' if rc == 0 else '\nAPT did not finish. See the message above.')
        except (ValueError, OSError, subprocess.SubprocessError) as error:
            print(error)
        input('Press Enter to close.')
    else:
        from gi.repository import Gio
        paths = [Gio.File.new_for_commandline_arg(a).get_path() for a in sys.argv[1:]]
        local = next((Path(p) for p in paths if p and p.endswith('.deb')), None)
        if local is not None:
            if subprocess.run(['zenity', '--question', '--no-markup', '--title=Debian Package Installer',
                               '--text=Install ' + local.name + '?\nOnly install packages from sources you trust.']).returncode == 0:
                terminal('file', str(local.absolute()))
        else:
            browse()
