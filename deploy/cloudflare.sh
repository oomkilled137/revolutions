#!/usr/bin/env bash
# Creates the Cloudflare side of a host (#21, #30) through Cloudflare's API. Safe to run again:
# it finds what already exists and only fills in what's missing or changed.
#
#   export CLOUDFLARE_API_TOKEN=...      # the custom token from #30 (never commit it)
#   export CLOUDFLARE_ACCOUNT_ID=...
#   export DOMAIN=example.com
#   deploy/cloudflare.sh production      # api.<domain>, app.<domain>, the R2 bucket
#   ACCESS_EMAILS=you@example.com deploy/cloudflare.sh staging
#                                        # staging-api.<domain>, staging.<domain>, behind Access
#
# For each environment it makes a Cloudflare Tunnel named revolutions-<env>, managed from
# Cloudflare (no config file on the host), routes its hostnames to the containers in
# compose.yml (api:8080 and web:80), points proxied DNS records at it, and prints the tunnel
# token for that host's .env (TUNNEL_TOKEN). Production also gets the R2 bucket for backups.
# Staging also gets a Cloudflare Access app that lets only ACCESS_EMAILS in. Production has no
# Access app: the server's own sign-in is the gate (#22).
#
# Options:
#   --no-token   don't print the tunnel token (for CI logs, which are public here)
#   --dry-run    print the API calls instead of making them
# Needs curl and jq.
set -euo pipefail

env_name=""
print_token=true
dry_run=false
for arg in "$@"; do
  case "$arg" in
    production|staging) env_name="$arg" ;;
    --no-token) print_token=false ;;
    --dry-run) dry_run=true ;;
    -h|--help) sed -n '2,27p' "$0"; exit 0 ;;
    *) echo "Unknown argument: $arg" >&2; exit 2 ;;
  esac
done
[ -n "$env_name" ] || { echo "Usage: $0 production|staging [--no-token] [--dry-run]" >&2; exit 2; }
: "${CLOUDFLARE_API_TOKEN:?set CLOUDFLARE_API_TOKEN}" "${CLOUDFLARE_ACCOUNT_ID:?set CLOUDFLARE_ACCOUNT_ID}" "${DOMAIN:?set DOMAIN}"
command -v jq > /dev/null || { echo "jq is required" >&2; exit 1; }

account="$CLOUDFLARE_ACCOUNT_ID"
tunnel_name="revolutions-$env_name"
bucket="${R2_BUCKET:-revolutions-backups}"
if [ "$env_name" = production ]; then
  api_host="api.$DOMAIN"; web_host="app.$DOMAIN"
else
  api_host="staging-api.$DOMAIN"; web_host="staging.$DOMAIN"
  : "${ACCESS_EMAILS:?set ACCESS_EMAILS (comma-separated) for who may open staging}"
fi

# api METHOD PATH [JSON BODY]: prints the response's .result; fails on success=false.
api() {
  local method=$1 path=$2 body=${3:-}
  if $dry_run; then
    echo "DRY RUN: $method $path ${body:+$(jq -c . <<<"$body")}" >&2
    case "$method $path" in
      "GET "*"/cfd_tunnel?"*|"GET "*"/dns_records?"*|"GET "*"/access/apps"*) echo '[]' ;;
      "GET /zones?"*) echo '[{"id":"ZONE_ID"}]' ;;
      "GET "*"/token") echo '"TUNNEL_TOKEN"' ;;
      "GET "*"/r2/buckets/"*) return 1 ;;
      *) echo '{"id":"NEW_ID"}' ;;
    esac
    return 0
  fi
  local response
  response=$(curl -sS -X "$method" "https://api.cloudflare.com/client/v4$path" \
    -H "Authorization: Bearer $CLOUDFLARE_API_TOKEN" -H "Content-Type: application/json" \
    ${body:+--data "$body"})
  if [ "$(jq -r '.success' <<<"$response")" != true ]; then
    echo "Cloudflare API error on $method $path: $(jq -c '.errors' <<<"$response" 2> /dev/null || echo "$response")" >&2
    return 1
  fi
  jq '.result' <<<"$response"
}

