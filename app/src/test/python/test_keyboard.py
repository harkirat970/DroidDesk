import importlib.util
from pathlib import Path
import struct
import sys
import unittest
from unittest.mock import Mock, patch


class KeyboardTest(unittest.TestCase):
    def setUp(self):
        path = Path(__file__).parents[2] / 'main/assets/runtime/keyboard-grab.py'
        spec = importlib.util.spec_from_file_location('keyboard_grab', path)
        self.grab = importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, {'fcntl': Mock()}):
            spec.loader.exec_module(self.grab)
        self.grab.time = Mock()
        self.grab.time.clock_gettime_ns.return_value = 5_000_000_000

    def accepts(self, bus, keys, product=456):
        return self.grab.keyboard(struct.pack('HHHH', bus, 123, product, 1),
                                  keys.to_bytes(96, 'little'), 123, 456)

    def test_only_matching_usb_or_bluetooth_keyboards(self):
        keys = (1 << 64) - 1
        for bus in (3, 5):
            self.assertTrue(self.accepts(bus, keys))
            self.assertFalse(self.accepts(bus, keys, product=457))
        for bus in (0, 6, 17, 25):
            self.assertFalse(self.accepts(bus, keys))

    def test_never_grab_touch_gamepad_mouse_or_media_devices(self):
        for button in (272, 288, 304, 330):
            self.assertFalse(self.accepts(3, ((1 << 64) - 1) | (1 << button)))
        self.assertFalse(self.accepts(5, 1 << 115))

    def test_focus_lease_expires(self):
        for stamp in (b'', b'abc', struct.pack('>Q', 4350), struct.pack('>Q', 5100)):
            self.assertFalse(self.grab.fresh(stamp))
        self.assertTrue(self.grab.fresh(struct.pack('>QQ', 4700, 4900)))
