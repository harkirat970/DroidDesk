"""Give maximized X11 clients room to restore on a scaled phone display."""
import ctypes as C


class Hints(C.Structure):
    _fields_ = [('flags', C.c_long)] + [(k, C.c_int) for k in (
        'x', 'y', 'width', 'height', 'min_w', 'min_h', 'max_w', 'max_h',
        'inc_w', 'inc_h', 'min_x', 'min_y', 'max_x', 'max_y', 'base_w', 'base_h', 'gravity')]


def fit(hints, width, height):
    # ICCCM PMinSize and PMaxSize. Preserve fixed-size dialogs and increments.
    if not hints.flags & 16 or width <= 0 or height <= 0:
        return False
    changed = False
    for axis, size in [('w', width), ('h', height)]:
        key = 'min_' + axis
        minimum = getattr(hints, key)
        if hints.flags & 32 and getattr(hints, 'max_' + axis) == minimum:
            continue
        if minimum >= size:
            setattr(hints, key, max(1, size * 7 // 10))
            changed = True
    return changed


def watch():
    import gi
    gi.require_version('Gdk', '3.0')
    from gi.repository import Gdk, GdkX11, GLib
    screen = Gdk.Screen.get_default()
    if not screen or not isinstance(screen.get_display(), GdkX11.X11Display):
        return
    display = screen.get_display()
    gdk = C.CDLL('libgdk-3.so.0')
    gdk.gdk_display_get_default.restype = C.c_void_p
    gdk.gdk_x11_display_get_xdisplay.restype = C.c_void_p
    conn = C.c_void_p(gdk.gdk_x11_display_get_xdisplay(C.c_void_p(gdk.gdk_display_get_default())))
    x = C.CDLL('libX11.so.6')
    if not conn:
        return

    def adjust():
        win = screen.get_active_window()
        if win is None or win.get_type_hint() != Gdk.WindowTypeHint.NORMAL:
            return False
        monitor = display.get_monitor_at_window(win)
        area = monitor.get_workarea()
        scale = monitor.get_scale_factor()
        xid, hints = C.c_ulong(win.get_xid()), Hints()
        # A splash window can disappear between focus and the property read.
        display.error_trap_push()
        try:
            if (x.XGetWMNormalHints(conn, xid, C.byref(hints), C.byref(C.c_long()))
                    and fit(hints, area.width * scale, area.height * scale)):
                x.XSetWMNormalHints(conn, xid, C.byref(hints))
                display.flush()
        finally:
            display.error_trap_pop_ignored()
        return False

    # Subscribe on a separate connection so GTK retains its own event mask.
    x.XOpenDisplay.restype = C.c_void_p
    events = C.c_void_p(x.XOpenDisplay(None))
    if not events:
        return
    root = screen.get_root_window().get_xid()
    atoms = {x.XInternAtom(events, name, 0) for name in (b'_NET_ACTIVE_WINDOW', b'_NET_WORKAREA')}
    x.XSelectInput(events, root, 1 << 22)  # PropertyChangeMask
    x.XFlush(events)

    def changed(fd, condition):
        if condition & (GLib.IO_HUP | GLib.IO_ERR):
            return False
        event = (C.c_long * 24)()  # XEvent, including its padding
        refresh = False
        while x.XPending(events):
            x.XNextEvent(events, C.byref(event))
            if event[0] & 0xffffffff == 28 and event[5] in atoms:
                refresh = True
        if refresh:
            adjust()
            GLib.timeout_add(650, adjust)
        return True

    GLib.io_add_watch(x.XConnectionNumber(events), GLib.PRIORITY_DEFAULT,
                      GLib.IO_IN | GLib.IO_HUP | GLib.IO_ERR, changed)
    adjust()


if __name__ == '__main__':
    # Blender 3.4 allocates its first GL surface at full screen size before
    # Mutter adds decorations. Request a drawable that fits on the first frame.
    import os
    import sys
    import gi
    gi.require_version('Gdk', '3.0')
    from gi.repository import Gdk
    display = Gdk.Display.get_default()
    monitor = display.get_primary_monitor() if display else None
    args = sys.argv[1:]
    if monitor:
        area = monitor.get_workarea()
        scale = monitor.get_scale_factor()
        width, height = area.width * scale, area.height * scale
        if width >= 800 and height >= 540:
            args[1:1] = ['-p', str(width // 20), str(height // 25),
                         str(width * 9 // 10), str(height - 96 * scale)]
    os.execvp(args[0], args)
