#!/system/bin/sh
# Called only with a SHA-256 verified image, in a new private mount namespace.
set -eu
BASE=$1
DEST=$2
ACTION=$3
LOGIN=${4:-}
export PATH=/system/bin
fail() { echo "$1" >&2; exit "$2"; }
[ "$(id -u)" = 0 ] || fail 'Grant DroidDesk root access and retry.' 70
[ "${DEST##*/}" = debian13 ] && [ ! -L "$DEST" ] || fail 'Invalid Debian 13 installation directory.' 70
cd -P "$DEST" || fail 'Root cannot access the Debian 13 directory.' 70
# Android can present the same private directory under two path aliases.
[ . -ef "$DEST" ] || fail 'The Debian 13 directory changed during setup.' 70
DEST=$(pwd -P)
echo ANDROIX_INSTALL_STAGE=mount
toybox mount -t tmpfs -o rslave none /
echo ANDROIX_INSTALL_STAGE=credentials
IFS= read -r secret || fail 'Could not receive the Debian password.' 78
[ -n "$secret" ] || fail 'A Debian password is required.' 78
case "$ACTION" in
install)
    [ ! -e rootfs ] && [ ! -L rootfs ] && [ ! -e installed ] && [ ! -L extracting ] || fail 'Debian 13 files already exist. Setup will not overwrite them.' 71
    [ -f debian.tar.gz.part ] && [ ! -L debian.tar.gz.part ] || fail 'Verified download is missing. Retry setup.' 71
    BB=/data/local/Droidspaces/bin/busybox
    echo ANDROIX_INSTALL_STAGE=extract
    if [ -d extracting ] && [ -f .archive-unpacked ]; then
        echo 'Reusing the completed extraction.'
    elif [ -e extracting ]; then
        fail 'Extraction was interrupted. Remove the incomplete installation in Debian 13 settings before retrying.' 73
    elif [ -x "$BB" ]; then
        mkdir -m 755 extracting
        "$BB" tar -xJpf debian.tar.gz.part -C extracting
    elif [ -x "$BASE/usr/bin/xz" ] && [ -x "$BASE/usr/bin/tar" ] && [ ! -L "$BASE/tmp" ]; then
        mkdir -m 755 extracting
        toybox mount -o bind "$DEST/extracting" "$BASE/tmp"
        chroot "$BASE" /usr/bin/env -i PATH=/usr/bin:/bin /usr/bin/tar --numeric-owner -xJpf - -C /tmp < debian.tar.gz.part
        toybox umount "$BASE/tmp"
    else
        echo 'Install Droidspaces or the rooted Debian 12 workspace first.'; exit 72
    fi
    touch .archive-unpacked
    ROOT=extracting
    ;;
password)
    [ -f installed ] && [ -d rootfs ] && [ ! -L rootfs ] || exit 74
    ROOT=rootfs
    ;;
*) exit 75 ;;
esac
echo ANDROIX_INSTALL_STAGE=account
toybox mount -t tmpfs -o mode=755,nosuid tmpfs "$DEST/$ROOT/dev"
toybox mknod -m 666 "$DEST/$ROOT/dev/null" c 1 3
toybox mknod -m 666 "$DEST/$ROOT/dev/urandom" c 1 9
toybox mknod -m 666 "$DEST/$ROOT/dev/random" c 1 8
# No system services can start before the shared image credentials are gone.
printf '%s\n' "$secret" | chroot "$DEST/$ROOT" /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -euc '
    IFS= read -r pass
    test -n "$pass"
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
        if [ "$1" = install ]; then
            [ ! -e "/home/$2" ] || exit 77
            usermod -l "$2" -d "/home/$2" -m "$user"
        else
            # Existing Steam libraries and desktop shortcuts can use absolute paths.
            usermod -l "$2" "$user"
        fi
        if [ "$(getent group 1000 | cut -d: -f1)" = "$user" ] && ! getent group "$2" >/dev/null; then
            groupmod -n "$2" "$user"
        fi
        user=$2
    fi
    printf "%s:%s\n" "$user" "$pass" | chpasswd
    echo "$user" > /etc/droiddesk-login
    chmod 644 /etc/droiddesk-login
' -- "$ACTION" "$LOGIN"
unset secret
echo ANDROIX_INSTALL_STAGE=finish
if [ "$ACTION" = install ]; then
    toybox umount "$DEST/extracting/dev"
    mv extracting rootfs
    rm -f .archive-unpacked
fi
echo ANDROIX_ANLAND_CONFIGURED
