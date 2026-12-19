import hashlib
import io
import os
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path
import importlib.util

spec = importlib.util.spec_from_file_location('steam', Path(__file__).parents[2] / 'main/assets/runtime/steam-install.py')
steam = importlib.util.module_from_spec(spec)
spec.loader.exec_module(steam)


class SteamTest(unittest.TestCase):
    def setUp(self):
        # Windows build hosts may not allow symlinks. Exercise real links
        # on Debian where the installer runs.
        if os.name == 'nt':
            self.enterContext(patch.object(Path, 'symlink_to'))
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.home = Path(root.name)
        self.files = {}
        self.manifest = ''
        for package, member in zip(steam.PACKAGES, ['steam.sh', r'steamrtarm64\steam']):
            buffer = io.BytesIO()
            with zipfile.ZipFile(buffer, 'w') as f:
                f.writestr(member, b'\x7fELF\x02\x01' + bytes(12) + b'\xb7\x00')
            blob = buffer.getvalue()
            name = package + '.zip.' + 'd' * 40
            self.files[name] = blob
            self.manifest += f'"{package}"\n{{\n"file" "{name}"\n"sha2" "{hashlib.sha256(blob).hexdigest()}"\n}}\n'
        self.files['steam_client_linuxarm64'] = self.manifest.encode()
        self.enterContext(patch.object(steam, 'fetch', lambda filename, path, limit: path.write_bytes(self.files[filename])))

    def test_bootstrap_with_existing_channel(self):
        beta = self.home / '.local/share/Steam/package/beta'
        beta.parent.mkdir(parents=True)
        beta.write_text('publicbeta\n')
        steam.install(self.home)
        self.assertTrue((self.home / '.local/share/Steam/steamrtarm64/steam').is_file())
        self.assertEqual(beta.read_text(), 'publicbeta\n')

    def test_bootstrap_and_reuse(self):
        steam.install(self.home)
        self.assertTrue((self.home / '.local/share/Steam/steamrtarm64/steam').is_file())
        if os.name != 'nt':
            self.assertTrue((self.home / '.steam/sdkarm64').is_symlink())
        self.files.clear()
        steam.install(self.home)
        self.assertTrue((self.home / '.local/share/applications/drioddesk-steam.desktop').exists())

    def test_checksum_failure_keeps_home_clean(self):
        self.files[next(iter(self.files))] = b'invalid'
        with self.assertRaisesRegex(ValueError, 'checksum'):
            steam.install(self.home)
        self.assertFalse((self.home / '.local/share/Steam').exists())

    def test_preserve_existing(self):
        base = self.home / '.local/share/Steam'
        base.mkdir(parents=True)
        (base / 'test').write_text('keep')
        with self.assertRaisesRegex(ValueError, 'Existing Steam data'):
            steam.install(self.home)
        self.assertEqual((base / 'test').read_text(), 'keep')

    def test_migrate_only_known_launcher(self):
        steam.install(self.home)
        launcher = self.home / '.local/share/applications/steam.desktop'
        command = 'Exec=' + str(self.home / '.local/share/Steam/steamrtarm64/steam') + ' %U\n'
        launcher.write_text(command)
        self.assertTrue(steam.update_existing_launcher(self.home))
        self.assertEqual(launcher.with_suffix('.desktop.before-drioddesk').read_text(), command)
        launcher.write_text('Exec=my-custom-steam\n')
        self.assertFalse(steam.update_existing_launcher(self.home))
        self.assertEqual(launcher.read_text(), 'Exec=my-custom-steam\n')


if __name__ == '__main__':
    unittest.main()
