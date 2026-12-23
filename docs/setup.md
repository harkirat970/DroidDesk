# DroidDesk setup and troubleshooting

DroidDesk includes an embedded X11 desktop for Debian 12 and an optional Anland Wayland desktop for Debian 13.

## Debian 13 and Anland

Use a rooted ARM64 phone with an Adreno GPU, KGSL and a DRM render node. Install [Anland 5.24](https://github.com/SuperTurtleDev/anland/releases/tag/5.24) and allow its root request. Version 6 uses a different interface.

- **Droidspaces** is recommended. Install a compatible [Droidspaces engine](https://www.droidspaces.org/docs/anland.html) with Anland support. Select **Settings → Runtime → Droidspaces** and enable GPU passthrough. It supplies a private daemon for each container.
- **Chroot** is experimental. Follow [Anland's chroot instructions](https://github.com/SuperTurtleDev/anland/blob/legacy/doc/UserManual/anland_guide.md) to install its daemon module and reboot. Extraction requires the Droidspaces BusyBox tools or an existing rooted Debian 12 installation. Chroot has no systemd session, so some GNOME panels and services may be unavailable.

Choose **Desktop → Set up Debian 13**. This downloads a [third-party GNOME Wayland image](https://github.com/Goldzxcbug/Droidspaces-rootfs-Desktop-builder/releases/tag/droidspaces-rootfs-all-wayland) of about 1 GB. Only proceed if you trust its publisher. The installer checks the pinned SHA-256, masks SSH and replaces the image's default credentials before boot. Choose your own lowercase username and sudo password. Allow 8 GiB free plus space for games and extra apps.

On the Debian 13 card, choose **Start desktop → Open Anland**. Open Anland as soon as the button appears so GNOME starts with the correct screen size. The regular Anland launcher uses a different socket from Droidspaces. If you return to Android, tap **Open Anland** to reconnect. Use the red stop button in DroidDesk before switching runtimes or managing the account. Debian 12 stays separate, including its Shell tab, apps, accounts and keyring.

Press Home to switch apps without closing Debian. Swiping DroidDesk away in Recents ends the session, so save your work first. If Android kills DroidDesk, Debian 13 in Droidspaces also shuts down after about 12 seconds of missed updates while the phone is awake.

- **Camera and mic** — Open **Anland Settings → Connection** and turn on the forwarding switches you want. Approve Android permissions, then stop and start Debian 13. Choose the Anland camera or microphone in your Linux app. Camera availability depends on PipeWire support.
- **Display** — GNOME uses 200% scale on a supported new single display. Adjust it under **GNOME Settings → Displays**. Anland controls the output resolution. On supported phones **Settings → Debian 13 · Anland** can request a higher minimum refresh rate during the next session. Auto leaves Android alone. Higher settings use root, affect the entire display while Anland has focus, and may increase battery use. On Android 10 and later, DroidDesk withdraws its request for the rest of the session if Android reports severe throttling. Your selection stays saved.
- **Steam and media** — Enable **Install Steam ARM64** in DroidDesk Settings before startup. Open Steam from the app grid to complete Valve's update. Codecs and selected packages install in the background. Wait for downloads to finish before stopping. Some games require separate ARM64 Steam runtimes.
- **Batman Arkham Asylum GOTY** — On the Taro image with Turnip and KGSL, the DroidDesk Proton launcher tries DXVK with a 30 FPS limit. If you see flickering, try `PROTON_USE_WINED3D=1 %command%` in the game's Steam launch options to restore the previous renderer. Remove the option to retry DXVK. Restart Debian after updating DroidDesk to apply the launcher and Wine audio changes.
- **Video decoding** — Restart Debian 13 after updating. On Taro devices with Droidspaces GPU passthrough, the desktop tests H.264 and VP9 against software reference frames. Run `cat /run/user/1000/droiddesk-vaapi` in GNOME Terminal to check the result. A missing file means the check did not run. A failed check keeps Chrome on software decoding. For a playing video, open `chrome://media-internals` and check the decoder under that player. AV1 still uses software. See the [driver notes](../third_party/dmd/README.md).
- **Maintenance** — Use **Settings → Debian 13 · Anland** for account changes or to remove only this installation. Deletion permanently removes files from that workspace.

### Electron apps on Debian 13

On kernels without user namespaces, some native Electron packages fail with “No usable sandbox”. DroidDesk creates session shortcuts for detected bundles and uses the installed Chrome or Chromium sandbox helper. Open the app from the GNOME grid. Shortcuts refresh when Debian installs or removes apps. The original package stays in place.

This covers standard Electron executables and simple launch scripts like ChatGPT’s. Custom wrappers, AppImages and Flatpak packages can have different requirements. If both the helper and user namespaces are unavailable, the launcher leaves the sandbox enabled and the app may still fail to start.

## Build

Open this directory in Android Studio. Use JDK 17, the included Gradle wrapper, SDK Platform 36, and Build Tools 35.0.0. Sync, select the `app` configuration and your phone, and press Run. The debug APK is `app/build/outputs/apk/debug/app-debug.apk`.

CLI checks: `gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`.

## Install Debian on the phone

First launch opens setup for a new workspace. Choose the runtime, theme, screen settings and optional apps (LibreOffice Writer and Calc, GIMP, gedit or experimental Steam ARM64). Enter a username and review the download before starting. Password setup follows installation. The Android application ID remains `dev.androix.app` so an in-place update keeps existing workspaces and preferences.

Setup installs the desktop session, app grid, Debian shell, codecs and launchers together. Account creation applies GNOME preferences to the final home directory and downloads the Steam bootstrap only if selected. The first desktop session retries incomplete preferences. Each session checks the current renderer, display, keyboard preference and audio output. To check the Steam bootstrap without downloading the client, run `python -B app/src/test/python/test_steam.py` with Python 3.11 or newer.

1. Choose Chroot or PRoot in Settings → Runtime, then open Home → Set up Debian. Each backend has its own workspace; switching does not migrate or erase files.
2. Consent to the downloads. Have at least 8 GiB free and use Wi-Fi; packages can require roughly 1–3 GB of downloads.
3. Allow the optional notification permission. Chroot requests root through the root manager; PRoot does not.
4. Follow the live log. The service downloads a pinned, SHA-256-verified official Debian container root filesystem, extracts it, and installs GNOME and supporting packages through Debian APT.
5. Choose your username and sudo password (8–128 characters) when prompted. If you skipped this step, tap Set up account on Home. Then Start GNOME → Open desktop. The embedded X11 display connects automatically. GNOME Terminal and Shell both run Debian commands.
6. Use the fullscreen icon in Desktop to hide the dock and system bars. Swipe down from the top to reach the notification's **Exit fullscreen** button, or use Android Back. Allow notifications for the notification shortcut. Fullscreen does not stop the desktop.
7. Stop the session from the app or its notification. An interrupted package installation can be retried from Home. App updates refresh launcher scripts when a session starts; existing installations do not need to be erased.

The installer does not replace Android. Chroot and Droidspaces share the app-private `debian` folder. PRoot uses `debian-proot`. Uninstalling DroidDesk removes both. Settings → Debian account can change the Debian password while the desktop is stopped.

On Android 12 and newer, PRoot shows a reminder about Android’s child process limit. If GNOME closes unexpectedly, open **Settings → PRoot process limits → Open Developer options** and turn on **Disable child process restrictions** if your phone offers it. This optional setting affects all apps and may increase battery use. DroidDesk never changes it automatically. Choose **Continue** to keep your current settings.

To start over, back up your Debian files, stop the session and check **Settings → Runtime**. Choose **Settings → Delete installation** and read the confirmation. This permanently removes the selected installation, including its apps and home folders. Removing chroot also removes the shared Droidspaces installation. The other workspace and imported VM disk stay on the phone.

## Session settings

* In chroot or Droidspaces, **Settings → Remember keyring password** can unlock the default GNOME keyring at desktop startup. Enable it separately for each runtime. Create the keyring in GNOME first, then enter its existing password in this setting. It can differ from your Debian password. DroidDesk encrypts the saved copy using Android Keystore and passes it to the Debian session over a private pipe. Anyone who can access that running desktop can use its unlocked logins. Turn the setting off to forget the saved copy. Restart the desktop to lock the keyring again. Without a saved password, apps may ask when they first need access.
* **Capture external keyboard** sends physical keyboard events to X11 before Android's input method when the desktop has focus. Held keys are released when leaving the desktop. Android can reserve system shortcuts.
* **Exclusive keyboard · root** uses a kernel grab on a matching USB or Bluetooth keyboard in chroot or Droidspaces. This takes precedence over normal capture. Leave Desktop or switch apps to release it. If the kernel denies the grab, Android input still works. Combined keyboard and pointing device interfaces may be skipped. Look for “Exclusive external keyboard active” in the session log.
* Desktop audio uses a 48 kHz stereo stream and a dedicated Android playback thread. The queue is capped at 16 KiB when the kernel allows it. Video can still drop frames at native resolution.
* The desktop refreshes launchers at startup. Compatible Qt bundles use Fusion to avoid loading two GTK versions into the same process. This includes Prism Launcher.
* On Bookworm, Steam ARM64 setup checks whether Valve's launcher requires a newer glibc. When needed it saves the original alongside a compatibility wrapper. If user namespaces are unavailable, the wrapper routes matching Proton 11 ARM64 launches through the bundled compatibility script. Start Steam with `DRIODDESK_STOCK_PROTON=1 androix-steam` to skip that redirect. Some games still need their own settings. Use trusted games only, since this path skips the nested Steam container.

## Interface

Home, Desktop, Shell, and Settings use a floating dock. Appearance is inside Settings. Liquid Black has black backgrounds, translucent surfaces, live backdrop blur on Android 12+, and AGSL edge refraction on Android 13+. Material You remains available. Shell connects to Bash through a Debian PTY, with Ctrl+C, clear and restart. Start it alone or open it while GNOME runs. Stop a standalone shell before starting the desktop. Use GNOME Terminal for full-screen console apps. Settings contains runtime, resolution, graphics, device, permission, and log controls.

## Runtime and permissions

Desktop's Cast icon and Settings → Mirror desktop open Android's Miracast controls. Connect a compatible TV there, then return to the fullscreen desktop. Android manages device discovery, consent, connection and disconnection; DroidDesk does not implement a separate Miracast transmitter or claim support on phones without OS support. The phone's screen is mirrored, so other phone UI may also appear on the TV. A connected TV is required to validate the complete mirroring path.

Debian uses an embedded native X11 display, with touch, hardware keyboard and an on-screen keyboard button. Native resolution takes the phone's physical dimensions in landscape once at startup. Rotation, keyboard and fullscreen changes scale only the viewport; the guest resolution stays fixed for the session. Presets and custom resolutions up to 4096 pixels per side and 8 megapixels are available in Settings and apply at the next session. Fullscreen has no VNC toolbar. The separate KVM viewer still uses local VNC.

Chroot requires root, private mount namespaces, and Android `unshare`, `mount`, and `chroot` tools. It probes PID namespaces and falls back to a private mount namespace when the kernel rejects them. If mount namespaces are also unavailable, choose PRoot in Settings. PRoot embeds an Android-native executable and separate loader for ARM64 and x86_64. Its `--link2symlink` and fake-root support avoid needing actual root, but kernel and Android policy compatibility must still be tested. PRoot is not a security sandbox. Neither backend disables SELinux.

The archive extractor falls back to a byte-for-byte regular-file copy when Android denies hard links, preserving executable permissions. Failed extraction can retry using the existing downloaded archive after rechecking its checksum.

Settings → Virtual machine implements an advanced QEMU/KVM launcher. It uses the rooted Debian workspace for host tools and requires an imported, standalone QCOW2 boot disk matching the host architecture. Backing files, external data files, and encrypted images are rejected. QEMU runs with `-accel kvm -cpu host`; there is no silent software-emulation fallback. This is not an automatic guest OS/GNOME installer. VM boot cannot be tested on a phone without usable KVM.

The rooted supervisor prevents mount propagation back into Android. When available, a private PID namespace reaps the guest at exit. The mount-only fallback instead terminates processes belonging to the new mount namespace; it never uses a system-wide kill. Only selected character devices are recreated on a private `/dev` tmpfs with their host device numbers and permissions; Toybox's character-device bind/loop autodetection is avoided. Private devpts/run/tmp mounts are also used. A heartbeat ends the guest if DroidDesk disappears. Chroot is not a security boundary against trusted guest root.

GNOME uses a container-specific non-systemd session, keeping GNOME Shell and XSettings required while leaving Android in charge of power, USB and networking. Files opens on startup; Software, Firefox ESR, Terminal and the Debian package installer are in the favourites. Existing installations receive package upgrades without erasing their home folders.

Rooted sessions create a private bind mount of the Debian root with setuid enabled, so sudo, pkexec and D-Bus helpers can work. Android's /data keeps nosuid. A normal uid-1000 account belongs to sudo; sudo requires the user's password. Credentials reach chpasswd through stdin, never command-line arguments or app preference files. PRoot emulates permissions and cannot provide real user isolation or equivalent setuid guarantees.

GNOME attempts GPU rendering by default. Supported ARM64 KGSL sessions install a checksum-pinned Linux Turnip driver under `/opt/androix-gpu` and upgrade Mesa through signed Debian Bookworm backports. The launcher checks the hardware renderer and runs a bounded render probe; driver or compositor failures recover using software and report that fallback. GNOME disables `GLX_EXT_texture_from_pixmap` for this copy-based X11 server: Cogl uploads window images as textures while Zink/Turnip still renders the compositor on the GPU. This avoids the observed XCB unsupported-extension disconnect. X11 probes Android hardware buffers and keeps DRI3 and MIT-SHM disabled. GTK 4 widgets use Cairo on Zink to avoid transparent or stale windows. GNOME composition, WebGL and GL apps can still use the GPU. GPU app compatibility still varies; use GPU Terminal or `androix-gpu PROGRAM` for explicit application probes. See [driver notes](../third_party/gpu/README.md).

Settings → GPU drivers & repositories supports local Linux ARM64 `.so`/ZIP imports, GitHub release downloads, SHA-256 review, and restoring the previous driver. Android/bionic-only and newer-glibc libraries are rejected; ABI validation does not guarantee GPU compatibility. A separate hardware inventory preserves Android's reported physical CPU/GPU names and the actual Mesa renderer instead of confusing the two.

Settings has optional text clipboard sharing, direct multitouch and GNOME's own on-screen keyboard (next session). The toolbar keyboard opens Android's input method. GTK follows the GNOME monitor scale. On first start the desktop enables animations once, including on upgrades from the old disabled preset. Later changes in GNOME Accessibility are preserved.

## Media and hardware

New installs include the media tools. To update, stop Debian, install the APK over your current copy and start GNOME. The launchers and session scripts refresh on startup without replacing your home folder. If dependencies are missing, run **Media & game libraries** in Settings.

* **DroidDesk Player** reads local Debian videos through Android’s player. Codec support depends on the phone. Try VLC for other formats.
* **Export Video** makes a new H.264 MP4 with the first audio track when present. FFmpeg prepares the frames and Android encodes them. This requires a hardware encoder that accepts NV12 at the chosen size and frame rate. These tools do not add VA-API support to Chrome or accelerate every video call.
* **Link media volume** syncs GNOME’s output slider and Android media volume while DroidDesk is visible. Android sets the starting level. If the phone ignores the app’s slider, chroot and Droidspaces can use Android’s media volume command through root. PRoot uses the standard Android audio API only. Turn the link off for independent controls.
* In **Media & hardware**, allow the microphone to expose the PulseAudio input `droiddesk_mic`. Choose Front or Rear and open **Phone Camera** to preview an MJPEG stream. Apps that require a V4L2 webcam cannot use that stream directly.

Both inputs start off. Sharing requires Android permission and gives programs running in your Debian session access until you turn it off, leave the app or stop the desktop. Media commands use a session token over phone-local loopback. Desktop sound goes through a private pipe to Android AudioTrack.

From a Debian terminal, these examples export a file, record ten seconds of silent desktop video and encode raw frames for a pipeline. Use a new output filename each time.

```sh
droiddesk-video export input.mp4 output.mp4 --fps 30
droiddesk-video record desktop.mp4 --seconds 10
ffmpeg -i input.mp4 -vf 'fps=30,scale=1280:720,format=nv12' -f rawvideo - | droiddesk-video encode 1280x720 --fps 30 > stream.h264
```

**High performance** in chroot and Droidspaces prioritizes desktop, game rendering and audio threads when the kernel allows it. For Steam ARM64 it lets the web interface use the cores already available to Steam when Valve’s default CPU mask limits them. Steam’s web interface still uses software composition for stability. Games use their own rendering path.

### Display and input

On Debian 12 the DroidDesk GNOME 43 extension manages the app grid and Steam touch input. If icons shrink and the keyboard opens when Steam starts, check that `gnome-extensions info grid@androix.local` shows `ENABLED`. The next desktop start repairs the master switch when only DroidDesk is enabled. If you use other extensions, turn on Extensions in GNOME and enable the DroidDesk app grid. An explicit per-extension opt-out is preserved.

**Settings → Media & game libraries** installs or repairs the FFmpeg, GStreamer, X11, sound and Steam client dependencies. When armhf is enabled, the installer adds the corresponding 32-bit runtime libraries. This does not install Steam, a game translation layer or a different kernel. If ARM64 Steam is already installed, `androix-steam --check` prepares session-local links for bundled FFmpeg libraries whose internal names match, and `androix-steam` starts the existing client. System FFmpeg libraries stay unchanged.

**Settings → Install Steam ARM64** opts into Valve’s Linux ARM64 bootstrap on the next GNOME start. DroidDesk checks the archives against the SHA-256 values in Valve’s HTTPS manifest, then stages them in the Debian user's home. Launch Steam to complete the client update. Existing installs are preserved. A direct Steam ARM64 shortcut is backed up as `steam.desktop.before-drioddesk` and routed through the compatibility launcher. Turning the option off leaves installed files alone. Game translation and compatibility vary. The bootstrap follows the approach documented by [steam-rk3588](https://github.com/ginkage/steam-rk3588).

Open **Display** from Home, Settings or the desktop toolbar. Balanced fits new desktops to the phone’s landscape aspect ratio with up to 720 pixels of height. Native and custom modes remain available. Resolution changes apply on the next start. Existing choices are retained.

* **Display scale** magnifies the X11 view from 100% to 350%. Pan with two fingers while zoomed and select 100% to fit. This leaves the GNOME workspace and app layout intact.
* **Refresh rate** lists supported rates for the current panel mode. System releases Android’s rate preference and uses a 60 Hz X11 target. Higher rates request the selected timing from Android and X11. Rendering speed also depends on the workload, power limits and driver.
* A mouse or trackpad reporting mouse input uses the Linux cursor over the X11 image. Android handles its own pointer outside the desktop.
* With **Direct touch** enabled, swipe up with three fingers to toggle Activities, down for Escape or sideways to switch workspaces. Firefox receives XInput2 touch events.
* **Keep screen awake** holds the Android screen on while DroidDesk is visible and temporarily inhibits idle blanking in GNOME. Turning it off releases both without changing the phone’s timeout.
* **Phone Hardware** in GNOME shows the physical CPU and GPU separately from Mesa’s renderer. Rooted chroot sessions fill missing CPU model fields in a private read-only view. Stock Neofetch and managed Fastfetch configurations receive hardware names while custom configurations are preserved.
* New installs prepare the pinned driver on supported ARM64 KGSL devices before account setup. If setup fails the desktop can still use available rendering. Retry with **GPU drivers & repositories → Recommended**. GNOME applies user-specific defaults on its first login. No reinstall is needed for existing workspaces.

GNOME Software is pinned to the dock. In chroot, a session agent handles PackageKit authorization. Use your Debian administrator password when prompted. Debian Packages opens Synaptic, and local `.deb` files open GDebi.

Settings → ARM32 compatibility adds Debian `armhf` through multiarch and installs its basic libraries. A tiny ARM executable checks actual kernel support. Supported phones run ARM32 natively; otherwise `androix-arm32 PROGRAM` uses explicit QEMU user emulation. No global Android binfmt handlers are installed. Automatic child execution and ARM32 GPU acceleration are not guaranteed. Additional libraries/apps can be installed with `sudo apt install PACKAGE:armhf`. Existing package and account data is preserved. Camera access remains unimplemented.

In **Settings → Runtime**, select **Check Droidspaces support**. Install the Droidspaces engine at `/data/local/Droidspaces/bin/droidspaces` (7.2 or newer) first. It requires root and a [compatible kernel](https://github.com/ravindu644/Droidspaces-OSS/blob/main/Documentation/Kernel-Configuration.md). This backend boots systemd in your rooted Debian workspace. PRoot stays separate. DroidDesk uses its own container name and embedded X11 display.

Under **Settings → Droidspaces options**, choose GPU acceleration, whether Files opens automatically and any memory or CPU limits your kernel supports. Restart Debian to apply changes. The default leaves both limits unset. High performance is saved separately for chroot and Droidspaces. It requests a higher refresh rate and gives priority to desktop threads when permitted.

On startup, Droidspaces uses Debian's built-in UTF-8 locale for Terminal and starts a password agent for Debian Software. Use your Debian password when prompted. Launch Telegram Desktop from the app drawer to use the compatibility renderer. This keeps GNOME on its selected renderer and runs Telegram's media viewer with software OpenGL.

The Droidspaces supervisor runs with `DS_NO_PROXY=1` in its own mount namespace. It masks the engine's global `cmd`/`dumpsys` power tweaks there and keeps SELinux settings unchanged. It passes the app control directory, display socket and selected device nodes to Debian. Android handles Bluetooth pairing. Use **USB passthrough** to choose accessories. A guest systemd watchdog exits the container after Stop or a stale heartbeat.

## Chromium and Electron

Launch from the app drawer or GNOME Terminal to pick up the session’s graphics settings. On the bundled Turnip path, compatible Chromium and Electron launchers use ANGLE with Vulkan and offscreen presentation. Other GPU drivers use OpenGL with software window composition to avoid blank windows. Check `chrome://gpu` for the actual renderer. Video decoding support varies independently. Recognized Chrome web app and browser shortcuts in `~/.local/share/applications` get a `.desktop.before-droiddesk` backup before their first update.

Some kernels omit `CONFIG_USER_NS`. Compatible native Electron apps can use the existing sandbox helper from Debian’s `chromium-sandbox` package or Google Chrome. DroidDesk never grants a bundled program setuid permissions. Apps that require user namespaces still need a compatible kernel.

If Flatpak cannot run and you already installed Obsidian as a user Flatpak, **Obsidian (native)** can launch the packaged executable with the Chromium helper. This gives the app and its plugins your Debian account’s normal file access. Only accept the prompt if you trust them. To revoke this option remove `~/.config/droiddesk/native-obsidian` and restart the desktop.

Internet is needed for downloads. Notifications are optional. The foreground service supervises installation and user-started sessions. The installer temporarily holds a CPU wake lock. The visible desktop uses the opt-in screen setting. No broad storage, camera, microphone, or location permissions are requested. Desktop HTTP is allowed only on loopback in the network security configuration.

## Sources and verification

Root filesystem: Docker Official Image `library/debian:bookworm-slim`, single-layer ARM64 and amd64 images resolved on 2026-12-08. Immutable layer hashes and sizes are pinned in `DebianDownload.kt`; no mutable tag is trusted at installation. APT uses Debian's signed repositories.

- [Debian image sources](https://github.com/debuerreotype/docker-debian-artifacts)
- [GNOME session options](https://manpages.debian.org/bookworm/gnome-session-bin/gnome-session.1.en.html)
- [TigerVNC](https://manpages.debian.org/bookworm/tigervnc-standalone-server/tigervncserver.1.en.html)
- [noVNC](https://github.com/novnc/noVNC)
- Archive handling: Apache Commons Compress (Apache 2.0).

Installed Debian packages retain upstream licenses in `/usr/share/doc`. No GNOME/noVNC source is bundled in the APK; packages are installed by APT.

Validation includes archive/root/QCOW2 regression tests, account-input and resolution bounds, and an on-device native desktop test for visible phone pixels, fullscreen exit and Stop. GPU tests opt in with the instrumentation argument gpu=true. Passing a build alone does not verify device compatibility. KVM, PRoot desktop, and a physical Miracast TV need separate validation.

The 0.5.1 device checks on 2026-12-11 verified PCM playback reaching Android, exact four-color X11 presentation at 1280×720, 1080×2400 and 1920×1080, pointer/direct-touch delivery, a native Debian armhf `hello` binary, and sudo's rejection/acceptance of passwords plus GUI X11 authorization. An opt-in windowed glmark2 run used Zink/Turnip Adreno 725 with Mesa 25.0.7; this is an application render check, not proof of hardware GNOME composition or universal game compatibility. Android instrumentation tests are in `app/src/androidTest`.

Bundled PRoot/talloc licenses are in APK assets; corresponding sources, build scripts and checksums are in [third_party/proot](../third_party/proot/README.md). Preserve these when distributing native binaries.

The embedded Xlorie engine and its integration sources are documented in [third_party/x11](../third_party/x11/README.md). No Termux application or separate display application is required.
