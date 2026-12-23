import importlib.util
from pathlib import Path
import unittest

path = Path(__file__).parents[2] / 'main/assets/runtime/performance.py'
spec = importlib.util.spec_from_file_location('performance', path)
perf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(perf)


class PerformanceTest(unittest.TestCase):
    def test_anland_focuses_on_composition_and_audio(self):
        for process in ('gnome-shell', 'Xwayland', 'pipewire', 'pipewire-pulse'):
            self.assertIn(process, perf.targets)
            self.assertEqual(perf.priority(process, process), -4)
            self.assertIsNone(perf.priority(process, 'pool-worker'))
        self.assertEqual(perf.priority('pipewire', 'data-loop.0'), -4)
        self.assertIsNone(perf.priority('gnome-shell', 'shader-compiler'))

    def test_only_valves_default_mask_is_expanded(self):
        allowed = {0, 1, 2, 3, 4, 6, 7}
        self.assertEqual(perf.steam_cpus(allowed, {2, 3, 4, 6}), allowed)
        self.assertIsNone(perf.steam_cpus(allowed, {4, 6}))
        self.assertIsNone(perf.steam_cpus(allowed, allowed))
        self.assertIsNone(perf.steam_cpus(None, {2, 3, 4, 6}))

    def test_focus_on_game_render_and_sound_threads(self):
        self.assertEqual(perf.priority('Pacify-Win64-Sh', 'wined3d_cs'), -3)
        self.assertEqual(perf.priority('game.exe', 'FAudio_AudioCli'), -3)
        self.assertIsNone(perf.priority('game.exe', 'PoolThread 8'))
        self.assertEqual(perf.priority('steamwebhelper', 'VizCompositorTh'), -4)
        self.assertIsNone(perf.priority('steamwebhelper', 'ThreadPoolForeg'))
        self.assertIsNone(perf.priority('chrome', 'ThreadPoolForeg'))
