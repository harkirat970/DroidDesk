"""Focused desktop input, using one preselected evdev descriptor."""
import ctypes as c
import fcntl
import os
import re
import select
import struct
import sys
import time

EVIOCGRAB = 0x40044590
EVIOCGID = 0x80084502
EVIOCGBIT_KEY = 0x80604521
EVENT = struct.Struct('@llHHi')
DEVICE = 7


def keyboard(identity, capabilities, vendor, product):
    bus, vid, pid, _ = struct.unpack('HHHH', identity)
    if bus not in (3, 5) or (vid, pid) != (vendor, product):
        return False
    # Reject touchscreen, mouse, gamepad and media-only interfaces on a
    # composite device. Require a complete alphabetic keyboard and modifiers.
    bits = int.from_bytes(capabilities, 'little')
    letters = [*range(16, 26), *range(30, 39), *range(44, 51)]
    return (all(bits & (1 << key) for key in [*letters, 28, 29, 42, 57])
            and not any(bits & (1 << key) for key in (272, 288, 304, 330)))


def fresh(stamps):
    if len(stamps) < 8 or len(stamps) % 8:
        return False
    age = time.clock_gettime_ns(time.CLOCK_BOOTTIME) // 1000000 - int.from_bytes(stamps[-8:], 'big')
    return 0 <= age < 650


def forward(fd, display, xtst, x11):
    held = set()
    if not fresh(os.read(fd, 65536)):
        return
    fcntl.ioctl(DEVICE, EVIOCGRAB, 1)
    try:
        print('Exclusive external keyboard active.', flush=True)
        deadline = time.monotonic() + .65
        while time.monotonic() < deadline:
            ready, _, _ = select.select([fd, DEVICE], [], [], .2)
            if fd in ready:
                if not fresh(os.read(fd, 65536)):
                    break
                deadline = time.monotonic() + .65
            if DEVICE not in ready:
                continue
            events = os.read(DEVICE, EVENT.size * 32)
            if not events:
                break
            for _, _, kind, key, value in EVENT.iter_unpack(events):
                if kind == 0 and key == 3:  # SYN_DROPPED
                    return
                if kind != 1 or not 0 < key <= 247 or value not in (0, 1):
                    continue  # Let XKB handle repeats.
                if value:
                    held.add(key)
                else:
                    held.discard(key)
                xtst.XTestFakeKeyEvent(display, key + 8, value, 0)
            x11.XFlush(display)
    finally:
        os.close(DEVICE)  # Releases EVIOCGRAB, even on a disconnected device.
        for key in held:
            xtst.XTestFakeKeyEvent(display, key + 8, 0, 0)
        x11.XFlush(display)


def main(name):
    match = re.fullmatch(r'key-focus-(\d+)-(\d+)-[0-9a-f-]{36}', name)
    if not match:
        return
    if not keyboard(fcntl.ioctl(DEVICE, EVIOCGID, bytes(8)),
                    fcntl.ioctl(DEVICE, EVIOCGBIT_KEY, bytes(96)),
                    *map(int, match.groups())):
        return
    fd = os.open('/run/androix/' + name, os.O_RDONLY | os.O_NONBLOCK | os.O_NOFOLLOW)
    os.setgroups([])
    os.setgid(1000)
    os.setuid(1000)
    os.environ['XAUTHORITY'] = '/run/androix/xauthority'
    x11 = c.CDLL('libX11.so.6')
    xtst = c.CDLL('libXtst.so.6')
    x11.XOpenDisplay.restype = c.c_void_p
    display = c.c_void_p(x11.XOpenDisplay(b':0'))
    if not display:
        return
    try:
        forward(fd, display, xtst, x11)
    finally:
        x11.XCloseDisplay(display)


if __name__ == '__main__':
    try:
        main(sys.argv[1])
    except OSError:
        print('External keyboard released or unavailable. Android input remains active.')
