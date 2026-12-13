#!/bin/bash
set -euo pipefail
BASE=/opt/androix-gpu
mkdir -p "$BASE/previous"
if [ "$(cat /run/androix/driver-operation)" = restore ]; then
    [ -f "$BASE/previous/library.so" ] || { echo 'No previous driver is available.'; exit 1; }
    cp "$BASE/previous/library.so" "$BASE/driver.new"
    cp "$BASE/previous/description" "$BASE/description.new"
else
    EXPECTED=$(cat /run/androix/driver-sha256)
    [[ "$EXPECTED" =~ ^[0-9a-f]{64}$ ]] || exit 1
    printf '%s  %s\n' "$EXPECTED" /run/androix/driver-library.so | sha256sum -c --status
    install -m 644 /run/androix/driver-library.so "$BASE/driver.new"
    install -m 644 /run/androix/driver-description "$BASE/description.new"
    mkdir -p "$BASE/packages"
    install -m 644 /run/androix/driver-package "$BASE/packages/$EXPECTED.package"
fi
if [ -f "$BASE/libvulkan_freedreno.so" ] && ! cmp -s "$BASE/driver.new" "$BASE/libvulkan_freedreno.so"; then
    install -m 644 "$BASE/libvulkan_freedreno.so" "$BASE/previous/library.so"
    install -m 644 "$BASE/turnip-v1" "$BASE/previous/description"
fi
# Publish the library atomically; driver changes only run with desktop stopped.
chmod 644 "$BASE/driver.new" "$BASE/description.new"
mv -f "$BASE/driver.new" "$BASE/libvulkan_freedreno.so"
mv -f "$BASE/description.new" "$BASE/turnip-v1"
cat > "$BASE/freedreno_icd.aarch64.json" <<'ICD'
{"file_format_version":"1.0.0","ICD":{"api_version":"1.3.0","library_path":"/opt/androix-gpu/libvulkan_freedreno.so"}}
ICD
chmod 644 "$BASE/freedreno_icd.aarch64.json"
echo 'Driver selected. GPU apps will validate rendering at launch.'
echo ANDROIX_DRIVER_COMPLETE
