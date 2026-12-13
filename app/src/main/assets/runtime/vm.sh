#!/bin/bash
set -euo pipefail
test -c /dev/kvm || { echo 'KVM unavailable'; exit 1; }
export DEBIAN_FRONTEND=noninteractive
ARCH=$(dpkg --print-architecture)
if [ "$ARCH" = arm64 ]; then
    PACKAGE=qemu-system-arm
    QEMU=qemu-system-aarch64
    MACHINE=(-machine virt,gic-version=host -bios /usr/share/AAVMF/AAVMF_CODE.fd)
    FIRMWARE=qemu-efi-aarch64
else
    PACKAGE=qemu-system-x86
    QEMU=qemu-system-x86_64
    MACHINE=(-machine q35)
    FIRMWARE=seabios
fi
if ! command -v "$QEMU" >/dev/null; then
    apt-get update
    apt-get -y --no-install-recommends install "$PACKAGE" "$FIRMWARE" qemu-utils python3
fi
qemu-img info --output=json /run/guest.qcow2 | python3 -c 'import json,sys; d=json.load(sys.stdin); assert d["format"]=="qcow2" and not d.get("backing-filename"), "Unsupported disk or backing file"'
"$QEMU" "${MACHINE[@]}" -accel kvm -cpu host -m 2048 -smp 2 \
    -drive file=/run/guest.qcow2,format=qcow2,if=virtio \
    -device virtio-gpu-pci -device qemu-xhci -device usb-kbd -device usb-tablet \
    -nic user,model=virtio-net-pci -vnc 127.0.0.1:1,password=on \
    -qmp unix:/tmp/androix-qmp,server=on,wait=off -serial file:/tmp/vm-serial.log &
VM_PID=$!
trap 'kill "$VM_PID" 2>/dev/null || true' EXIT
python3 - <<'PY'
import socket,time,json
for _ in range(60):
    try:
        s=socket.socket(socket.AF_UNIX); s.connect('/tmp/androix-qmp'); break
    except OSError:
        s.close(); time.sleep(1)
else: raise RuntimeError('KVM/QEMU startup failed')
f=s.makefile('rwb'); json.loads(f.readline())
def command(name,args=None):
    message={'execute':name}
    if args: message['arguments']=args
    f.write((json.dumps(message)+'\n').encode()); f.flush()
    while True:
        result=json.loads(f.readline())
        if 'error' in result: raise RuntimeError(result['error'])
        if 'return' in result: return
command('qmp_capabilities')
command('set_password',{'protocol':'vnc','password':open('/run/androix/password').read().strip()})
f.close();s.close()
PY
websockify --web=/usr/share/novnc/ 127.0.0.1:6080 127.0.0.1:5901 &
WEB_PID=$!
sleep 1
kill -0 "$WEB_PID"
echo 'KVM virtual machine launched; guest boot is shown in the viewer.'
echo 'ANDROIX_DESKTOP_READY'
wait "$VM_PID"
