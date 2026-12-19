import importlib.util
import io
from pathlib import Path
import socket
import shutil
import struct
import subprocess
import tempfile
import threading
import unittest
from unittest.mock import patch

path = Path(__file__).parents[2] / 'main/assets/runtime/video.py'
spec = importlib.util.spec_from_file_location('video', path)
video = importlib.util.module_from_spec(spec)
spec.loader.exec_module(video)


class MediaTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which('desktop-file-validate') and shutil.which('bash'), 'Debian desktop tools required')
    def test_fresh_and_upgraded_media_launchers(self):
        runtime = path.parent
        for entry in ('apps.sh', 'desktop.sh', 'account.sh'):
            self.assertIn('/run/androix/workspace.sh', (runtime / entry).read_text())
        # Run just the media installer in an empty prefix, then again with
        # an outdated command. Keep system files and user data untouched.
        workspace = (runtime / 'workspace.sh').read_text()
        section = workspace[workspace.index('install -D -m 755 /run/androix/video.py'):
                            workspace.index('# Use the same sample rate')]
        with tempfile.TemporaryDirectory() as tmp:
            applications = Path(tmp) / 'share/applications'
            applications.mkdir(parents=True)
            script = section.replace('/usr/local', tmp).replace('/run/androix/video.py', str(path))
            command = Path(tmp) / 'bin/droiddesk-video'
            for attempt in range(2):
                if attempt:
                    command.write_text('# previous version')
                subprocess.run(['bash', '-eu'], input=script, text=True, check=True)
                self.assertEqual(command.read_bytes(), path.read_bytes())
                files = sorted(applications.glob('*.desktop'))
                self.assertEqual(len(files), 3)
                subprocess.run(['desktop-file-validate', *files], check=True)

    def test_scale_only_down_even(self):
        self.assertEqual(video.dimensions(1920, 1080, 1280), (1280, 720))
        self.assertEqual(video.dimensions(720, 1280, 1920), (720, 1280))
        self.assertEqual(video.dimensions(2400, 1080, 1920), (1920, 864))
        self.assertEqual(video.dimensions(641, 481, 1280), (640, 480))

    def test_encode_framing_and_eof(self):
        client, server = socket.socketpair()
        server.settimeout(3)
        frame = b'X' * (128 * 128 * 3 // 2)
        seen = []

        def peer():
            with server, server.makefile('rb') as source:
                seen.append(source.read(4))
                seen.append(source.read(len(frame)))
                seen.append(source.read(4))
                server.sendall(b'\x00\x00\x00\x04test\x00\x00\x00\x00')

        thread = threading.Thread(target=peer)
        thread.start()
        result = io.BytesIO()
        with patch.object(video, 'connect', return_value=(client, 'test codec')) as connect:
            video.encode(io.BytesIO(frame), result, 128, 128, 30, 4000)
        thread.join(3)
        self.assertEqual(seen, [struct.pack('!I', len(frame)), frame, bytes(4)])
        self.assertEqual(result.getvalue(), b'test')
        connect.assert_called_once_with('ENCODE 128 128 30 4000')

    def test_play_reads_only_requested_ranges(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'example.mp4'
            path.write_bytes(b'abcdefgh')
            client, server = socket.socketpair()
            with server, patch.object(video, 'connect', return_value=(client, '')):
                server.sendall(struct.pack('!QIQI', 4, 3, 0, 2))
                server.shutdown(socket.SHUT_WR)
                video.play(path)
                self.assertEqual(server.makefile('rb').read(), b'efgab')

    def test_play_rejects_invalid_range(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'example.mp4'
            path.write_bytes(b'abc')
            client, server = socket.socketpair()
            with server, patch.object(video, 'connect', return_value=(client, '')):
                server.sendall(struct.pack('!QI', 2, 5))
                with self.assertRaises(ValueError):
                    video.play(path)
