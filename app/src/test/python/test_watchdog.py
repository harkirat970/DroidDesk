"""Exercise the guest watchdog without touching the host's service manager."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

RUNTIME = Path(__file__).parents[2] / "main/assets/runtime"
GIT_BASH = Path("C:/Program Files/Git/bin/bash.exe")
BASH = str(GIT_BASH) if GIT_BASH.exists() else shutil.which("bash")


@unittest.skipUnless(BASH, "Bash is required for the guest session tests")
class WatchdogTest(unittest.TestCase):
    def simulate(self, ticks, mode="anland"):
        source = (RUNTIME / "container-watchdog.sh").read_text(encoding="utf-8")
        script = """
tick=0
sleep() {
    tick=$((tick+1))
    [ "$tick" -le 30 ] || exit 88
    case "$tick" in
""" + ticks + """
    esac
    return 0
}
systemctl() {
    printf '%s %s\\n' "$tick" "$*"
}
""" + source.replace("/run/androix/", "./")
        with tempfile.TemporaryDirectory() as folder:
            return subprocess.run(
                [BASH, "-s", "--", mode], input=script.encode(),
                cwd=folder, capture_output=True, timeout=12, check=True
            ).stdout.decode().strip()

    def test_disappearing_owner(self):
        self.assertEqual("7 --no-block start exit.target",
                         self.simulate("1) echo 1 >heartbeat ;;"))

    def test_one_update_resets_the_grace_period(self):
        self.assertEqual("12 --no-block start exit.target",
                         self.simulate("1|6) echo $tick >heartbeat ;;"))

    def test_explicit_stop_during_live_session(self):
        self.assertEqual("15 --no-block start exit.target",
                         self.simulate("15) touch stop ;; *) echo $tick >heartbeat ;;"))

    def test_x11_grace_period_unchanged(self):
        self.assertEqual("24 --no-block start exit.target",
                         self.simulate("1) echo 1 >heartbeat ;;", ""))
