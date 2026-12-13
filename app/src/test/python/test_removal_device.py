"""Optional integration test. Set DROIDDESK_ADB to run on an Android device."""
import os
from pathlib import Path
import subprocess
import unittest

ADB = os.environ.get("DROIDDESK_ADB")
SCRIPT = Path(__file__).parents[2] / "main/assets/runtime/delete-installation.sh"


@unittest.skipUnless(ADB, "requires DROIDDESK_ADB")
class RemovalTest(unittest.TestCase):
    def test_disposable_workspace(self):
        fixture = r"""
set -eu
tmp=$(mktemp -d /data/local/tmp/dd-removal.XXXXXXXX)
cd -P "$tmp"
case "$PWD" in /data/local/tmp/dd-removal.????????) ;; *) exit 2 ;; esac
cat > remove.sh <<'SCRIPT_END'
__SCRIPT__
SCRIPT_END
mkdir -p debian/rootfs debian-proot/rootfs/home debian-proot/vm debian-proot/control
touch debian/rootfs/keep debian-proot/vm/keep debian-proot/installed debian-proot/extracted
touch debian-proot/rootfs/home/document
ln -s "$PWD/debian/rootfs" debian-proot/rootfs/home/link
chmod 500 debian-proot/rootfs/home
target="$PWD/debian-proot"
if sh -s -- "$target" debian < remove.sh; then exit 3; fi
if sh -s -- "$target" debian-proot /proc/self/exe < remove.sh; then exit 4; fi
test -e debian-proot/installed
sh -s -- "$target" debian-proot "$PWD/missing-loader" < remove.sh
for item in rootfs control installed extracted; do test ! -e "debian-proot/$item"; done
test -e debian-proot/vm/keep
test -e debian/rootfs/keep
mkdir partial
ln -s "$PWD/debian" partial/debian-proot
if sh -s -- "$PWD/partial/debian-proot" debian-proot "$PWD/missing-loader" < remove.sh; then exit 5; fi
test -e debian/rootfs/keep
rm partial/debian-proot debian/rootfs/keep debian-proot/vm/keep remove.sh
rmdir partial debian/rootfs debian debian-proot/vm debian-proot
cd ..
rmdir "$tmp"
echo PASS
"""
        result = subprocess.run(
            [ADB, "shell", "-T", "sh", "-s"],
            input=fixture.replace("__SCRIPT__", SCRIPT.read_text()).encode(),
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30,
        )
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn(b"PASS", result.stdout)
