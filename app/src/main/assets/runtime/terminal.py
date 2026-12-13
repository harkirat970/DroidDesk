"""Line-oriented Debian PTY. Only app-private pipes carry commands and output."""
import errno, os, pty, pwd, select, signal, struct, termios

user = pwd.getpwuid(1000)
if os.getuid() != user.pw_uid and os.getenv('ANDROIX_PROOT') != '1':
    raise SystemExit('Debian user required')
os.chdir(user.pw_dir)
os.environ.update(USER=user.pw_name, LOGNAME=user.pw_name, HOME=user.pw_dir,
                  TERM='dumb', HISTFILE='/dev/null', PS1=r'\u@\h:\w\$ ', PAGER='cat')
print('ANDROIX_SHELL_READY', flush=True)


def serve(src, dst):
    child, master = pty.fork()
    if child == 0:
        os.execl('/bin/bash', 'bash', '--norc', '--noediting', '-i')
    try:
        last = None
        while True:
            ready, _, _ = select.select([src, master], [], [], .25 if last is not None else 0)
            secret = not (termios.tcgetattr(master)[3] & termios.ECHO)
            data = os.read(master, 3072) if master in ready else b''
            if data or last != secret:
                dst.write(struct.pack('>?H', secret, len(data)) + data)
                last = secret
            if src in ready:
                chunk = src.read(4096)
                if not chunk:
                    return
                while chunk:
                    chunk = chunk[os.write(master, chunk):]
    finally:
        os.close(master)
        try:
            os.kill(child, signal.SIGHUP)
        except ProcessLookupError:
            pass
        os.waitpid(child, 0)


while True:
    with open('/run/androix/terminal.in', 'rb', buffering=0) as source, \
            open('/run/androix/terminal.out', 'wb', buffering=0) as sink:
        try:
            serve(source, sink)
        except (OSError, termios.error) as exc:
            if exc.args[0] not in (errno.EIO, errno.EPIPE):
                raise
        # A zero size is reserved for input visibility. 65535 marks EOF.
        try:
            sink.write(struct.pack('>?H', False, 65535))
        except BrokenPipeError:
            pass
