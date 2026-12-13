# Embedded X11 engine

Androix embeds Xlorie from [Termux:X11](https://github.com/termux/termux-x11), GPL-3.0.
It uses neither the Termux application nor its shell, packages or companion APK.
The `com.termux.x11` Java names are retained only for the engine's JNI ABI.

Pinned revision: `1a7f6db789323674bcc80e989601d304bb490001`.
Original release APK SHA-256:
`c59eee7efb40b9bf07e53e2b5e530b59f15f805f51731df1bbc2b8ca32893a4d`.
The official GitHub release asset digest was checked before extraction.
Only `libXlorie.so` for arm64-v8a and x86_64 is included in Androix.
No upstream application is installed or launched.

`source.zip` contains the pinned upstream project. Native dependency
submodules are obtained with the commands below. The complete upstream build
instructions and license notices must accompany redistributed source releases.
The GPL license is also included in `app/src/main/assets/licenses/x11/COPYING`.
Androix's Java ABI adapters, service, view, AIDL and runtime changes are in this
workspace and are corresponding integration source; retain them with binaries.

To obtain the complete upstream source and native submodules:

```powershell
git clone https://github.com/termux/termux-x11.git xlorie-source
git -C xlorie-source checkout 1a7f6db789323674bcc80e989601d304bb490001
git -C xlorie-source submodule update --init --recursive
```

Use upstream's Gradle project with Android SDK/NDK `29.0.14206865` to rebuild the
engine. Normal Androix Android Studio builds use the pinned native binaries and
do not require an NDK download. `LorieView` native declarations match this exact
revision; changing the engine requires updating and testing the Java ABI too.

The X server runs in a private Android service process, with TCP X11 disabled and
per-session MIT-MAGIC-COOKIE authentication. Only its Unix socket directory is
shared with Debian. The baseline uses software GL rendering and legacy buffer
upload for compatibility; this is not a claim of Adreno guest GPU acceleration.
