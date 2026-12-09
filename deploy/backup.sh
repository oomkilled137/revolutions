#!/usr/bin/env bash
# Dumps Postgres and uploads it to Cloudflare R2. Run by the revolutions-backup.timer
# that setup.sh installs; safe to run by hand: sudo ./backup.sh
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

stamp=$(date -u +%Y%m%d-%H%M%S)
name="postgres/revolutions-$stamp.dump"
rclone() { docker run --rm -i --env-file .env rclone/rclone "$@"; }

# Upload under a temporary name and rename only after pg_dump finished, so a failed dump
# never looks like a good backup.
docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' |
  rclone rcat "r2:$R2_BUCKET/$name.partial"
rclone moveto "r2:$R2_BUCKET/$name.partial" "r2:$R2_BUCKET/$name"
echo "Backed up to r2:$R2_BUCKET/$name"

if [ -n "${HEALTHCHECK_URL:-}" ]; then
  curl -fsS -m 10 --retry 3 "$HEALTHCHECK_URL" >/dev/null || echo "Healthcheck ping failed" >&2
fi
