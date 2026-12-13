#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
[ "$(dpkg --print-architecture)" = arm64 ] || { echo 'ARM32 compatibility requires an ARM64 Debian workspace.'; exit 1; }
echo 'Checking actual ARM32 execution support…'
MODE=$(python3 - <<'PY'
import os, struct, subprocess, tempfile
# Minimal static ARM EABI executable: exit(0). No guest libraries needed.
header = b'\x7fELF' + bytes([1,1,1]) + bytes(9)
header += struct.pack('<HHIIIIIHHHHHH',2,40,1,0x10054,52,0,0x05000200,52,32,1,0,0,0)
segment = struct.pack('<IIIIIIII',1,0,0x10000,0x10000,96,96,5,4096)
code = struct.pack('<III',0xe3a00000,0xe3a07001,0xef000000)
fd, path = tempfile.mkstemp(prefix='androix-arm32-', dir='/usr/local/bin')
try:
    os.write(fd, header+segment+code); os.close(fd); os.chmod(path,0o755)
    try: native = subprocess.run([path],timeout=5,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL).returncode == 0
    except (OSError, subprocess.TimeoutExpired): native = False
    print('native' if native else 'qemu')
finally: os.unlink(path)
PY
)
dpkg --add-architecture armhf
apt-get -o Acquire::Retries=3 -o APT::Update::Error-Mode=any update
apt-get -o Acquire::Retries=3 -y --no-install-recommends install libc6:armhf libstdc++6:armhf libgcc-s1:armhf
if [ "$MODE" = qemu ]; then
    apt-get -o Acquire::Retries=3 -y --no-install-recommends install qemu-user-static
fi
install -d -m 755 /usr/share/androix
printf '%s\n' "$MODE" > /usr/share/androix/arm32-mode
cat > /usr/local/bin/androix-arm32 <<'RUN'
#!/bin/sh
set -e
[ "$#" -gt 0 ] || { echo 'Usage: androix-arm32 PROGRAM [ARGUMENTS...]'; exit 2; }
if [ "$(cat /usr/share/androix/arm32-mode)" = native ]; then exec "$@"; fi
# Explicit emulation only: never register global Android binfmt handlers.
exec /usr/bin/qemu-arm-static -L / "$@"
RUN
chmod 755 /usr/local/bin/androix-arm32
/bin/bash /run/androix/media.sh --armhf
echo "ARM32 ready ($MODE). Install packages using sudo apt install NAME:armhf."
if [ "$MODE" = qemu ]; then echo 'Use androix-arm32 PROGRAM to run single ARM32 binaries. Child programs may require explicit emulation too. ARM32 GPU acceleration is not provided.'; fi
echo ANDROIX_ARM32_COMPLETE
