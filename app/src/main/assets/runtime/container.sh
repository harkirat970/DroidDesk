#!/bin/bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive LC_ALL=C.UTF-8
echo 'Preparing Debian init and login services for Droidspaces…'
apt-get -o Acquire::Retries=3 update
dpkg --configure -a
apt-get -o Acquire::Retries=3 -y --no-install-recommends install systemd-sysv libpam-systemd dbus-user-session
# Start the desktop through DroidDesk, never a display manager or host console.
systemctl set-default multi-user.target
cat > /etc/systemd/system/androix-watchdog.service <<'UNIT'
[Unit]
Description=DroidDesk session lifetime
ConditionPathExists=/run/androix/heartbeat
After=local-fs.target
[Service]
ExecStart=/bin/bash /run/androix/container-watchdog.sh
Restart=on-failure
[Install]
WantedBy=multi-user.target
UNIT
systemctl enable androix-watchdog.service
printf '#!/bin/sh\n[ -d /run/systemd/system ] && exit 0\nexit 101\n' > /usr/sbin/policy-rc.d
chmod 755 /usr/sbin/policy-rc.d
test -x /sbin/init
install -d -m 755 /usr/share/androix
touch /usr/share/androix/container-v1
echo ANDROIX_CONTAINER_COMPLETE
