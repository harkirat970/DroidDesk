"""Unlock an existing default keyring with an opt-in, stdin-only secret."""
import sys
from gi.repository import Gio, GLib

SERVICE = 'org.freedesktop.secrets'
ROOT = '/org/freedesktop/secrets'
API = 'org.freedesktop.Secret.'


def unlock(bus, password):
    if not password:
        return False

    def call(path, interface, method, signature, *args):
        return bus.call_sync(SERVICE, path, interface, method,
                             GLib.Variant(signature, args), None,
                             Gio.DBusCallFlags.NONE, 5000, None).unpack()

    collection, = call(ROOT, API + 'Service', 'ReadAlias', '(s)', 'default')
    if collection == '/':
        return False  # Never replace a user's existing password store.

    def locked():
        return call(collection, 'org.freedesktop.DBus.Properties', 'Get',
                    '(ss)', API + 'Collection', 'Locked')[0]

    if not locked():
        return True
    # Bookworm's GNOME Keyring implements this non-interactive method.
    # Never create a blank keyring or fall back to an unencrypted store.
    _, session = call(ROOT, API + 'Service', 'OpenSession', '(sv)',
                      'plain', GLib.Variant('s', ''))
    try:
        call(ROOT, 'org.gnome.keyring.InternalUnsupportedGuiltRiddenInterface',
             'UnlockWithMasterPassword', '(o(oayays))', collection,
             (session, b'', password, 'text/plain'))
        return not locked()
    finally:
        call(session, API + 'Session', 'Close', '()')


if __name__ == '__main__':
    secret = sys.stdin.buffer.read(2049)
    if secret:
        try:
            if len(secret) > 2048 or not unlock(Gio.bus_get_sync(Gio.BusType.SESSION, None), secret):
                print('Keyring remains locked. Check the saved password in Settings.')
            else:
                print('GNOME default keyring unlocked.')
        except GLib.Error:
            print('Keyring unlock failed. Check the saved password in Settings.')
        finally:
            del secret
