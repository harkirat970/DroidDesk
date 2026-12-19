#!/usr/bin/python3
"""Android playback, AVC export and opt-in camera/mic for the running desktop."""
import argparse
import json
import os
import re
import select
from pathlib import Path
import shutil
import socket
import struct
import subprocess as sp
import sys
import tempfile
import threading
import time

endpoint = Path('/run/androix/media-session')


def connect(operation):
    port, token = endpoint.read_text().split()
    sock = socket.create_connection(('127.0.0.1', int(port)), timeout=15)
    try:
        sock.sendall(f'{token} {operation}\n'.encode('ascii'))
        line = bytearray()
        while not line.endswith(b'\n'):
            b = sock.recv(1)
            if not b or len(line) > 200:
                raise RuntimeError('Android media bridge closed')
            line.extend(b)
        status = line.decode('ascii').strip()
        if not status.startswith('OK'):
            raise RuntimeError(status + ' · Check Media & hardware in DroidDesk Settings.')
        sock.settimeout(None)
        return sock, status[2:].strip()
    except BaseException:
        sock.close()
        raise


def play(path):
    with path.open('rb') as src:
        size = os.fstat(src.fileno()).st_size
        if not path.is_file() or not size:
            raise ValueError('Choose a local video file.')
        sock, _ = connect('PLAY ' + str(size))
        with sock, sock.makefile('rb') as requests:
            while True:
                request = requests.read(12)
                if not request:
                    break
                offset, length = struct.unpack('!QI', request)
                if not 0 < length <= 524288 or offset + length > size:
                    raise ValueError('Bad video range')
                src.seek(offset)
                sock.sendall(src.read(length))


def encode(raw, target, width, height, fps, kbps):
    frame_size = width * height * 3 // 2
    sock, name = connect(f'ENCODE {width} {height} {fps} {kbps}')
    print('Hardware AVC:', name, file=sys.stderr)
    errors = []

    def upload():
        try:
            while True:
                frame = raw.read(frame_size)
                if not frame:
                    sock.sendall(bytes(4))
                    break
                if len(frame) != frame_size:
                    raise ValueError('Incomplete NV12 frame')
                sock.sendall(struct.pack('!I', frame_size))
                sock.sendall(frame)
        except Exception as exc:
            errors.append(exc)
            sock.close()

    with sock, sock.makefile('rb') as encoded:
        writer = threading.Thread(target=upload, daemon=True)
        writer.start()
        try:
            while True:
                header = encoded.read(4)
                if len(header) != 4:
                    raise RuntimeError('Encoder disconnected')
                length, = struct.unpack('!I', header)
                if length == 0:
                    break
                if length > 32 * 1024 * 1024:
                    raise RuntimeError('Hardware encoder rejected the video')
                data = encoded.read(length)
                if len(data) != length:
                    raise RuntimeError('Truncated video packet')
                target.write(data)
                target.flush()
        finally:
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        writer.join(5)
        if errors:
            raise errors[0]


