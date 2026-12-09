#!/usr/bin/env bash
# Restores a backup from R2 into this machine's database, replacing what's there.
#   sudo ./restore.sh                 # lists the backups
#   sudo ./restore.sh <file.dump>     # restores one, e.g. revolutions-20270101-031500.dump
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
rclone() { docker run --rm -i --env-file .env rclone/rclone "$@"; }

if [ $# -eq 0 ]; then
  rclone lsf "r2:$R2_BUCKET/postgres/" --files-only --include '*.dump' | sort
  exit 0
fi

file=$1
read -r -p "Replace the '$POSTGRES_DB' database on $(hostname) with $file? Type yes: " answer
[ "$answer" = yes ] || { echo "Cancelled."; exit 1; }

# Stop the API so nothing writes during the restore (it's fine if it isn't running).
docker compose --profile app stop api 2>/dev/null || true
docker compose up -d --wait db
rclone cat "r2:$R2_BUCKET/postgres/$file" |
  docker compose exec -T db sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists --no-owner'
echo "Restored $file. Start the API again with: docker compose --profile app up -d"
