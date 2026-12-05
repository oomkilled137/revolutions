#!/usr/bin/env bash
# Sets up a fresh Ubuntu machine (22.04 or 24.04, arm64 or amd64) to run the server (#21):
# Oracle's Ampere A1 in production (#31), the home staging host (#33), or any VPS.
#
#   git clone https://github.com/oomkilled137/revolutions.git /opt/revolutions
#   sudo /opt/revolutions/deploy/setup.sh
#
# Run it again at any time: every step is safe to repeat. It
#   1. installs Docker (with Compose) and turns on automatic security updates,
#   2. turns on a firewall that allows no inbound traffic at all, except over Tailscale,
#   3. creates deploy/.env from .env.example (with a generated database password) and stops so
#      you can fill in the rest, the first time,
#   4. installs a timer that every 5 minutes pulls this checkout's branch and new images, and
#      restarts only the services that changed,
#   5. starts everything and waits for the API to be healthy.
#
# Everything reaches the machine through the Cloudflare Tunnel (cloudflared, in compose.yml),
# and SSH only through Tailscale (#29). Options:
#   --allow-public-ssh   keep port 22 open (only while you set up Tailscale; run again without)
#   --no-firewall        leave the firewall alone (e.g. a home host behind its own)
set -euo pipefail

allow_public_ssh=false
firewall=true
for arg in "$@"; do
  case "$arg" in
    --allow-public-ssh) allow_public_ssh=true ;;
    --no-firewall) firewall=false ;;
    -h|--help) sed -n '2,24p' "$0"; exit 0 ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

[ "$(id -u)" = 0 ] || { echo "Run as root: sudo $0 $*" >&2; exit 1; }
deploy_dir="$(cd "$(dirname "$0")" && pwd)"
repo_dir="$(cd "$deploy_dir/.." && pwd)"
step() { echo; echo "==> $*"; }

step "Docker"
if ! command -v docker > /dev/null || ! docker compose version > /dev/null 2>&1; then
  # Docker's own install script sets up its apt repository (docker-ce and the compose plugin).
  curl -fsSL https://get.docker.com | sh
fi
systemctl enable --now docker
docker --version

step "Automatic security updates"
DEBIAN_FRONTEND=noninteractive apt-get install -y -q unattended-upgrades > /dev/null
dpkg-reconfigure -f noninteractive unattended-upgrades

if $firewall; then
  step "Firewall: no inbound traffic"
  DEBIAN_FRONTEND=noninteractive apt-get install -y -q ufw > /dev/null
  ufw --force reset > /dev/null
  ufw default deny incoming
  ufw default allow outgoing
  if ip link show tailscale0 > /dev/null 2>&1; then
    ufw allow in on tailscale0 comment "Tailscale (SSH)"
    echo "SSH stays reachable over Tailscale."
  elif ! $allow_public_ssh; then
    cat >&2 <<'MSG'
Tailscale isn't running here, so turning on the firewall would lock you out of SSH.
Either set up Tailscale first (curl -fsSL https://tailscale.com/install.sh | sh && tailscale up --ssh)
and run this again, or run it with --allow-public-ssh for now.
MSG
    exit 1
  fi
  if $allow_public_ssh; then
    ufw allow 22/tcp comment "public SSH (temporary)"
    echo "WARNING: port 22 is open. Run setup.sh again without --allow-public-ssh once Tailscale works."
  fi
  # Containers publish no ports (compose.yml), so Docker adds no inbound rules either.
  ufw --force enable
  ufw status verbose
fi

step "Configuration (deploy/.env)"
env_file="$deploy_dir/.env"
if [ ! -f "$env_file" ]; then
  cp "$deploy_dir/.env.example" "$env_file"
  chmod 600 "$env_file"
  for name in POSTGRES_PASSWORD TOKEN_SECRET; do
    sed -i "s|^$name=$|$name=$(openssl rand -hex 32)|" "$env_file"
  done
  cat <<MSG
Created $env_file with a generated database password and token secret.
Fill in the rest (the values from #30, #31 and #32; each line says where it comes from), then run
this script again:
    sudoedit $env_file
MSG
  exit 0
fi
chmod 600 "$env_file"
# Secrets added by later versions of .env.example: generate them in an existing .env too.
for name in POSTGRES_PASSWORD TOKEN_SECRET; do
  if ! grep -qE "^$name=" "$env_file"; then echo "$name=" >> "$env_file"; fi
  if grep -qE "^$name=$" "$env_file"; then
    sed -i "s|^$name=$|$name=$(openssl rand -hex 32)|" "$env_file" && echo "Generated $name in .env"
  fi
done
missing=$(grep -E '^(POSTGRES_PASSWORD|TOKEN_SECRET|TUNNEL_TOKEN)=$' "$env_file" | cut -d= -f1 || true)
[ -z "$missing" ] || { echo "Set these in $env_file first: $missing" >&2; exit 1; }
for name in R2_ACCESS_KEY_ID R2_SECRET_ACCESS_KEY R2_ENDPOINT YOUTUBE_API_KEY GOOGLE_WEB_CLIENT_ID ADMIN_EMAIL; do
  grep -qE "^$name=.+" "$env_file" || echo "Note: $name is empty in .env; the features that need it won't work yet."
done

# Private GHCR packages need a login; public ones don't.
ghcr_user=$(sed -n 's/^GHCR_USER=//p' "$env_file")
ghcr_token=$(sed -n 's/^GHCR_TOKEN=//p' "$env_file")
if [ -n "$ghcr_user" ] && [ -n "$ghcr_token" ]; then
  echo "$ghcr_token" | docker login ghcr.io -u "$ghcr_user" --password-stdin > /dev/null && echo "Logged in to ghcr.io"
fi

step "Update timer"
cat > /usr/local/bin/revolutions-update <<EOF
#!/bin/sh
# Installed by deploy/setup.sh: follow this checkout's branch and the images it names.
# 'docker compose up -d' recreates only the services whose image or settings changed.
set -e
cd "$deploy_dir"
git -C "$repo_dir" pull --ff-only --quiet || echo "git pull failed; running the current checkout"
docker compose pull --quiet
docker compose up -d --remove-orphans
docker image prune -f > /dev/null
EOF
chmod 755 /usr/local/bin/revolutions-update
cat > /etc/systemd/system/revolutions-update.service <<'EOF'
[Unit]
Description=Pull and restart changed Revolutions services
After=docker.service network-online.target
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/local/bin/revolutions-update
EOF
cat > /etc/systemd/system/revolutions-update.timer <<'EOF'
[Unit]
Description=Check for new Revolutions images every 5 minutes

[Timer]
OnBootSec=2min
OnUnitActiveSec=5min

[Install]
WantedBy=timers.target
EOF
systemctl daemon-reload
systemctl enable --now revolutions-update.timer

step "Starting"
cd "$deploy_dir"
docker compose pull --quiet
docker compose up -d --remove-orphans
echo "Waiting for the API..."
for _ in $(seq 1 60); do
  if docker compose exec -T web wget -qO- http://api:8080/health 2> /dev/null | grep -q '"status":"ok"'; then
    docker compose ps
    echo
    echo "The server is up. Check it from outside: https://api.<your domain>/health"
    echo "Logs: cd $deploy_dir && docker compose logs -f"
    exit 0
  fi
  sleep 5
done
docker compose ps
docker compose logs --tail 30 api
echo "The API didn't become healthy in 5 minutes; see the log above." >&2
exit 1