def dimensions(width, height, maximum):
    scale = min(1, maximum / max(width, height), maximum * 9 / 16 / min(width, height))
    return tuple(int(v * scale // 2) * 2 for v in (width, height))


def transcode(args):
    dest = Path(args.output).expanduser().absolute()
    if dest.exists():
        raise ValueError('Choose a new filename. Existing files are never overwritten.')
    record = args.command == 'record'
    if record:
        if args.seconds <= 0:
            raise ValueError('Choose a positive duration.')
        import gi
        gi.require_version('Gdk', '3.0')
        from gi.repository import Gdk
        screen = Gdk.get_default_root_window()
        size = screen.get_width() * screen.get_scale_factor(), screen.get_height() * screen.get_scale_factor()
        source = ['-f', 'x11grab', '-framerate', str(args.fps), '-video_size', '%dx%d' % size,
                  '-i', os.environ['DISPLAY'], '-t', str(args.seconds)]
        sound = []
    else:
        path = Path(args.input).expanduser().resolve(strict=True)
        if not path.is_file():
            raise ValueError('Choose a local file.')
        probe = sp.check_output(['ffprobe', '-v', 'error', '-select_streams', 'v:0', '-show_entries',
                                 'stream=width,height', '-of', 'csv=p=0', str(path)], text=True)
        size = tuple(map(int, probe.strip().split(',')[:2]))
        source = ['-i', str(path)]
        sound = ['-i', str(path), '-map', '0:v:0', '-map', '1:a:0?', '-c:a', 'aac', '-b:a', '160k']
    width, height = dimensions(*size, args.width)
    if min(width, height) < 128:
        raise ValueError('Video too small for the hardware encoder.')
    filters = (f'fps={args.fps},scale={width}:{height}:force_original_aspect_ratio=decrease:'
               f'force_divisible_by=2:flags=fast_bilinear,pad={width}:{height}:(ow-iw)/2:(oh-ih)/2,format=nv12')
    ff = ['ffmpeg', '-nostdin', '-v', 'error']
    with tempfile.TemporaryDirectory(dir=dest.parent) as tmp:
        movie = Path(tmp) / 'video.mp4'
        raw = sp.Popen(ff + source + ['-an', '-vf', filters, '-f', 'rawvideo', '-'], stdout=sp.PIPE)
        try:
            with sp.Popen(ff + ['-r', str(args.fps), '-f', 'h264', '-i', '-'] + sound +
                          ['-c:v', 'copy', '-movflags', '+faststart', str(movie)], stdin=sp.PIPE) as mux:
                try:
                    encode(raw.stdout, mux.stdin, width, height, args.fps, args.kbps)
                finally:
                    mux.stdin.close()
            if raw.wait(timeout=10) or mux.returncode:
                raise RuntimeError('FFmpeg could not finish the video.')
            os.link(movie, dest)
        finally:
            raw.stdout.close()
            if raw.poll() is None:
                raw.kill()
                raw.wait()
    print('Saved', dest)


def raw_encoder(args):
    width, height = map(int, args.size.lower().split('x'))
    if not (128 <= width <= 3840 and 128 <= height <= 3840):
        raise ValueError('Choose a size between 128 and 3840 pixels per side.')
    if sys.stdout.isatty():
        raise ValueError('Pipe the H.264 output to a file or streaming tool.')
    encode(sys.stdin.buffer, sys.stdout.buffer, width, height, args.fps, args.kbps)


def export_dialog(args):
    def choose(*options):
        result = sp.run(['zenity', '--file-selection', *options], stdout=sp.PIPE, text=True)
        if result.returncode:
            sys.exit(0)
        return result.stdout.rstrip('\n')
    args.input = args.input or choose('--title=Choose a video')
    suggested = Path(args.input).with_suffix('.avc.mp4')
    args.output = choose('--save', '--title=Export H.264 video', '--filename=' + str(suggested))
    if not args.output.lower().endswith('.mp4'):
        args.output += '.mp4'
    activity = sp.Popen(['zenity', '--progress', '--pulsate', '--no-cancel', '--auto-close',
                         '--title=DroidDesk', '--text=Encoding video on the phone…'], stdin=sp.PIPE)
    try:
        transcode(args)
    finally:
        activity.stdin.close()
        activity.wait()
    sp.run(['zenity', '--info', '--no-markup', '--text=Saved ' + args.output])


def camera_node():
    nodes = json.loads(sp.check_output(['pw-dump'], timeout=4))
    return next((item['id'] for item in nodes if item['type'] == 'PipeWire:Interface:Node' and
                 item['info']['props'].get('node.name') == 'droiddesk_camera'), None)


def camera(preview):
    for _ in range(10):
        node = camera_node()
        if node is not None:
            break
        time.sleep(.3)
    else:
        raise RuntimeError('Select Front or Rear in DroidDesk → Media & hardware, then try again.')
    command = ['gst-launch-1.0', '-q', 'pipewiresrc', f'path={node}', '!', 'video/x-raw,format=I420',
               '!', 'videoconvert', '!']
    command += ['ximagesink', 'sync=false'] if preview else ['jpegenc', '!', 'fdsink', 'fd=1']
    sp.run(command, check=True)


def camera_service():
    while endpoint.exists():
        try:
            probe, lens = connect('LENS')
            probe.close()
            if lens == 'off':
                time.sleep(1)
                continue
            sock, fmt = connect('CAMERA')
            with sock:
                kind, w, h = fmt.split()
                if kind != 'i420' or not w.isdecimal() or not h.isdecimal():
                    raise ValueError('Unknown camera frame format')
                # A leaky queue keeps the camera responsive when consumers
                # pause or the last preview is closed.
                # Bookworm's PipeWire sink crashes on fragmented fdsrc
                # buffers. Composite into the negotiated video pool first.
                command = ['gst-launch-1.0', '--no-fault', '-q', 'fdsrc', 'fd=0', 'do-timestamp=true', '!',
                           'rawvideoparse', 'format=i420', 'width=' + w, 'height=' + h, 'framerate=15/1',
                           '!', 'queue', 'leaky=downstream', 'max-size-buffers=2',
                           '!', 'compositor', 'background=black', '!',
                           f'video/x-raw,format=I420,width={w},height={h},framerate=15/1',
                           '!', 'pipewiresink', 'mode=provide', 'sync=false', 'async=false',
                           'stream-properties=props,media.class=Video/Source,media.role=Camera,'
                           'node.name=droiddesk_camera,node.description=DroidDesk-Camera']
                with sp.Popen(command, stdin=sock) as provider:
                    try:
                        while provider.poll() is None and endpoint.exists():
                            time.sleep(.4)
                            check, current = connect('LENS')
                            check.close()
                            if current != lens:
                                break
                    finally:
                        if provider.poll() is None:
                            provider.terminate()
                            try:
                                provider.wait(1)
                            except sp.TimeoutExpired:
                                provider.kill()
        except (OSError, ValueError, RuntimeError, sp.SubprocessError) as exc:
            print('Camera:', exc, file=sys.stderr)
        time.sleep(1)


def microphone():
    """Register an input in PulseAudio only during an explicitly shared session."""
    while endpoint.exists():
        try:
            probe, status = connect('STATUS')
            probe.close()
            if status != 'mic':
                time.sleep(1)
                continue
            with tempfile.TemporaryDirectory(dir=os.environ['XDG_RUNTIME_DIR']) as tmp:
                pipe = Path(tmp) / 'mic'
                original = sp.check_output(['pactl', 'get-default-source'], text=True).strip()
                module = sp.check_output(['pactl', 'load-module', 'module-pipe-source',
                    'source_name=droiddesk_mic', 'file=' + str(pipe), 'format=s16le', 'rate=48000', 'channels=1'],
                    text=True).strip()
                try:
                    with os.fdopen(os.open(pipe, os.O_WRONLY | os.O_NONBLOCK), 'wb', buffering=0) as output:
                        sock, _ = connect('MIC')
                        with sock:
                            sp.run(['pactl', 'set-default-source', 'droiddesk_mic'], check=True)
                            while True:
                                data = sock.recv(1920, socket.MSG_WAITALL)
                                if not data:
                                    break
                                # Nonblocking atomic writes drop stale audio when nothing reads the source.
                                if len(data) == 1920:
                                    output.write(data)
                finally:
                    current = sp.run(['pactl', 'get-default-source'], text=True, stdout=sp.PIPE)
                    if current.stdout.strip() == 'droiddesk_mic' and original:
                        sp.run(['pactl', 'set-default-source', original])
                    sp.run(['pactl', 'unload-module', module])
        except (OSError, RuntimeError, sp.SubprocessError) as exc:
            print('Microphone:', exc, file=sys.stderr)
            time.sleep(2)


def sync_volume():
    env = dict(os.environ, LC_ALL='C')

    def pactl(*args):
        return sp.check_output(['pactl', *args], text=True, env=env, timeout=3)

    def read_level():
        if pactl('get-sink-mute', 'androix').strip().endswith('yes'):
            return 0
        return int(re.search(r'(\d+)%', pactl('get-sink-volume', 'androix'))[1])

    last = None
    with sp.Popen(['pactl', 'subscribe'], stdout=sp.PIPE, env=env) as monitor:
        try:
            while endpoint.exists() and monitor.poll() is None:
                events = b''
                if select.select([monitor.stdout], [], [], .25)[0]:
                    events = os.read(monitor.stdout.fileno(), 32768)
                level = read_level() if last is not None and b'on sink #' in events else last
                update = '' if level == last else f' {last} {level}'
                conn, result = connect('VOLUME' + update)
                conn.close()
                value = int(result)
                if value < 0:
                    last = None
                    time.sleep(.5)
                    continue
                if level != value and (last is None or read_level() == level):
                    if value:
                        pactl('set-sink-volume', 'androix', f'{value}%')
                    pactl('set-sink-mute', 'androix', 'no' if value else 'yes')
                last = value
        finally:
            monitor.terminate()


def volume():
    while endpoint.exists():
        try:
            sync_volume()
        except (OSError, RuntimeError, ValueError, sp.SubprocessError):
            # Pulse can restart or the bridge can briefly be at capacity.
            pass
        time.sleep(2)


def main():
    parser = argparse.ArgumentParser(description='DroidDesk media tools')
    commands = parser.add_subparsers(dest='command', required=True)
    commands.add_parser('play', help='Play in Android').add_argument('file', nargs='?')
    dialog = commands.add_parser('convert', help='Graphical video export')
    dialog.add_argument('input', nargs='?')
    dialog.set_defaults(fps=30, width=1920, kbps=8000)
    raw = commands.add_parser('encode', help='Stream NV12 from stdin to Annex B H.264 on stdout')
    raw.add_argument('size', help='WIDTHxHEIGHT')
    raw.add_argument('--fps', type=int, default=30, choices=range(1, 61), metavar='1-60')
    raw.add_argument('--kbps', type=int, default=8000)
    for mode, hint in [('export', 'Hardware encode a local video to MP4'),
                       ('record', 'Record the Debian desktop to silent MP4')]:
        group = commands.add_parser(mode, help=hint)
        if mode == 'export':
            group.add_argument('input')
        else:
            group.add_argument('--seconds', type=int, default=60)
        group.add_argument('output')
        group.add_argument('--fps', type=int, default=30, choices=range(1, 61), metavar='1-60')
        group.add_argument('--width', type=int, choices=(640, 1280, 1920, 3840), default=1920)
        group.add_argument('--kbps', type=int, default=8000)
    commands.add_parser('camera', help='Stream MJPEG to stdout, or preview with --preview').add_argument('--preview', action='store_true')
    commands.add_parser('mic', help='Desktop PulseAudio service')
    commands.add_parser('camera-service', help='Publish the selected camera to PipeWire')
    commands.add_parser('volume', help='Link GNOME and phone volume')
    args = parser.parse_args()
    if args.command == 'play':
        path = args.file or sp.check_output(['zenity', '--file-selection', '--title=Play video'], text=True).rstrip('\n')
        play(Path(path))
    elif args.command == 'convert':
        export_dialog(args)
    elif args.command == 'encode':
        raw_encoder(args)
    elif args.command == 'mic':
        microphone()
    elif args.command == 'camera-service':
        camera_service()
    elif args.command == 'volume':
        volume()
    elif args.command == 'camera':
        camera(args.preview)
    else:
        transcode(args)


if __name__ == '__main__':
    try:
        main()
    except (ValueError, RuntimeError, OSError, sp.SubprocessError) as error:
        print(error, file=sys.stderr)
        if not sys.stderr.isatty() and sys.argv[1:2] in (['play'], ['camera'], ['convert']):
            sp.run(['zenity', '--error', '--no-markup', '--text=' + str(error)])
        sys.exit(1)
