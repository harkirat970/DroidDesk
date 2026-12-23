import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('proton', Path(__file__).parents[2] / 'main/assets/runtime/proton.py')
proton = importlib.util.module_from_spec(spec)
spec.loader.exec_module(proton)


class ProtonTest(unittest.TestCase):
    def test_arkham_uses_turnip_only_on_supported_image(self):
        with patch.object(Path, 'is_file', return_value=True), patch.object(Path, 'is_char_device', return_value=True):
            env = {}
            proton.game_environment(env, '35140')
            self.assertEqual(env['PROTON_USE_WINED3D'], '0')
            self.assertIn('freedreno', env['VK_DRIVER_FILES'])
            self.assertEqual(env['DXVK_CONFIG'], 'd3d9.maxFrameRate = 30; d3d9.maxFrameLatency = 1')
            self.assertEqual(env['TU_DEBUG'], 'noubwc')
            env = {'TU_DEBUG': 'sysmem', 'DXVK_CONFIG': 'd3d9.presentInterval = 1'}
            proton.game_environment(env, '35140')
            self.assertEqual(env['TU_DEBUG'], 'sysmem')
            self.assertEqual(env['DXVK_CONFIG'], 'd3d9.presentInterval = 1')
            for key in ('VK_DRIVER_FILES', 'VK_ICD_FILENAMES'):
                env = {key: 'custom.json'}
                proton.game_environment(env, '35140')
                self.assertEqual(env, {key: 'custom.json', 'PROTON_USE_WINED3D': '1'})
            for other in ('356520', '967050', None):
                env = {}
                proton.game_environment(env, other)
                self.assertEqual(env, {'PROTON_USE_WINED3D': '1'})
            for key in ('PROTON_USE_WINED3D', 'PROTON_USE_WINED3D11'):
                env = {key: '1'}
                proton.game_environment(env, '35140')
                self.assertEqual(env, {key: '1'})
            env = {'DXVK_FRAME_RATE': '45'}
            proton.game_environment(env, '35140')
            self.assertNotIn('DXVK_CONFIG', env)
        with patch.object(Path, 'is_file', return_value=False):
            env = {}
            proton.game_environment(env, '35140')
            self.assertEqual(env, {'PROTON_USE_WINED3D': '1'})

    def test_arm64_repair_ignores_x86_and_only_requests_missing_tools(self):
        with tempfile.TemporaryDirectory() as directory, patch.dict(proton.os.environ, {}, clear=True):
            base = Path(directory)
            common = base / 'steamapps/common'
            (common / 'Proton - Experimental/files/bin').mkdir(parents=True)
            (common / 'SteamLinuxRuntime_4').mkdir()
            self.assertEqual(set(proton.missing_tools(base)), {'4628740', '4185400'})
            wine = common / 'Proton 11.0 (ARM64)/files/bin-arm64/wine'
            wine.parent.mkdir(parents=True)
            wine.touch()
            with patch.object(proton.shutil, 'which', return_value='zenity'), patch.object(
                    proton.subprocess, 'run') as run:
                run.return_value.returncode = 1
                proton.offer_tools(base)
                self.assertEqual(run.call_count, 1)
                run.return_value.returncode = 0
                proton.offer_tools(base)
                self.assertEqual(run.call_args.args[0][-1], 'steam://install/4185400')
                runtime = common / 'SteamLinuxRuntime_4-arm64/steamrt4_platform_test/files/lib/aarch64-linux-gnu'
                runtime.mkdir(parents=True)
                for lib in ('ld-linux-aarch64.so.1', 'libc.so.6'):
                    (runtime / lib).touch()
                run.reset_mock()
                proton.offer_tools(base)
                run.assert_not_called()

    def test_two_launches_restore_the_verified_binary_even_after_a_crash(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(
                proton.os, 'confstr', return_value='glibc 2.36', create=True):
            base = Path(folder)
            wrapper = base / 'linuxarm64/steam-launch-wrapper'
            wrapper.parent.mkdir()
            original = b'\x7fELF\0GLIBC_2.38'
            wrapper.write_bytes(original)
            proton.register_wrapper(base)  # Interrupted previous session
            for _ in range(2):
                proton.restore_wrapper(base)
                self.assertEqual(wrapper.read_bytes(), original)
                proton.register(base)
                self.assertEqual(wrapper.read_bytes(), original)
                proton.register_wrapper(base)
                self.assertIn(b'SteamLinuxRuntime_4-arm64', wrapper.read_bytes())
                proton.restore_wrapper(base)
                self.assertEqual(wrapper.read_bytes(), original)

    def test_restoration_preserves_an_update_and_rejects_a_damaged_backup(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(
                proton.os, 'confstr', return_value='glibc 2.36', create=True):
            base = Path(folder)
            wrapper = base / 'linuxarm64/steam-launch-wrapper'
            wrapper.parent.mkdir()
            wrapper.write_bytes(b'\x7fELF\0GLIBC_2.38')
            proton.register_wrapper(base)
            next(wrapper.parent.glob('*.valve-*')).write_bytes(b'corrupt')
            with self.assertRaisesRegex(ValueError, 'checksum'):
                proton.restore_wrapper(base)
            wrapper.write_bytes(b'updated')
            proton.restore_wrapper(base)
            self.assertEqual(wrapper.read_bytes(), b'updated')

    def test_wrapper_preserves_valve_files_and_refreshes_after_update(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(
                proton.os, 'confstr', return_value='glibc 2.36', create=True):
            path = Path(folder)
            wrapper = path / 'linuxarm64/steam-launch-wrapper'
            wrapper.parent.mkdir()
            original = b'\x7fELF\0GLIBC_2.38'
            for version in (b'1', b'2'):
                wrapper.write_bytes(original + version)
                proton.register_wrapper(path)
                managed = wrapper.read_bytes()
                self.assertIn(b'SteamLinuxRuntime_4-arm64', managed)
                self.assertIn(b'PROTON', managed)
                proton.register_wrapper(path)
                self.assertEqual(managed, wrapper.read_bytes())
            self.assertEqual({p.read_bytes() for p in wrapper.parent.glob('*.valve-*')},
                             {original + b'1', original + b'2'})

    def test_unrelated_wrapper_is_preserved(self):
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder)
            wrapper = base / 'linuxarm64/steam-launch-wrapper'
            wrapper.parent.mkdir()
            wrapper.write_bytes(b'#!/bin/sh\ncustom')
            proton.register_wrapper(base)
            self.assertEqual(wrapper.read_bytes(), b'#!/bin/sh\ncustom')

    def test_wine_loader(self):
        original = b'\x7fELF\x02\x01' + bytes(12) + b'\xb7\0/lib/ld-linux-aarch64.so.1\0more'
        result = proton.wine_binary(original, '/run/user/1000/dpa51993/l')
        self.assertEqual(len(result), len(original))
        self.assertIn(b'/run/user/1000/dpa51993/l\0', result)
        self.assertTrue(result.endswith(b'more'))
        for broken in [original * 2, original[1:], original.replace(b'\xb7', b'\x03')]:
            with self.assertRaises(ValueError):
                proton.wine_binary(broken, '/ld')
        with self.assertRaises(ValueError):
            proton.wine_binary(original, '/ld' * 30)

    def test_register_twice(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder)
            proton.register(path)
            proton.register(path)
            tool = path / 'compatibilitytools.d/DriodDesk'
            self.assertIn('drioddesk-proton', (tool / 'compatibilitytool.vdf').read_text())
            self.assertNotIn('require_tool_appid', (tool / 'toolmanifest.vdf').read_text())
            self.assertIn('"$@"', (tool / 'launch').read_text())
            with self.assertRaisesRegex(ValueError, 'Proton 11'):
                proton.locate(path)

    def test_port_of_call_only(self):
        args = ['waitforexitandrun', '/games/Port of Call/PortOfCall.exe']
        self.assertEqual(proton.game_args(args, '356520'), args + ['-force-d3d11'])
        self.assertEqual(proton.game_args(args, '999'), args)
        explicit = args + ['-force-opengl']
        self.assertEqual(proton.game_args(explicit, '356520'), explicit)
        setup = ['run', 'setup.exe']
        self.assertEqual(proton.game_args(setup, '356520'), setup)


if __name__ == '__main__':
    unittest.main()
