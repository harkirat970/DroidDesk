#!/bin/bash
if [ "$(cat /run/androix/audio 2>/dev/null)" = on ]; then
    export PULSE_SERVER=unix:/run/user/1000/pulse/native
    mkdir -p /run/user/1000/pulse
    cat > /run/user/1000/androix-pulse.pa <<'PULSE'
load-module module-native-protocol-unix socket=/run/user/1000/pulse/native
load-module module-pipe-sink sink_name=androix file=/run/androix/audio.pipe format=s16le rate=48000 channels=2
set-default-sink androix
PULSE
    pulseaudio -n --file=/run/user/1000/androix-pulse.pa --daemonize=yes --exit-idle-time=-1 \
        --log-target=file:/run/user/1000/androix-pulse.log || {
        echo 'PulseAudio could not start; see the audio log.'
        tail -n 8 /run/user/1000/androix-pulse.log
    }
    # The default 64 KiB FIFO queues another 341 ms of sound before
    # AudioTrack. Keep four 4 KiB blocks, leaving Android to pace playback.
    python3 - <<'PIPE'
import fcntl, os, stat
try:
    fd = os.open('/run/androix/audio.pipe', os.O_WRONLY | os.O_NONBLOCK | os.O_NOFOLLOW)
    try:
        if stat.S_ISFIFO(os.fstat(fd).st_mode) and fcntl.fcntl(fd, fcntl.F_GETPIPE_SZ) > 16384:
            fcntl.fcntl(fd, fcntl.F_SETPIPE_SZ, 16384)
    finally:
        os.close(fd)
except (AttributeError, OSError):
    pass  # Older kernels retain their default capacity.
PIPE
fi
