import importlib.util
import os
from pathlib import Path, PurePosixPath
import sys
import tempfile
import unittest
from unittest.mock import MagicMock, patch

runtime = Path(__file__).parents[2] / 'main/assets/runtime'


def module(name):
    spec = importlib.util.spec_from_file_location(name, runtime / (name + '.py'))
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


class DesktopCompatibility(unittest.TestCase):
    def test_wayland_electron_shortcuts(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {
                'XDG_RUNTIME_DIR': tmp, 'DROIDDESK_ANLAND_LAUNCHERS': '1'}), patch.dict(
                sys.modules, {'gi': MagicMock(), 'gi.repository': MagicMock(), 'electron': module('electron')}):
            x = module('launchers')
            folder = Path(tmp) / 'Other App'
            folder.mkdir()
            (folder / 'resources').mkdir()
            for path in ('resources/app.asar', 'icudtl.dat', 'resources.pak'):
                (folder / path).touch()
            target = folder / 'Other'
            target.write_bytes(b'\x7fELF')
            launcher = folder / 'start'
            launcher.write_bytes(b'#!/bin/sh\nexec "$(dirname "$(readlink -f "$0")")/Other" "$@"\n')
            # Exercise Linux shortcut syntax even on a Windows test host.
            class BundlePath(PurePosixPath):
                def resolve(self):
                    return self

                def __getattr__(self, key):
                    if key not in ('is_file', 'open', 'read_bytes', 'stat'):
                        raise AttributeError(key)
                    return getattr(folder.joinpath(*self.parts[3:]), key)

            x.Path = BundlePath
            executable = '/opt/Other App/Other'
            with patch.object(x.shutil, 'which', return_value='/opt/Other App/start'):
                desktop = 'Exec=env APP_LANG=en other --new-window %U'
                result = x.transform(desktop)
                self.assertIn('env APP_LANG=en ' + x.runner, result)
                self.assertTrue(result.endswith(f'"{executable}" --ozone-platform=wayland --new-window %U'))
                self.assertEqual(x.transform(result), result)
                self.assertNotIn('--no-sandbox', result)
                self.assertEqual(x.transform('Icon=other'), 'Icon=other')
                with patch('electron.trusted_helper', return_value=True):
                    self.assertEqual(x.transform(desktop), desktop)
                launcher.write_bytes(b'#!/bin/sh\nexport CUSTOM=1\nexec Other "$@"\n')
                self.assertEqual(x.transform(desktop), desktop)
            native = f'Exec="{executable}" --ozone-platform=x11 %F'
            self.assertEqual(x.transform(native), f'Exec={x.runner}"{executable}" --ozone-platform=x11 %F')
            (folder / 'resources/app.asar').unlink()
            self.assertEqual(x.transform(native), native)

    def test_window_limits(self):
        x = module('window_fit')
        h = x.Hints(flags=16, min_w=2020, min_h=1016)
        self.assertTrue(x.fit(h, 2400, 1016))
        self.assertEqual((2020, 711), (h.min_w, h.min_h))
        self.assertFalse(x.fit(h, 2400, 1016))
        fixed = x.Hints(flags=48, min_w=3000, min_h=1200, max_w=3000, max_h=1200)
        self.assertFalse(x.fit(fixed, 2400, 1016))
        self.assertFalse(x.fit(x.Hints(flags=0, min_h=3000), 2400, 1016))

    def test_renderer_selection(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, XDG_RUNTIME_DIR=tmp), \
                patch.dict(sys.modules, {'gi': MagicMock(), 'gi.repository': MagicMock()}):
            shortcuts = module('launchers')
            os.environ['ANDROIX_GPU_ACTIVE'] = '1'
            for binary in ('google-chrome-stable', 'chromium', 'obsidian', 'code', 'chatgpt'):
                original = 'Exec=/usr/bin/' + binary + ' %U'
                with patch('shutil.which', return_value='/usr/bin/' + binary):
                    result = shortcuts.transform(original)
                self.assertIn('--use-angle=gl', result)
                self.assertIn('--disable-gpu-compositing', result)
                self.assertNotIn('--no-sandbox', result)
                self.assertTrue(result.endswith(' %U'))
                self.assertEqual(result, shortcuts.transform(result))
            webapp = 'Exec=/opt/google/chrome/google-chrome --profile-directory=Default --app-id=abc'
            new = shortcuts.local_browser(webapp)
            self.assertIn('--disable-gpu-compositing', new)
            self.assertTrue(new.endswith('--profile-directory=Default --app-id=abc'))
            self.assertEqual(new, shortcuts.local_browser(new))
            os.environ.update(GALLIUM_DRIVER='zink', VK_DRIVER_FILES='/opt/androix-gpu/freedreno_icd.aarch64.json')
            migrated = shortcuts.local_browser(new)
            self.assertIn('--use-angle=vulkan', migrated)
            with patch.dict(os.environ, DROIDDESK_PIPEWIRE='1', DROIDDESK_VA_DRM='1'):
                updated = shortcuts.local_browser(migrated)
                self.assertEqual(updated.count('--enable-features='), 1)
                self.assertIn('Vulkan,WebRtcPipeWireCamera,AcceleratedVideoEncoder', updated)
                self.assertIn('--hardware-video-device-path=/dev/dri/renderD128', updated)
                self.assertEqual(updated, shortcuts.local_browser(updated))
                self.assertNotIn('--no-sandbox', updated)
            self.assertEqual(migrated, shortcuts.local_browser(updated))
            self.assertIn('--disable-vulkan-surface', migrated)
            self.assertNotIn('--disable-gpu-compositing', migrated)
            self.assertEqual(migrated, shortcuts.local_browser(migrated))
            with patch('shutil.which', return_value='/usr/bin/chatgpt'):
                self.assertIn('--use-angle=vulkan', shortcuts.transform('Exec=/usr/bin/chatgpt %U'))
            os.environ['ANDROIX_GPU_ACTIVE'] = '0'
            self.assertEqual(webapp, shortcuts.local_browser(migrated))
            with patch('shutil.which', return_value='/usr/bin/chromium'):
                self.assertIn('--disable-gpu', shortcuts.transform('Exec=/usr/bin/chromium %U'))

    def test_helper_permissions(self):
        electron = module('electron')
        with patch('os.access', return_value=True):
            for uid, mode, expected in [(0, 0o104755, True), (1000, 0o104755, False),
                                        (0, 0o104777, False), (0, 0o100755, False)]:
                file = MagicMock()
                file.stat.return_value.st_uid = uid
                file.stat.return_value.st_mode = mode
                self.assertEqual(expected, electron.trusted_helper(file))
