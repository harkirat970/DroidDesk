#!/system/bin/sh
# Called only with a SHA-256 verified image, in a new private mount namespace.
set -eu
BASE=$1
DEST=$2
ACTION=$3
LOGIN=${4:-}
export PATH=/system/bin
[ "$(id -u)" = 0 ] && [ "${DEST##*/}" = debian13 ] && [ ! -L "$DEST" ] || exit 70
cd -P "$DEST"
[ "$PWD" = "$DEST" ] || exit 70
toybox mount -t tmpfs -o rslave none /
case "$ACTION" in
install)
    [ ! -e rootfs ] && [ ! -e installed ] && [ ! -L extracting ] || exit 71
    BB=/data/local/Droidspaces/bin/busybox
    # A partial tree is never bootable. Do not merge a retry with old files.
    [ ! -e extracting ] || { echo 'Remove the interrupted Debian 13 install in Settings first.'; exit 73; }
    mkdir -m 755 extracting
    if [ -x "$BB" ]; then
        "$BB" tar -xJpf debian.tar.gz.part -C extracting
    elif [ -x "$BASE/usr/bin/xz" ] && [ -x "$BASE/usr/bin/tar" ] && [ ! -L "$BASE/tmp" ]; then
        toybox mount -o bind "$DEST/extracting" "$BASE/tmp"
        chroot "$BASE" /usr/bin/env -i PATH=/usr/bin:/bin /usr/bin/tar --numeric-owner -xJpf - -C /tmp < debian.tar.gz.part
        toybox umount "$BASE/tmp"
    else
        echo 'Install Droidspaces or the rooted Debian 12 workspace first.'; exit 72
    fi
    ROOT=extracting
    ;;
password)
    [ -f installed ] && [ -d rootfs ] && [ ! -L rootfs ] || exit 74
    ROOT=rootfs
    ;;
*) exit 75 ;;
esac
toybox mount -t tmpfs -o mode=755,nosuid tmpfs "$DEST/$ROOT/dev"
toybox mknod -m 666 "$DEST/$ROOT/dev/null" c 1 3
toybox mknod -m 666 "$DEST/$ROOT/dev/urandom" c 1 9
toybox mknod -m 666 "$DEST/$ROOT/dev/random" c 1 8
# No system services can start before the shared image credentials are gone.
chroot "$DEST/$ROOT" /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -euc '
    grep -q "^13" /etc/debian_version
    test -x /usr/bin/gnome-shell && grep -qx ANLAND=1 /etc/environment || exit 76
    user=$(getent passwd 1000 | cut -d: -f1)
    test -n "$user"
    if [ "$1" = install ]; then
        for unit in ssh.service ssh.socket sshd.service sshd.socket; do
            ln -sfn /dev/null "/etc/systemd/system/$unit"
        done
        passwd -l root >/dev/null
        rm -f /etc/ssh/ssh_host_*key* /var/lib/dbus/machine-id
        dbus-uuidgen > /etc/machine-id
        chmod 444 /etc/machine-id
        ln -s /etc/machine-id /var/lib/dbus/machine-id
        chmod 755 /
    fi
    if [ -n "$2" ] && [ "$user" != "$2" ]; then
        [[ "$2" =~ ^[a-z][a-z0-9_-]{0,30}$ ]] || exit 77
        ! getent passwd "$2" >/dev/null || { echo "Username is already taken."; exit 77; }
        [ ! -e "/home/$2" ] || exit 77
        usermod -l "$2" -d "/home/$2" -m "$user"
        if [ "$(getent group 1000 | cut -d: -f1)" = "$user" ] && ! getent group "$2" >/dev/null; then
            groupmod -n "$2" "$user"
        fi
        user=$2
    fi
    IFS= read -r pass
    test -n "$pass"
    printf "%s:%s\n" "$user" "$pass" | chpasswd
    echo "$user" > /etc/droiddesk-login
    chmod 644 /etc/droiddesk-login
' -- "$ACTION" "$LOGIN"
if [ "$ACTION" = install ]; then
    toybox umount "$DEST/extracting/dev"
    mv extracting rootfs
fi
echo ANDROIX_ANLAND_CONFIGURED
