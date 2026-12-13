<img src="docs/droiddesk.svg" width="80" alt="DroidDesk icon">

# DroidDesk

Debian 12 with a GNOME desktop on your Android phone. No Termux or separate display app needed.

I recommend **chroot** if your phone is rooted. Otherwise, try **PRoot**. Give it at least 8 GiB of free space and use Wi-Fi for setup.

[Setup and build guide](docs/setup.md) · [Get help on Telegram](https://t.me/Deadgroupchat2) · [@harkirat970](https://github.com/harkirat970)

## FAQ

**What works?**

Browsing, coding, installing Debian apps, sound, touch, and keyboard and mouse input. You can also mirror the desktop to a TV if your phone supports it.

**Does it play games?**

Yes. Port of Call and SOS OPS! ran on the test phone. Steam ARM64 is optional and still experimental. Your mileage will vary by game.

**Will it work on my phone?**

I haven't tested many phones. It's still early. Snapdragon phones with Adreno graphics are my main target. GPU acceleration works on supported devices, though some animations and videos still drop frames.

**Why does it take so much space?**

I built it for daily use. You get a full desktop, a browser, media codecs and the libraries that desktop apps need. Steam and games take extra space.

Back up your Debian files before uninstalling. Removing the app deletes its workspace.

## License

DroidDesk is [GPL-3.0](LICENSE). [Third-party components](third_party/) keep their own licenses. The icon adapts the [Debian Open Use Logo](https://www.debian.org/logos/) © 1999 Software in the Public Interest, Inc., recolored and centered under [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/).
