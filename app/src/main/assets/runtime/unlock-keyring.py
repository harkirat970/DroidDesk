"""Offer one native GNOME unlock for the existing default collection."""
from gi.repository import Gio, GLib

SERVICE = 'org.freedesktop.secrets'
ROOT = '/org/freedesktop/secrets'
API = 'org.freedesktop.Secret.'


def unlock(bus):
    def call(path, interface, method, signature, *args):
        return bus.call_sync(SERVICE, path, interface, method,
                             GLib.Variant(signature, args), None,
                             Gio.DBusCallFlags.NONE, 5000, None).unpack()

    collection, = call(ROOT, API + 'Service', 'ReadAlias', '(s)', 'default')
    if collection == '/':
        return  # First login. Let GNOME create a keyring when an app needs one.
    locked, = call(collection, 'org.freedesktop.DBus.Properties', 'Get',
                   '(ss)', API + 'Collection', 'Locked')
    if not locked:
        return
    _, prompt = call(ROOT, API + 'Service', 'Unlock', '(ao)', [collection])
    if prompt == '/':
        return

    # GNOME owns the password dialog. Keep the same D-Bus connection alive
    # until the user finishes or cancels. Never read or store the password.
    loop = GLib.MainLoop()
    subscription = bus.signal_subscribe(
        SERVICE, API + 'Prompt', 'Completed', prompt, None,
        Gio.DBusSignalFlags.NONE, lambda *_: loop.quit())
    try:
        call(prompt, API + 'Prompt', 'Prompt', '(s)', '')
        GLib.timeout_add_seconds(180, loop.quit)
        loop.run()
    finally:
        bus.signal_unsubscribe(subscription)


if __name__ == '__main__':
    try:
        unlock(Gio.bus_get_sync(Gio.BusType.SESSION, None))
    except GLib.Error:
        print('Keyring unavailable at startup. Apps can retry when needed.')
