#!/bin/bash
set -euo pipefail
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
USER=$(getent passwd 1000 | cut -d: -f1)
export PULSE_SERVER=unix:/run/user/1000/pulse/native
runuser -u "$USER" -- env PULSE_SERVER="$PULSE_SERVER" pactl info
python3 - <<'PY'
import math, struct, wave
with wave.open('/tmp/androix-audio-test.wav','wb') as w:
    w.setparams((2,2,48000,96000,'NONE','not compressed'))
    w.writeframes(b''.join(struct.pack('<hh',*[int(1800*math.sin(2*math.pi*440*i/48000))]*2) for i in range(96000)))
PY
echo 'Test PCM created'
runuser -u "$USER" -- env PULSE_SERVER="$PULSE_SERVER" paplay /tmp/androix-audio-test.wav
echo 'PulseAudio stream drained'
rm -f /tmp/androix-audio-test.wav
