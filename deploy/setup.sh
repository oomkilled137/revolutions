#!/usr/bin/env bash
# Prepares a fresh machine to run the Revolutions stack: Oracle production or the home staging box.
# Works on Ubuntu 24.04 / Debian 12 and on EL9 (Rocky, AlmaLinux, Oracle Linux). Safe to run again.
#
#   sudo ./setup.sh
#
# It installs Docker, automatic security updates, a swap file, log limits, SSH hardening and a
# nightly backup timer. It opens no ports, starts no containers, and never touches .env once it exists.
set -euo pipefail

[ "$(id -u)" -eq 0 ] || { echo "Run as root: sudo $0" >&2; exit 1; }

DEPLOY_DIR=$(cd "$(dirname "$0")" && pwd)
# The login user to add to the docker group: whoever ran sudo, else the cloud image's user (uid 1000).
ADMIN_USER=${ADMIN_USER:-${SUDO_USER:-$(getent passwd 1000 | cut -d: -f1 || true)}}

. /etc/os-release
case " ${ID:-} ${ID_LIKE:-} " in
  *" debian "*|*" ubuntu "*) FAMILY=debian ;;
  *" rhel "*|*" fedora "*|*" centos "*) FAMILY=el ;;
  *) echo "Unsupported OS: ${PRETTY_NAME:-unknown}" >&2; exit 1 ;;
esac
echo "==> ${PRETTY_NAME} ($FAMILY), deploy dir $DEPLOY_DIR, admin user ${ADMIN_USER:-none}"

# ---------------------------------------------------------------- packages, Docker, auto updates
if [ "$FAMILY" = debian ]; then
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -q
  apt-get install -yq ca-certificates curl git openssl unattended-upgrades
  if ! command -v docker >/dev/null; then
    install -m 0755 -d /etc/apt/keyrings
    curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o /etc/apt/keyrings/docker.asc
    chmod a+r /etc/apt/keyrings/docker.asc
    echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc]" \
      "https://download.docker.com/linux/$ID ${VERSION_CODENAME} stable" > /etc/apt/sources.list.d/docker.list
    apt-get update -q
    apt-get install -yq docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  fi
  # Security updates daily, rebooting at 04:30 UTC only when an update needs it.
  cat > /etc/apt/apt.conf.d/52revolutions <<'CONF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "04:30";
CONF
else
  dnf -y install dnf-plugins-core curl git openssl dnf-automatic yum-utils
  if ! command -v docker >/dev/null; then
    # Docker's packages conflict with podman's runc.
    dnf -y remove podman podman-docker buildah runc 2>/dev/null || true
    dnf config-manager --add-repo https://download.docker.com/linux/rhel/docker-ce.repo
    dnf -y install docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  fi
  # Security updates daily; a weekly timer reboots at 04:30 UTC only when an update needs it.
  sed -i -E 's/^upgrade_type *=.*/upgrade_type = security/; s/^apply_updates *=.*/apply_updates = yes/' \
    /etc/dnf/automatic.conf
  systemctl enable --now dnf-automatic.timer
  cat > /etc/systemd/system/revolutions-reboot-check.service <<'UNIT'
[Unit]
Description=Reboot if installed updates need it

[Service]
Type=oneshot
ExecStart=/bin/sh -c 'needs-restarting -r >/dev/null || systemctl reboot'
UNIT
  cat > /etc/systemd/system/revolutions-reboot-check.timer <<'UNIT'
[Unit]
Description=Weekly reboot check

[Timer]
OnCalendar=Sun *-*-* 04:30:00 UTC
Persistent=true

[Install]
WantedBy=timers.target
UNIT
  # The web console isn't needed and shouldn't be reachable.
  if systemctl is-active -q firewalld; then
    firewall-cmd -q --permanent --remove-service=cockpit 2>/dev/null || true
    firewall-cmd -q --reload
  fi
fi

# ---------------------------------------------------------------- Docker settings
# Rotate container logs so they can't fill the disk; keep containers running while dockerd restarts.
if [ ! -f /etc/docker/daemon.json ]; then
  mkdir -p /etc/docker
  cat > /etc/docker/daemon.json <<'JSON'
{
  "log-driver": "local",
  "log-opts": { "max-size": "20m", "max-file": "5" },
  "live-restore": true
}
JSON
fi
systemctl enable --now docker
systemctl restart docker
[ -n "$ADMIN_USER" ] && usermod -aG docker "$ADMIN_USER"

# ---------------------------------------------------------------- system
timedatectl set-timezone UTC

# Cap the system journal.
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nSystemMaxUse=500M\n' > /etc/systemd/journald.conf.d/50-revolutions.conf
systemctl restart systemd-journald

# A small swap file as a safety net (cloud images usually have none).
if ! swapon --show=NAME --noheadings | grep -q .; then
  fallocate -l 2G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile >/dev/null
  command -v restorecon >/dev/null && restorecon /swapfile
  swapon /swapfile
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

# SSH: keys only, no root login. Checked before reloading so a typo can't lock you out.
if [ -d /etc/ssh/sshd_config.d ]; then
  printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin no\n' \
    > /etc/ssh/sshd_config.d/10-revolutions.conf
  if sshd -t; then
    systemctl reload ssh 2>/dev/null || systemctl reload sshd
  else
    rm /etc/ssh/sshd_config.d/10-revolutions.conf
    echo "sshd rejected the hardening settings; left SSH unchanged" >&2
  fi
fi

# ---------------------------------------------------------------- nightly backup
cat > /etc/systemd/system/revolutions-backup.service <<UNIT
[Unit]
Description=Back up the Revolutions database to R2
Requires=docker.service
After=docker.service

[Service]
Type=oneshot
ExecStart=$DEPLOY_DIR/backup.sh
UNIT
cat > /etc/systemd/system/revolutions-backup.timer <<'UNIT'
[Unit]
Description=Nightly Revolutions database backup

[Timer]
OnCalendar=*-*-* 03:15:00 UTC
RandomizedDelaySec=10m
Persistent=true

[Install]
WantedBy=timers.target
UNIT
systemctl daemon-reload
[ "$FAMILY" = el ] && systemctl enable --now revolutions-reboot-check.timer
# Backups start once .env has R2 credentials; until then the timer would only fail.

# ---------------------------------------------------------------- .env
if [ ! -f "$DEPLOY_DIR/.env" ]; then
  cp "$DEPLOY_DIR/.env.example" "$DEPLOY_DIR/.env"
  sed -i "s/^POSTGRES_PASSWORD=$/POSTGRES_PASSWORD=$(openssl rand -hex 32)/" "$DEPLOY_DIR/.env"
  sed -i "s/^TOKEN_SIGNING_KEY=$/TOKEN_SIGNING_KEY=$(openssl rand -hex 64)/" "$DEPLOY_DIR/.env"
  chmod 600 "$DEPLOY_DIR/.env"
  [ -n "$ADMIN_USER" ] && chown "$ADMIN_USER": "$DEPLOY_DIR/.env"
  echo "==> Created $DEPLOY_DIR/.env with a generated database password and signing key."
fi

cat <<NEXT

Done. Next:
  1. Fill in TUNNEL_TOKEN (and R2 settings) in $DEPLOY_DIR/.env
  2. cd $DEPLOY_DIR && docker compose up -d
  3. Once R2 is set: sudo $DEPLOY_DIR/backup.sh, then sudo systemctl enable --now revolutions-backup.timer
Log out and back in for docker group membership to apply to ${ADMIN_USER:-your user}.
NEXT
