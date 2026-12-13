#!/bin/bash
set -euo pipefail
umask 077
# The credential arrives through stdin, never shell arguments or a disk file.
IFS= read -r NEW_USER
IFS= read -r NEW_PASSWORD
[[ "$NEW_USER" =~ ^[a-z][a-z0-9_-]{0,30}$ ]] || { echo 'Invalid username.'; exit 1; }
[ "${#NEW_PASSWORD}" -ge 8 ] && [ "${#NEW_PASSWORD}" -le 128 ] || { echo 'Password must be 8–128 characters.'; exit 1; }
CURRENT_USER=$(getent passwd 1000 | cut -d: -f1)
[ -n "$CURRENT_USER" ] || { echo 'Desktop account is missing.'; exit 1; }
if [ "$NEW_USER" != "$CURRENT_USER" ]; then
    ! getent passwd "$NEW_USER" >/dev/null || { echo 'That account already exists.'; exit 1; }
    [ ! -e "/home/$NEW_USER" ] || { echo 'That home directory already exists.'; exit 1; }
    usermod -l "$NEW_USER" -d "/home/$NEW_USER" -m "$CURRENT_USER"
fi
usermod -aG sudo,android_inet "$NEW_USER"
printf '%s:%s\n' "$NEW_USER" "$NEW_PASSWORD" | chpasswd
unset NEW_PASSWORD
# Never grant passwordless administrative access.
install -d -m 755 /etc/sudoers.d
printf 'Defaults env_keep += "DISPLAY XAUTHORITY"\n%%sudo ALL=(ALL:ALL) ALL\n' > /etc/sudoers.d/90-androix
chmod 440 /etc/sudoers.d/90-androix
visudo -cf /etc/sudoers.d/90-androix
chown root:root /usr/bin/sudo /usr/bin/pkexec
chmod 4755 /usr/bin/sudo /usr/bin/pkexec
printf '%s\n' "$NEW_USER" > /etc/androix-user
chmod 644 /etc/androix-user
# Seed the new home only after the final username, UID and password are set.
# Existing users retain their settings. Session startup can retry optional work.
umask 022
/bin/bash /run/androix/workspace.sh
as_user() {
    if [ "${ANDROIX_PROOT:-0}" = 1 ]; then
        HOME="/home/$NEW_USER" USER="$NEW_USER" LOGNAME="$NEW_USER" "$@"
    else
        runuser -u "$NEW_USER" -- "$@"
    fi
}
cd "/home/$NEW_USER"
as_user dbus-run-session -- /bin/bash /usr/local/lib/drioddesk/preferences.sh ||
    echo 'GNOME preferences will be applied at desktop startup.'
if [ "$(cat /run/androix/steam-option)" = on ]; then
    as_user python3 /usr/local/lib/drioddesk/steam-install.py || echo ANDROIX_STEAM_FAILED
fi
echo ANDROIX_ACCOUNT_COMPLETE
