#!/usr/bin/python3
"""Per-user Anland defaults. Never rewrite an existing display configuration."""
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from gi.repository import Gio, GLib

service = 'org.gnome.Mutter.DisplayConfig'
proxy = Gio.DBusProxy.new_for_bus_sync(Gio.BusType.SESSION, Gio.DBusProxyFlags.NONE,
                                     None, service, '/org/gnome/Mutter/DisplayConfig', service, None)
marker = Path.home() / '.config/droiddesk-scale-v1'
settings = marker.parent / 'monitors.xml'


def saved_scale(path):
    """Carry a single Anland scale across orientation/rate changes for this login only."""
    try:
        root = ET.parse(path)
        displays = root.findall('./configuration/logicalmonitor')
        if len(displays) != 1 or displays[0].findtext('monitor/monitorspec/vendor') != 'Anland':
            return None
        return float(displays[0].findtext('scale', '1'))
    except (OSError, ValueError, ET.ParseError):
        return None


if settings.exists() or not marker.exists():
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
            saved = settings.exists()
            scale = saved_scale(settings) if saved else 2.0
            if scale is None or not any(abs(s - scale) < 0.01 for s in mode[5]):
                break
            if abs(logical[0][2] - scale) >= 0.01:
                monitor = (monitors[0][0][0], mode[0], {})
                params = GLib.Variant('(uua(iiduba(ssa{sv}))a{sv})',
                    (serial, 1 if saved else 2, [(0, 0, scale, logical[0][3], True, [monitor])], {}))
                proxy.call_sync('ApplyMonitorsConfig', params, 0, 4000, None)
            if settings.exists() and not marker.exists():
                marker.touch()
            break
        except (GLib.Error, StopIteration):
            time.sleep(1)
