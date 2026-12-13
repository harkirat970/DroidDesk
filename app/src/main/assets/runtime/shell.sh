#!/bin/bash
set -eu
if [ "${ANDROIX_PROOT:-0}" = 1 ]; then
    exec /usr/bin/python3 /run/androix/terminal.py
fi
user=$(getent passwd 1000 | cut -d: -f1)
exec runuser -u "$user" -- /usr/bin/python3 /run/androix/terminal.py
