#!/bin/sh
# Restores a backup from R2 into the database (#21, docs/SERVER.md "Restore").
#
#   restore.sh            the newest backup
#   restore.sh <name>     a given one, as listed by `backup.sh list`
#
# Replaces everything in the database. Stop the API first (docker compose stop api), so
# nothing writes during the restore; start it again afterwards.
set -eu

: "${R2_BUCKET:=revolutions-backups}" "${BACKUP_PREFIX:=production}"
export RCLONE_CONFIG=/dev/null RCLONE_CONFIG_R2_TYPE=s3 RCLONE_CONFIG_R2_PROVIDER="${RCLONE_PROVIDER:-Cloudflare}" \
       RCLONE_CONFIG_R2_ACCESS_KEY_ID="${R2_ACCESS_KEY_ID:-}" RCLONE_CONFIG_R2_SECRET_ACCESS_KEY="${R2_SECRET_ACCESS_KEY:-}" \
       RCLONE_CONFIG_R2_ENDPOINT="${R2_ENDPOINT:-}" RCLONE_CONFIG_R2_NO_CHECK_BUCKET=true
remote="r2:$R2_BUCKET/$BACKUP_PREFIX"

name="${1:-$(rclone lsf "$remote" --include 'revolutions-*.dump' | sort | tail -n 1)}"
[ -n "$name" ] || { echo "No backups found in $remote" >&2; exit 1; }

file=$(mktemp)
echo "Downloading $remote/$name"
rclone copyto "$remote/$name" "$file"
echo "Restoring into $PGDATABASE on $PGHOST (this replaces its contents)"
pg_restore --clean --if-exists --no-owner --no-privileges --single-transaction --exit-on-error -d "$PGDATABASE" "$file"
rm -f "$file"
echo "Restored $name. Start the API again: docker compose start api"
