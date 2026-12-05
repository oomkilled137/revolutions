#!/bin/sh
# Postgres -> Cloudflare R2 (#21).
#
#   backup.sh schedule   (the container's default) wait for BACKUP_TIME (UTC) each day, back up
#   backup.sh now        one backup straight away
#   backup.sh list       the backups in the bucket, oldest first
#
# Each backup is a custom-format pg_dump (compressed; restore with restore.sh) streamed to
# r2:$R2_BUCKET/$BACKUP_PREFIX/revolutions-<UTC time>.dump. Backups older than
# BACKUP_KEEP_DAYS are deleted afterwards. Connection settings come from PG* variables.
set -eu

: "${R2_BUCKET:=revolutions-backups}" "${BACKUP_PREFIX:=production}" "${BACKUP_TIME:=03:30}" "${BACKUP_KEEP_DAYS:=30}"

# rclone reads its remote from the environment: no config file holds the keys.
export RCLONE_CONFIG=/dev/null RCLONE_CONFIG_R2_TYPE=s3 RCLONE_CONFIG_R2_PROVIDER="${RCLONE_PROVIDER:-Cloudflare}" \
       RCLONE_CONFIG_R2_ACCESS_KEY_ID="${R2_ACCESS_KEY_ID:-}" RCLONE_CONFIG_R2_SECRET_ACCESS_KEY="${R2_SECRET_ACCESS_KEY:-}" \
       RCLONE_CONFIG_R2_ENDPOINT="${R2_ENDPOINT:-}" RCLONE_CONFIG_R2_NO_CHECK_BUCKET=true RCLONE_CONFIG_R2_ACL=private
remote="r2:$R2_BUCKET/$BACKUP_PREFIX"

log() { echo "$(date -u '+%Y-%m-%d %H:%M:%S') backup: $*"; }

configured() {
  [ -n "${R2_ACCESS_KEY_ID:-}" ] && [ -n "${R2_SECRET_ACCESS_KEY:-}" ] && [ -n "${R2_ENDPOINT:-}" ]
}

backup_now() {
  configured || { log "R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY or R2_ENDPOINT is not set; no backup taken"; return 1; }
  name="revolutions-$(date -u +%Y%m%dT%H%M%SZ).dump"
  log "dumping to $remote/$name"
  # pipefail isn't in POSIX sh: write pg_dump's status to a file to catch its failure.
  status=$(mktemp)
  { pg_dump --format=custom --no-owner --no-privileges; echo $? > "$status"; } | rclone rcat "$remote/$name"
  if [ "$(cat "$status")" != 0 ]; then
    log "pg_dump failed; deleting the partial upload"
    rclone deletefile "$remote/$name" || true
    return 1
  fi
  size=$(rclone size --json "$remote/$name" | sed -n 's/.*"bytes":\([0-9]*\).*/\1/p')
  [ "${size:-0}" -gt 0 ] || { log "uploaded backup is empty"; return 1; }
  log "done, $size bytes"
  rclone delete --min-age "${BACKUP_KEEP_DAYS}d" "$remote" && log "deleted backups older than $BACKUP_KEEP_DAYS days"
  if [ -n "${BACKUP_PING_URL:-}" ]; then wget -q -T 10 -O /dev/null "$BACKUP_PING_URL" || log "ping failed"; fi
}

seconds_until() { # HH:MM (UTC) -> seconds from now until its next occurrence
  now=$(date -u +%s)
  target=$(date -u -d "$(date -u +%Y-%m-%d) $1:00" +%s)
  [ "$target" -gt "$now" ] || target=$((target + 86400))
  echo $((target - now))
}

case "${1:-schedule}" in
  now) backup_now ;;
  list) rclone lsl "$remote" | sort -k2,3 ;;
  schedule)
    configured || log "warning: R2 isn't configured yet (see deploy/.env.example); backups will fail until it is"
    while true; do
      wait=$(seconds_until "$BACKUP_TIME")
      log "next backup at $BACKUP_TIME UTC, in $((wait / 60)) minutes"
      sleep "$wait"
      backup_now || log "BACKUP FAILED"
    done
    ;;
  *) echo "usage: backup.sh [schedule|now|list]" >&2; exit 2 ;;
esac
