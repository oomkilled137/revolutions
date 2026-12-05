#!/usr/bin/env bash
# End-to-end check of deploy/ on this machine (#21), run by CI and by hand:
#   1. builds the server and backup images from this checkout
#   2. starts db, api, web and backup (an rclone S3 server stands in for R2; cloudflared is left out)
#   3. checks /health on the API and through the web container's /api proxy
#   4. backs up, wipes the database, restores the backup, and checks the data came back
# Needs Docker with Compose and a JDK. Cleans up after itself.
set -euo pipefail
cd "$(dirname "$0")"

export POSTGRES_PASSWORD=smoke-test-password TOKEN_SECRET=smoke-test-token-secret-at-least-32-chars TUNNEL_TOKEN=unused
project=revolutions-smoke
dc() { docker compose -p "$project" -f compose.yml -f compose.local.yml -f compose.smoke.yml "$@"; }
cleanup() { dc down -v --remove-orphans > /dev/null 2>&1 || true; }
trap cleanup EXIT
fail() { echo "SMOKE TEST FAILED: $*" >&2; dc logs --tail 50 >&2 || true; exit 1; }

echo "== Building"
(cd .. && ./gradlew :server:installDist -q)
dc build -q

echo "== Starting"
dc up -d db api web backup s3
dc exec -T s3 mkdir -p /data/smoke

wait_healthy() {
  for _ in $(seq 1 60); do
    if curl -fsS "$1" > /dev/null 2>&1; then return 0; fi
    sleep 2
  done
  return 1
}
wait_healthy http://127.0.0.1:8080/health || fail "API never became healthy"
curl -fsS http://127.0.0.1:8080/health | grep -q '"status":"ok"' || fail "API /health isn't ok"
curl -fsS http://127.0.0.1:8081/api/health | grep -q '"status":"ok"' || fail "web's /api proxy doesn't reach the API"
curl -fsS http://127.0.0.1:8081/some/deep/link | grep -q '<title>Revolutions</title>' || fail "web doesn't fall back to index.html"
curl -fsSI http://127.0.0.1:8081/ | grep -qi 'cache-control: no-cache' || fail "index.html is cacheable"
dc exec -T api /app/healthcheck.sh || fail "the container health check fails on a healthy API"
echo "health OK, web proxy OK"

psql() { dc exec -T db psql -U revolutions -d revolutions -tAc "$1"; }
echo "== Backup and restore"
psql "create table smoke_marker (v text); insert into smoke_marker values ('before-backup');"
dc exec -T backup backup.sh now || fail "backup failed"
dc exec -T backup backup.sh list | grep -q 'revolutions-.*\.dump' || fail "backup isn't in the bucket"
psql "drop table smoke_marker; delete from server_info;"
dc stop api > /dev/null
dc exec -T backup restore.sh || fail "restore failed"
dc start api > /dev/null
[ "$(psql 'select v from smoke_marker')" = "before-backup" ] || fail "restored data is missing"
[ "$(psql 'select count(*) from server_info')" = "1" ] || fail "restored schema is missing"
wait_healthy http://127.0.0.1:8080/health || fail "API isn't healthy after the restore"
echo "backup, restore OK"

echo "SMOKE TEST PASSED"
