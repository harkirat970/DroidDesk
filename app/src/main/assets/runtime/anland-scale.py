#!/usr/bin/python3
"""Per-user Anland defaults. Never rewrite an existing display configuration."""
import os
import time
from pathlib import Path
from gi.repository import Gio, GLib

service = 'org.gnome.Mutter.DisplayConfig'
proxy = Gio.DBusProxy.new_for_bus_sync(Gio.BusType.SESSION, Gio.DBusProxyFlags.NONE,
                                     None, service, '/org/gnome/Mutter/DisplayConfig', service, None)
marker = Path.home() / '.config/droiddesk-scale-v1'
if not marker.exists():
    # The broker can advertise a bootstrap mode before Anland attaches.
    time.sleep(3)
    for attempt in range(35):
        try:
            serial, monitors, logical, props = proxy.call_sync('GetCurrentState', None, 0, 2500, None).unpack()
            if not monitors:
                time.sleep(1)
                continue
            if len(monitors) != 1 or len(logical) != 1 or monitors[0][0][1] != 'Anland':
                break
            mode = next(m for m in monitors[0][1] if m[-1].get('is-current'))
            if not any(abs(s - 2) < 0.01 for s in mode[5]):
                break
            if logical[0][2] != 2 and not (marker.parent / 'monitors.xml').exists():
                monitor = (monitors[0][0][0], mode[0], {})
                params = GLib.Variant('(uua(iiduba(ssa{sv}))a{sv})',
                    (serial, 2, [(0, 0, 2.0, logical[0][3], True, [monitor])], {}))
                proxy.call_sync('ApplyMonitorsConfig', params, 0, 4000, None)
            if (marker.parent / 'monitors.xml').exists():
                marker.touch()
            break
        except (GLib.Error, StopIteration):
            time.sleep(1)
