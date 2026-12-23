<img src="docs/droiddesk.svg" width="80" alt="DroidDesk icon">

# DroidDesk

Run Debian and GNOME on an Android phone without installing Termux.

On a rooted Snapdragon phone with a compatible kernel, try **Debian 13 with Anland**. For an embedded desktop, use **Debian 12** with chroot or rootless PRoot. Give each installation at least 8 GiB of free space and use Wi-Fi for setup.

**[Download the latest APK](https://github.com/harkirat970/DroidDesk/releases/latest)** · [<img src="app/src/main/res/drawable/telegram.png" width="18" alt=""> Telegram chat](https://t.me/Deadgroupchat2) · [Setup guide](docs/setup.md) · [@harkirat970](https://github.com/harkirat970)

## Getting started

### Debian 13 · Wayland

1. Install [Anland 5.24](https://github.com/SuperTurtleDev/anland/releases/tag/5.24) and allow root. Select Droidspaces with GPU passthrough. For experimental chroot support, follow the [daemon setup](docs/setup.md#debian-13-and-anland).
2. Choose **Debian 13** during setup or open **Desktop → Set up Debian 13**. Review the third-party image and choose your username and sudo password.
3. On the Debian 13 card, tap **Start desktop**, then **Open Anland**. Return to DroidDesk to stop the session.

Debian 12 and 13 keep separate accounts, apps and files. [Setup, camera, audio and display options](docs/setup.md#debian-13-and-anland)

If both desktops are installed, tap the star on the **Desktop** tab to choose which one appears on **Home**. An active session always takes priority. Tap the history icon to search the session log or jump to its latest line. You can preview the intro or turn off motion under **Settings → Appearance**.

On Snapdragon 8 and 8+ Gen 1 phones with Droidspaces GPU passthrough, DroidDesk checks H.264 and VP9 playback at startup. The check covers hidden reference frames that could freeze 4K YouTube videos. Chrome uses hardware decoding if the frames match. Restart Debian 13 after updating to apply the fix. High frame rates still depend on the phone, temperature and video codec.

### Debian 12 · X11

1. Install the APK and choose chroot or PRoot. Only choose chroot if you trust the apps you plan to run as root.
2. Pick your apps and set up your Debian account. The first install downloads GNOME and the packages you selected.
3. Start GNOME and open **Desktop**. For a monitor or TV, try **Native** in Display settings and turn on fullscreen.

Swipe up with three fingers for Activities. Swipe sideways with three fingers to switch workspaces. The **Shell** tab opens Debian directly.

If GNOME closes on its own in PRoot, open **Settings → PRoot process limits**. Some phones limit how many processes can run at once.

## Using the desktop

- **Apps** — Open Software from the dock or install packages with `sudo apt install`. In the app drawer, swipe sideways or press Page Down to see the next page.
- **Display** — Native keeps the desktop at your phone’s landscape resolution. Use Display scale to zoom in, then pan with two fingers.
- **Windows** — Use the app’s title bar to restore a window, then drag it to move. With a physical keyboard, Alt + F10 toggles maximize.
- **Keyboard** — Tap the keyboard button to type. With chroot or Droidspaces, turn on **Exclusive keyboard** to send USB or Bluetooth keyboard shortcuts to GNOME. Leave Desktop to hand it back to Android.
- **Steam** — Turn on **Install Steam ARM64** in Settings and restart GNOME. Open Steam from the drawer to finish the download. Steam uses mouse-style taps so the touch keyboard stays out of the way.
- **Video** — Open a local file in **DroidDesk Player** for Android playback. **Export Video** uses the phone’s hardware H.264 encoder on supported devices.
- **Sound and camera** — Link the phone’s volume buttons to GNOME, or share a microphone or front or rear camera under **Media & hardware**. [Media guide](docs/setup.md#media-and-hardware)
- **Droidspaces** — Check support under **Settings → Runtime**. Open **Droidspaces options** for GPU passthrough, USB accessories, Bluetooth pairing, keyring unlock and resource limits. [Custom kernel guide](https://github.com/ravindu644/Droidspaces-OSS/blob/main/Documentation/Kernel-Configuration.md)

## Updating

Stop Debian, install the new APK over your existing copy and start GNOME again. Use a build signed with the same key. If Android reports a signature conflict, back up your Debian files before uninstalling anything.

If Steam keeps verifying files and closing, update DroidDesk and launch Steam from its desktop shortcut. The launcher now restores Valve’s original file before verification. Your game library stays in place.

## FAQ

**What works?**

Browsing, coding, installing Debian apps, sound, touch, and keyboard and mouse input. You can also mirror the desktop to a TV if your phone supports it.

Chroot and Droidspaces share your home folder. Enable [keyring unlock](docs/setup.md#session-settings) separately for each.

**Still seeing rendering issues?**

Chromium and Electron apps now use the GPU when the desktop passes its graphics test. Some drivers and apps still have issues. Please [report a bug](https://github.com/harkirat970/DroidDesk/issues) with your phone model, runtime, app version and relevant logs. Remove private details first. Fixes are welcome.

**Does it play games?**

Yes. Port of Call and SOS OPS! ran on the test phone. Pacify reached its main menu at native resolution. Steam ARM64 is optional and still experimental. Try **High performance** in chroot or Droidspaces if Big Picture feels slow.

**Will it work on my phone?**

I haven't tested many phones. It's still early. Snapdragon phones with Adreno graphics are my main target. GPU acceleration works on supported devices, though some animations and videos still drop frames.

**Why does it take so much space?**

I built it for daily use. You get a full desktop, a browser, media codecs and the libraries that desktop apps need. Steam and games take extra space.

Back up your Debian files before uninstalling. Removing the app deletes its workspace.

## License

DroidDesk is [GPL-3.0](LICENSE). [Third-party components](third_party/) keep their own licenses. The icon adapts the [Debian Open Use Logo](https://www.debian.org/logos/) © 1999 Software in the Public Interest, Inc., recolored and centered under [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/). The Telegram logo belongs to Telegram.
