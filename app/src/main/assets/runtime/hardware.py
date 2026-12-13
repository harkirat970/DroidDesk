import json, os, pathlib, shutil, subprocess, sys

data = json.loads(pathlib.Path('/run/androix/hardware.json').read_text())

def expose_cpu_model():
    # Run only inside the private rooted desktop mount namespace. Android ARM
    # kernels often omit the model name that libgtop and GNOME About require.
    import ctypes, re
    cpu = ' '.join(data['cpu'].split())
    text = pathlib.Path('/proc/cpuinfo').read_text()
    if not cpu or 'unknown' in cpu.lower() or re.search(r'^model name\s*:', text, re.M):
        return
    enriched, count = re.subn(r'^processor[ \t]*:[ \t]*\d+[ \t]*$', lambda m:
        m[0].rstrip() + '\nmodel name\t: ' + cpu, text, flags=re.M)
    if not count:
        return
    inventory = pathlib.Path('/run/androix-cpuinfo')
    inventory.write_text(enriched)
    inventory.chmod(0o444)
    libc = ctypes.CDLL(None, use_errno=True)
    libc.mount.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_char_p, ctypes.c_ulong, ctypes.c_void_p]
    target = b'/proc/cpuinfo'
    if libc.mount(bytes(inventory), target, None, 4096, None):
        raise OSError(ctypes.get_errno(), 'CPU inventory bind failed')
    if libc.mount(None, target, None, 4096 | 32 | 1 | 2 | 4 | 8, None):
        libc.umount2(target, 2)
        raise OSError(ctypes.get_errno(), 'CPU inventory read-only remount failed')

if sys.argv[1:] == ['--cpu-model']:
    expose_cpu_model()
    sys.exit(0)

if sys.argv[1:] == ['--app-grid']:
    from gi.repository import Gio
    shell = Gio.Settings.new('org.gnome.shell')
    enabled = shell.get_strv('enabled-extensions')
    uuid = 'grid@androix.local'
    if uuid not in shell.get_strv('disabled-extensions'):
        if uuid not in enabled:
            shell.set_strv('enabled-extensions', enabled + [uuid])
        # Only repair the master switch if no other extension would be
        # activated. Honor an explicit per-extension opt-out.
        if shell.get_boolean('disable-user-extensions') and not set(enabled) - {uuid}:
            shell.set_boolean('disable-user-extensions', False)
        Gio.Settings.sync()
    sys.exit(0)

if sys.argv[1:] == ['--display-settings']:
    # Retire the exact triple previously written by Androix. GNOME handles
    # scaled and unscaled DPI together when GTK follows the monitor scale.
    from gi.repository import Gio, GLib
    settings = Gio.Settings.new('org.gnome.settings-daemon.plugins.xsettings')
    previous = settings.get_value('overrides')
    options = {k: previous.lookup_value(k, None) for k in previous.keys()}
    old = {'Xft/DPI': 98304, 'Gdk/UnscaledDPI': 98304, 'Gdk/WindowScalingFactor': 1}
    if all(previous.unpack().get(key) == value for key, value in old.items()):
        for key in old:
            del options[key]
        settings.set_value('overrides', GLib.Variant('a{sv}', options))
    interface = Gio.Settings.new('org.gnome.desktop.interface')
    if interface.get_uint('scaling-factor') == 1:
        interface.reset('scaling-factor')
    Gio.Settings.sync()
    sys.exit(0)

try:
    report = subprocess.run(['glxinfo','-B'], capture_output=True, text=True, timeout=15).stdout
    data['renderer'] = next((line.split(': ',1)[1] for line in report.splitlines() if line.startswith('OpenGL renderer string: ')), 'Unavailable')
except (OSError, subprocess.TimeoutExpired): data['renderer'] = 'Unavailable'
runtime = pathlib.Path(os.environ['XDG_RUNTIME_DIR'])
(runtime / 'androix-hardware.json').write_text(json.dumps(data, indent=2))
if sys.argv[1:] == ['--show']:
    report = (f"Device    {data['model']}\nCPU    {data['cpu']} · {data['cores']} cores\n"
              f"GPU    {data['gpu']}\n\nOpenGL renderer\n{data['renderer']}")
    subprocess.run(['zenity', '--info', '--no-markup', '--title=Phone hardware',
                    '--width=480', '--text', report])
    sys.exit(0)
config = pathlib.Path.home() / '.config/fastfetch'
config.mkdir(parents=True, exist_ok=True)
modules = ['title','separator','os','kernel','uptime',
    {'type':'custom','key':'Host','format':data['model']},
    {'type':'custom','key':'CPU','format':f"{data['cpu']} ({data['cores']} logical CPUs)"},
    {'type':'custom','key':'GPU','format':data['gpu']},
    {'type':'custom','key':'Renderer','format':data['renderer']},
    'memory','disk','display','de','wm','shell','terminal','colors']
managed = {'modules':modules}
preset = config / 'androix.jsonc'
default = config / 'config.jsonc'
marker = config / '.androix-managed'
# Preserve personal presets; always provide the updated androix preset.
output = json.dumps(managed, indent=2)
previous = marker.read_text() if marker.is_file() else None
if previous == '' and preset.is_file():
    previous = preset.read_text()
if not default.exists() or (previous is not None and previous == default.read_text()):
    default.write_text(output)
    marker.write_text(output)
preset.write_text(output)

# Neofetch searches the PCI bus for GPUs. KGSL is a platform device. Supply
# its model via Neofetch's normal user configuration only when still stock.
if shutil.which('neofetch'):
    folder = config.parent / 'neofetch'
    folder.mkdir(parents=True, exist_ok=True)
    settings = folder / 'config.conf'
    for key in ('model', 'cpu', 'gpu'):
        (runtime / ('androix-' + key)).write_text(' '.join(data[key].split()) + '\n')
    if not settings.is_symlink() and not (folder / 'config').exists():
        stock = subprocess.run(['neofetch', '--print_config'], capture_output=True, text=True, timeout=5)
        if stock.returncode == 0 and stock.stdout.strip():
            additions = r'''
# Androix: the Android GPU has no PCI entry.
if [[ -r "$XDG_RUNTIME_DIR/androix-gpu" ]]; then
    get_model() { read -r model < "$XDG_RUNTIME_DIR/androix-model"; }
    get_cpu() { read -r cpu < "$XDG_RUNTIME_DIR/androix-cpu"; cpu+=" ($(nproc --all))"; }
    get_gpu() { read -r gpu < "$XDG_RUNTIME_DIR/androix-gpu"; }
fi
'''
            old = stock.stdout + additions.replace('nproc --all', 'nproc')
            if not settings.exists() or settings.read_text() in (stock.stdout, old):
                settings.write_text(stock.stdout + additions)