echo "==> Tunnel $tunnel_name"
tunnel_id=$(api GET "/accounts/$account/cfd_tunnel?name=$tunnel_name&is_deleted=false" | jq -r '.[0].id // empty')
if [ -z "$tunnel_id" ]; then
  tunnel_id=$(api POST "/accounts/$account/cfd_tunnel" "$(jq -n --arg n "$tunnel_name" '{name: $n, config_src: "cloudflare"}')" | jq -r '.id')
  echo "Created tunnel $tunnel_id"
else
  echo "Found tunnel $tunnel_id"
fi

echo "==> Routes: $api_host -> api:8080, $web_host -> web:80"
api PUT "/accounts/$account/cfd_tunnel/$tunnel_id/configurations" "$(jq -n --arg api "$api_host" --arg web "$web_host" '{config: {ingress: [
  {hostname: $api, service: "http://api:8080"},
  {hostname: $web, service: "http://web:80"},
  {service: "http_status:404"}
]}}')" > /dev/null

echo "==> DNS"
zone_id=$(api GET "/zones?name=$DOMAIN" | jq -r '.[0].id // empty')
[ -n "$zone_id" ] || { echo "Zone $DOMAIN isn't in this Cloudflare account (or the token can't see it)" >&2; exit 1; }
for host in "$api_host" "$web_host"; do
  record=$(jq -n --arg name "$host" --arg target "$tunnel_id.cfargotunnel.com" \
    '{type: "CNAME", name: $name, content: $target, proxied: true, comment: "Revolutions tunnel (deploy/cloudflare.sh)"}')
  existing=$(api GET "/zones/$zone_id/dns_records?name=$host" | jq -r '.[0].id // empty')
  if [ -n "$existing" ]; then
    api PUT "/zones/$zone_id/dns_records/$existing" "$record" > /dev/null
    echo "Updated $host"
  else
    api POST "/zones/$zone_id/dns_records" "$record" > /dev/null
    echo "Created $host"
  fi
done

if [ "$env_name" = production ]; then
  echo "==> R2 bucket $bucket"
  if api GET "/accounts/$account/r2/buckets/$bucket" > /dev/null 2>&1; then
    echo "Found it"
  else
    api POST "/accounts/$account/r2/buckets" "$(jq -n --arg n "$bucket" '{name: $n}')" > /dev/null
    echo "Created it"
  fi
  echo "R2_ENDPOINT=https://$account.r2.cloudflarestorage.com"
  echo "Next: R2 -> Manage API tokens -> create a token with Object Read & Write on $bucket only,"
  echo "and put its key ID and secret in the host's .env (R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY)."
  echo "Staging backs up to the same bucket under BACKUP_PREFIX=staging."
else
  echo "==> Access for $web_host and $api_host"
  include=$(jq -n --arg emails "$ACCESS_EMAILS" '$emails | split(",") | map(gsub("^\\s+|\\s+$"; "")) | map(select(length > 0)) | map({email: {email: .}})')
  for host in "$web_host" "$api_host"; do
    app=$(jq -n --arg name "Revolutions $host" --arg host "$host" --argjson include "$include" '{
      name: $name, domain: $host, type: "self_hosted", session_duration: "720h",
      app_launcher_visible: false,
      policies: [{name: "Allowed people", decision: "allow", include: $include}]
    }')
    existing=$(api GET "/accounts/$account/access/apps" | jq -r --arg host "$host" '.[] | select(.domain == $host) | .id' | head -n 1)
    if [ -n "$existing" ]; then
      api PUT "/accounts/$account/access/apps/$existing" "$app" > /dev/null
      echo "Updated Access app for $host"
    else
      api POST "/accounts/$account/access/apps" "$app" > /dev/null
      echo "Created Access app for $host"
    fi
  done
fi

echo "==> Tunnel token"
if $print_token; then
  token=$(api GET "/accounts/$account/cfd_tunnel/$tunnel_id/token" | jq -r '.')
  echo "Put this in the $env_name host's .env (it's a secret):"
  echo "TUNNEL_TOKEN=$token"
else
  echo "Not printed (--no-token). Get it from Zero Trust -> Networks -> Tunnels -> $tunnel_name,"
  echo "or run this script on your own machine."
fi
echo "Done: https://$api_host/health answers once the host runs deploy/setup.sh."
