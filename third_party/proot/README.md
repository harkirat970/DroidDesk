# Standalone PRoot runtime

Only PRoot and its loader are bundled. No Termux application or runtime paths are required.

Binaries: https://github.com/sorsama/dsh-mobile-runtime/releases/tag/2026.11.26-2

The four APK libraries were checked against the pinned release's `SHA256SUMS.txt` (included). The exact PRoot commit is `52d65a4dc140ca554d241a1438ddd4f6b00c9813`; talloc is 2.5.0 and statically linked. Source archives and the corresponding build scripts are included alongside this file. Upstream build instructions are in the archived `scripts/build-proot-android.sh`.

PRoot is GPL-2.0; talloc is LGPL-3.0-or-later. License texts are also packaged in `app/src/main/assets/licenses`. When redistributing these binaries, provide these corresponding source archives and build scripts as well. No modifications were made to these native binaries.
