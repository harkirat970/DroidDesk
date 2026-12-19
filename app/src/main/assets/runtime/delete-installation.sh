#!/system/bin/sh
# Read from the APK over stdin, never from a guest-writable script.
set -eu
export PATH=/system/bin
fail() { echo "$1" >&2; exit 1; }
case "$2" in
    debian|debian-proot|debian13) ;;
    *) fail "Unknown installation." ;;
esac
[ "${1##*/}" = "$2" ] && [ ! -L "$1" ] || fail "Invalid installation path."
cd -P "$1" || fail "Installation unavailable."
[ "$(pwd -P)" = "$1" ] || fail "Installation path changed."

# Never cross a live bind mount, including files mounted into the guest.
checked=
while read -r id parent device root mount rest; do
    checked=yes
    case "$mount" in
        "$1"|"$1"/*) fail "Debian is still mounted. Stop the desktop and retry." ;;
    esac
done < /proc/self/mountinfo
[ "$checked" = yes ] || fail "Could not check Debian mounts."
if [ "$2" != debian-proot ]; then
    [ "$(id -u)" = 0 ] || fail "Root access is required."
    if [ -d rootfs ] && [ ! -L rootfs ]; then
        for process in /proc/[0-9]*/root; do
            if [ "$process" -ef rootfs ]; then
                fail "Debian is still running. Stop it and retry."
            fi
        done
    fi
else
    for process in /proc/[0-9]*/exe; do
        if [ "$process" -ef "$3" ]; then
            fail "PRoot is still running. Stop it and retry."
        fi
    done
fi

# Invalidate both markers before removing files so an interruption cannot
# boot or resume configuration of a partially deleted system.
rm -f installed extracted
if [ "$2" = debian-proot ]; then
    for tree in rootfs extracting; do
        if [ -d "$tree" ] && [ ! -L "$tree" ]; then
            find "$tree" -type d ! -perm -700 -exec chmod u+rwx '{}' ';'
        fi
    done
fi
# Literal children only. No trailing slashes, no glob, leave vm/ intact.
rm -rf rootfs extracting debian.tar.gz.part driver-import media-retry graphics-retry control last.log
