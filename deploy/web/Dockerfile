# The web container (#21, #27): Caddy with the web app's built files. Build from the repository
# root after `npm run build` in web/, so the image holds exactly the build CI also sends to
# Cloudflare Pages (the fallback, #27):
#   docker build -f deploy/web/Dockerfile .
FROM caddy:2-alpine
COPY deploy/web/Caddyfile /etc/caddy/Caddyfile
COPY web/dist /srv
