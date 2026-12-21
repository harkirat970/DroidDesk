"""Exercise the shipped scale helper without connecting to a live GNOME session."""
from pathlib import Path
import runpy
import sys
import tempfile
import types
import unittest
from unittest.mock import patch

SCALE = Path(__file__).parents[2] / "main/assets/runtime/anland-scale.py"


class ScaleTest(unittest.TestCase):
    def apply(self, saved=None, current=1, vendor="Anland"):
        calls = []

        def call(name, params, *_):
            if name == "GetCurrentState":
                mode = ("2400x1080", 2400, 1080, 60, 1, [1, 2], {"is-current": True})
                return types.SimpleNamespace(unpack=lambda: (
                    7, [(("Meta-0", vendor), [mode])], [(0, 0, current, 0)], {}))
            self.assertEqual(name, "ApplyMonitorsConfig")
            calls.append((params[1], params[2][0][2]))

        proxy = types.SimpleNamespace(call_sync=call)
        gio = types.SimpleNamespace(
            DBusProxy=types.SimpleNamespace(new_for_bus_sync=lambda *_: proxy),
            BusType=types.SimpleNamespace(SESSION=0), DBusProxyFlags=types.SimpleNamespace(NONE=0))
        lib = types.SimpleNamespace(Variant=lambda _, v: v, Error=RuntimeError)
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            config = home / ".config"
            config.mkdir()
            xml = config / "monitors.xml"
            if saved is not None:
                xml.write_text(saved)
                (config / "droiddesk-scale-v1").touch()
            with patch.dict(sys.modules, {"gi.repository": types.SimpleNamespace(Gio=gio, GLib=lib)}), \
                    patch.object(Path, "home", return_value=home), patch("time.sleep"):
                runpy.run_path(str(SCALE))
            if saved is not None:
                self.assertEqual(saved, xml.read_text())
        return calls

    def test_new_display_and_explicit_preferences(self):
        self.assertEqual([(2, 2)], self.apply())
        screen = ("<logicalmonitor><scale>2</scale><monitor><monitorspec><vendor>Anland</vendor>"
                  "</monitorspec></monitor></logicalmonitor>")
        saved = "<monitors><configuration>" + screen + "</configuration></monitors>"
        self.assertEqual([(1, 2)], self.apply(saved))
        self.assertEqual([], self.apply(saved, current=2))
        self.assertEqual([], self.apply(saved.replace(">2<", ">1<")))
        self.assertEqual([], self.apply(saved.replace(screen, screen + screen)))
        self.assertEqual([], self.apply("<broken"))
        self.assertEqual([], self.apply(vendor="External"))
