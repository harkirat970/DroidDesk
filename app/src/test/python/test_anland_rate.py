from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


RUNTIME = Path(__file__).parents[2] / 'main/assets/runtime'
git_bash = Path('C:/Program Files/Git/bin/bash.exe')
BASH = str(git_bash) if git_bash.exists() else shutil.which('bash')


class AnlandRateTest(unittest.TestCase):
    @unittest.skipUnless(BASH, 'Bash is required')
    def test_release_refresh_respects_prior_minimum_and_user_changes(self):
        source = (RUNTIME / 'anland-rate.sh').read_text()
        # Fake the entire Android interface. Only a temporary file is changed.
        simulation = """
am() { echo 0; }
settings() {
    case "$3" in
        get) cat minimum ;;
        put) echo "$6" > minimum ;;
        delete) echo null > minimum ;;
        *) exit 81 ;;
    esac
}
dumpsys() { echo 'mCurrentFocus=Window{ab u0 com.anland.consumer/com.anland.consumer.SecondaryActivity}'; }
sleep() {
    [ ! -f release-refresh ] || exit 82
    [ "$(cat minimum)" = 120.0 ] || exit 83
    if [ -s override ]; then cat override > minimum; fi
    touch release-refresh
}
"""
        for previous, change, expected in [('null', '', 'null'), ('60.0', '', '60.0'),
                                           ('60.0', '90.0', '90.0'), ('144.0', '', '144.0')]:
            with self.subTest(previous=previous, change=change), tempfile.TemporaryDirectory() as tmp:
                folder = Path(tmp)
                minimum = folder / 'minimum'
                minimum.write_text(previous)
                (folder / 'heartbeat').write_text('1')
                (folder / 'override').write_text(change)
                subprocess.run([BASH, '-s', '--', '.', '120'], cwd=tmp,
                               input=(simulation + source).encode(), check=True, timeout=10)
                self.assertEqual(minimum.read_text().strip(), expected)
