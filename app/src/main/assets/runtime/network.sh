#!/bin/bash
set -euo pipefail
# A stopped systemd/Droidspaces session may leave resolv.conf pointing into
# its vanished /run. Unlink the guest symlink, never write through its target.
if [ "${ANDROIX_CONTAINER:-0}" != 1 ]; then
    rm -f /etc/resolv.conf
    install -m 644 /run/androix/resolv.conf /etc/resolv.conf
fi
# Keep APT's unprivileged download sandbox; grant its account Android's inet
# supplementary group on kernels that still enforce Android network groups.
if command -v groupadd >/dev/null && command -v usermod >/dev/null; then
    getent group android_inet >/dev/null || groupadd -g 3003 android_inet
    if getent passwd _apt >/dev/null; then usermod -aG android_inet _apt; fi
fi
