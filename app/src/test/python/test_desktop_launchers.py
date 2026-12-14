import importlib.util
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import MagicMock, patch


class DesktopLaunchers(unittest.TestCase):
    def test_telegram_override_tracks_install_and_removal(self):
        path = Path(__file__).parents[2] / 'main/assets/runtime/launchers.py'
        spec = importlib.util.spec_from_file_location('launchers', path)
        launchers = importlib.util.module_from_spec(spec)
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, XDG_RUNTIME_DIR=tmp), \
                patch.dict(sys.modules, {'gi': MagicMock(), 'gi.repository': MagicMock()}):
            spec.loader.exec_module(launchers)
            launchers.source = Path(tmp) / 'apps'
            launchers.source.mkdir()
            vendor = launchers.source / 'org.telegram.desktop.desktop'
            original = ('[Desktop Entry]\nExec=/usr/bin/telegram-desktop -- %u\n'
                        '[Desktop Action Quit]\nExec=/usr/bin/telegram-desktop -quit\n')
            vendor.write_text(original)
            launchers.sync()
            output = launchers.overrides / vendor.name
            self.assertEqual(original.replace('Exec=', 'Exec=/usr/local/bin/droiddesk-telegram '),
                             output.read_text())
            self.assertEqual(original, vendor.read_text())
            self.assertEqual('Exec=gnome-terminal', launchers.transform('Exec=gnome-terminal'))
            vendor.unlink()
            launchers.sync()
            self.assertFalse(output.exists())
