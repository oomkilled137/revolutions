# Running the server

The server is the Ktor API in `server/`, with Postgres, the web app's static files, a Cloudflare Tunnel and a nightly backup job, all in Docker Compose (`deploy/`). The same setup runs production (Oracle Cloud's free Ampere A1, #31), staging (a machine at home, #33) and any other Linux box. See #20 for the plan and #21 for this part.

```
Android app ─┐                          ┌─ api (Ktor) ── db (Postgres)
             ├─ Cloudflare ─ tunnel ────┤
Web app ─────┘   (TLS, DNS)  cloudflared└─ web (Caddy: web app, /api/* -> api)
                                           backup ── nightly pg_dump -> Cloudflare R2
```

- **No open ports.** No container publishes a port, and `setup.sh` turns on a firewall that lets nothing in. Traffic arrives through `cloudflared`'s outbound tunnel. SSH goes over Tailscale.
- **Portable.** Everything a host needs is `deploy/` plus `deploy/.env`. The data is in the nightly backup on R2, and the tunnel means moving machines needs no DNS change. Free-tier accounts can be suspended with little notice, so being able to rebuild a host in under an hour is the plan, not an afterthought (see [Restore](#restore-onto-a-new-host)).

## What's where

| Path | What |
|---|---|
| `server/` | The Ktor API (`dev.revolutions.server`), its migrations (`src/main/resources/db/migration`) and `Dockerfile` |
| `core/` | The classifier, trick namer, elements and chapter parser, shared with the app (#23) |
| `deploy/compose.yml` | The services: `db`, `api`, `web`, `cloudflared`, `backup` |
| `deploy/.env.example` | Every setting, and which issue each value comes from |
| `deploy/setup.sh` | Sets up a fresh Ubuntu host: Docker, firewall, update timer, start |
| `deploy/cloudflare.sh` | Creates a host's tunnel, DNS records, R2 bucket and (for staging) Access app |
| `deploy/backup/` | The backup image: `backup.sh` (nightly, or `now`, or `list`) and `restore.sh` |
| `deploy/web/` | The web image: `Dockerfile` (Caddy plus the web app's build) and `Caddyfile` |
| `web/` | The web app (#27, [web/README.md](../web/README.md)) and the fallback Worker (`web/worker/`) |
| `deploy/smoke-test.sh` | Brings the stack up locally and checks health, the web container, backup and restore |

## Images and deploys

`.github/workflows/server.yml` runs when `server/`, `core/`, `deploy/` or the Gradle build changes. It runs the tests and the smoke test, then publishes two images to GHCR for `linux/arm64` and `linux/amd64`:

- `ghcr.io/oomkilled137/revolutions-server`
- `ghcr.io/oomkilled137/revolutions-backup`

`.github/workflows/web.yml` does the same for `web/` (and `deploy/web/`): it builds and tests the web app, checks the image, and publishes `ghcr.io/oomkilled137/revolutions-web`, tagged the same way. On `main` it also deploys the fallback Worker (below) with the same build.

A push to `main` is tagged `latest`, which is what production runs. A push to any other branch is tagged `branch-<name>`, for trying it on staging. Every image is also tagged `sha-<commit>`. Server builds never make a GitHub Release, because Releases are only for the APK and Obtainium installs from them (#35).

Each host runs a systemd timer (`revolutions-update.timer`, installed by `setup.sh`) every 5 minutes. It pulls the checkout's branch (for changes to `deploy/` itself), pulls the images named in `.env`, and runs `docker compose up -d`, which recreates only the services whose image or settings changed. So merging to `main` deploys to production within about 5 minutes, and a web-only change doesn't restart the API.

**GHCR visibility:** packages created by Actions start out private. Either make the three packages public (GitHub → your profile → Packages → the package → Package settings → Change visibility), or put a GitHub token with `read:packages` in the host's `.env` (`GHCR_USER`, `GHCR_TOKEN`).

To try a branch on staging, set `SERVER_TAG=branch-<name>` (and `WEB_TAG=branch-<name>` for the web app) in staging's `.env` and run `sudo revolutions-update`. Set it back to `latest` afterwards.

## Set up a host

You need: a Cloudflare account with the domain on it, and an API token (#30), and a fresh Ubuntu 22.04 or 24.04 machine (#31 or #33) joined to Tailscale.

1. **Cloudflare, once per host**, on your own machine (it reads the token from your shell):
   ```sh
   export CLOUDFLARE_API_TOKEN=... CLOUDFLARE_ACCOUNT_ID=... DOMAIN=example.com
   deploy/cloudflare.sh production
   # staging: ACCESS_EMAILS=you@example.com deploy/cloudflare.sh staging
   ```
   It prints the host's `TUNNEL_TOKEN` and, for production, the `R2_ENDPOINT`. Then create an R2 API token with Object Read & Write on `revolutions-backups` (R2 → Manage API tokens). If you'd rather not handle the token locally, put it in the repository secrets and run the **Cloudflare setup** workflow from the Actions tab. That run doesn't print the tunnel token, because Actions logs are public here; copy it from Zero Trust → Networks → Tunnels instead.
2. **On the host:**
   ```sh
   sudo git clone https://github.com/oomkilled137/revolutions.git /opt/revolutions
   sudo /opt/revolutions/deploy/setup.sh       # creates deploy/.env and stops
   sudoedit /opt/revolutions/deploy/.env       # fill it in: tunnel token, R2, Google, admin email
   sudo /opt/revolutions/deploy/setup.sh       # installs and starts everything
   ```
   For staging, also set `BACKUP_PREFIX=staging` in `.env`, so its backups don't mix with production's.
   `setup.sh` refuses to turn on the firewall until Tailscale is up, so you can't lock yourself out of SSH. Pass `--allow-public-ssh` to keep port 22 open while you set Tailscale up, then run it again without the flag.
3. **Check:** `https://api.<domain>/health` answers `{"status":"ok","database":"ok",...}`. Nothing answers on the machine's public IP. In Oracle's console, also remove the security list's ingress rules (#31).

## Day to day

Run these in `/opt/revolutions/deploy` (with `sudo`, or as a user in the `docker` group):

| Task | Command |
|---|---|
| What's running | `docker compose ps` |
| Logs | `docker compose logs -f api` (or `web`, `backup`, `cloudflared`, `db`) |
| Update now | `sudo revolutions-update` |
| Restart the API | `docker compose restart api` |
| Back up now | `docker compose exec backup backup.sh now` |
| List backups | `docker compose exec backup backup.sh list` |
| Database shell | `docker compose exec db psql -U revolutions` |
| Change a setting | edit `.env`, then `docker compose up -d` |
| Change the YouTube key | edit `YOUTUBE_API_KEY` in `.env`, then `docker compose up -d api`; no app update needed |

**Migrations** (`server/src/main/resources/db/migration/V<n>__<name>.sql`) run when the API starts, before it serves anything. Never edit one that has been deployed; add a new one.

## Backups

The `backup` container runs `pg_dump` every night at `BACKUP_TIME` (UTC, default 03:30). It streams a compressed custom-format dump to `r2:revolutions-backups/<BACKUP_PREFIX>/revolutions-<time>.dump` and deletes dumps older than `BACKUP_KEEP_DAYS` (default 30). If you set `BACKUP_PING_URL`, for example a free healthchecks.io check, it's called after each successful backup, so a missed night alerts you. The R2 keys are only in `.env`, and the bucket is private.

## Restore onto a new host

Use this when production is gone, or for the restore drill (#33). The goal is a working copy in under an hour.

1. Set up the new host as in [Set up a host](#set-up-a-host), with the same `.env` values: the same `POSTGRES_PASSWORD` isn't needed, but the same R2 keys and `BACKUP_PREFIX` are. Use the tunnel token of the environment the host should serve. To replace production, use production's token; the tunnel moves with it, so DNS doesn't change.
2. Stop the API so nothing writes during the restore, then restore the newest backup (or name one from `backup.sh list`):
   ```sh
   cd /opt/revolutions/deploy
   docker compose stop api
   docker compose exec backup restore.sh                # newest
   # docker compose exec backup restore.sh revolutions-20270101T033000Z.dump
   docker compose start api
   ```
3. Check `https://api.<domain>/health`. If the old host could come back, stop it (`docker compose down` there), so two hosts don't serve the same tunnel.

To restore production's backup onto staging for a drill, run `restore.sh` on the staging host with `BACKUP_PREFIX=production` set for that one command: `docker compose exec -e BACKUP_PREFIX=production backup restore.sh`.

`deploy/smoke-test.sh` runs this backup → wipe → restore cycle in CI on every server change, against a local S3 server.

## Production on three hosts (#62)

Production outgrew the one-host layout above: it runs on three Oracle A1 hosts, one per availability domain, and every host serves. `deploy/compose.yml` still describes a single self-contained host (staging, a restore drill, local runs). Production's shared parts, the Postgres cluster, the tunnel and each host's front door, are set up from a separate, private infrastructure repository, because they also serve other projects. What the server itself has to do on such a cluster:

```
               ┌─ host 1: cloudflared ─ Caddy ─┐      ┌─ api + web on host 1 ─┐
Cloudflare ────┼─ host 2: cloudflared ─ Caddy ─┼──────┼─ api + web on host 2 ─┼── Postgres (Patroni:
  (one tunnel) └─ host 3: cloudflared ─ Caddy ─┘      └─ api + web on host 3 ─┘    1 primary, 2 replicas)
```

- **Every request path survives one host.** The tunnel runs on all three hosts as replicas. Each host's Caddy lists all three hosts' `api` (and `web`) as upstreams, with active health checks on `/health`, so a host whose cloudflared is connected but whose API is down still answers. On the web app's hostname, Caddy sends `/api/*` straight to the API upstreams (prefix stripped), as the `web` container would.
- **Writes go to the primary.** `DATABASE_URL` lists every Postgres node and asks for the writable one: `jdbc:postgresql://<node1>:5432,<node2>:5432,<node3>:5432/revolutions?targetServerType=primary`. Flyway runs on start through the same URL, so it always migrates the primary. After a failover, the pool's broken connections are replaced and land on the new primary.
- **The background work runs on one instance.** Imports, the scheduled sync, the 30-day refresh and the hard stop run only on the instance holding a Postgres session-level advisory lock (`WorkerLease`, key 6262). The other instances check every 20 seconds and take over when the holder stops or its database session ends, for example in a failover; the new holder starts by requeueing imports the old one left running, which resume from their saved page.
- **Migrations stay compatible with the previous release.** A deploy updates one host at a time, so for a while both versions run against the same database: add columns and tables first, and remove them in a later release.
- **Deploys are rolling.** One host at a time: build, restart, wait for `/health` to answer 200, then the next host. There's no timer that pulls on every host at once.
- **One nightly backup.** The `pg_dump` to R2 runs only on the host that currently holds the Patroni primary.
- **Failover** is Patroni with etcd on all three hosts, with automatic failover paused until the drills in #62 have passed. The runbook (switchover, manual failover, break glass, rejoining a node) is in the infrastructure repository.

## Local development

```sh
./gradlew :server:test                 # needs Docker: tests start Postgres with Testcontainers
deploy/smoke-test.sh                   # the whole stack, then tears it down
```

To keep the stack running locally, run it from `deploy/`. The API is on `localhost:8080` and the web container on `localhost:8081`:
```sh
./gradlew :server:installDist
(cd ../web && npm ci && npm run build)
POSTGRES_PASSWORD=dev TOKEN_SECRET=dev-token-secret-at-least-32-characters TUNNEL_TOKEN=unused docker compose -f compose.yml -f compose.local.yml up -d --build
```

The server reads its settings from environment variables (`server/src/main/kotlin/dev/revolutions/server/Config.kt`): `PORT`, `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `REVOLUTIONS_VERSION`, `TOKEN_SECRET`, `GOOGLE_WEB_CLIENT_ID`, `GOOGLE_ANDROID_CLIENT_ID`, `ADMIN_EMAIL`, `YOUTUBE_API_KEY`, `YOUTUBE_DAILY_QUOTA`, and the ones later issues add.

## API

The API is defined in [`server/src/main/resources/openapi.yaml`](../server/src/main/resources/openapi.yaml), and the server serves it at `/openapi.yaml`. A test fails if a route is missing from it, or if it lists a route that doesn't exist. The web app generates its TypeScript types from it. Errors are JSON: `{"error":"not_found","message":"..."}`. The web app calls the same endpoints under `app.<domain>/api/`, which the web container proxies to the API.

## Accounts and sign-in (#22)

- **Who gets in:** only emails on the invite list, plus `ADMIN_EMAIL`, who needs no invite and becomes an admin on first sign-in. Admins invite, disable and remove people through `/admin/*` (the web app's admin page, #27). Removing an invite or disabling someone signs them out everywhere at once. Removing a user also deletes their invite and all their data.
- **Sign-in:** the app or browser gets an ID token from Sign in with Google and posts it to `/auth/google`. The server checks it against Google's public keys: signature, issuer, an audience equal to one of our client IDs, expiry and a verified email. Google isn't involved after that.
- **The server's own tokens:**
  - **Access token:** a 15-minute JWT signed with `TOKEN_SECRET`. Every request also checks that its device session is live and the user is enabled.
  - **Refresh token:** random, stored only as a SHA-256 hash, valid for 90 days from its last use and replaced on every use. Presenting a replaced token again signs that device out; within 10 seconds it's treated as two tabs racing and answered with `409 refresh_retry` instead.
- **Android** gets the refresh token in the response body and keeps it encrypted.
- **The web** gets it as a `__Host-revolutions_refresh` cookie (`Secure`, `HttpOnly`, `SameSite=Strict`) that scripts can't read: for 90 days, renewed on each refresh, with "Keep me signed in"; without it, until the browser closes.
- **Devices:** `/me/devices` lists each signed-in device and can sign out one or all of them.
- **Rate limit:** sign-in and refresh allow 30 requests per 5 minutes per client address. Cloudflare's `CF-Connecting-IP` header identifies the address.
- **No Cloudflare Access on production:** its own session would expire and undo "Keep me signed in". The invite list is the gate. Staging keeps Access in front of it.

To make the first admin, put your Google email in `ADMIN_EMAIL` in `.env` and sign in. To test against a server without real Google client IDs, the tests in `server/src/test` mint ID tokens with a generated key (`FakeGoogle`).

## The catalog (#24)

The server holds one shared catalog of channels and videos. Each video is fetched from YouTube once and processed once with `core` (#23), the same classifier, trick namer, chapter parser and element scanner the app runs, so clients don't call YouTube for their library.

- **Adding a channel:** `POST /channels` takes a channel id, an `@handle` or a youtube.com link. `/channels/search` finds one by name, and `/channels/{id}/preview` shows its newest uploads first. A channel already in the catalog is added at once. A new one is queued, and the server imports it in pages, resuming where it left off after a restart. `GET /channels/{id}/import` reports progress. Built-in channels (core's `BUILT_IN_CHANNELS`) are imported at start-up for everyone.
- **Keeping it current:** every 6 hours the server checks followed and built-in channels for new uploads. Channels nobody follows are no longer synced.
- **Reprocessing:** when a change to core raises `Processing.VERSION`, the stored videos are processed again from their stored titles and descriptions, without calling YouTube.
- **Syncing clients:** every change clients should see takes a new number from one sequence. Deletions leave tombstones. `GET /library?since=<cursor>` returns exactly what changed in the caller's channels. A refresh that changes nothing a client sees doesn't bump the number, so it sends nothing.
- **YouTube's 30-day rule (#45):** every row holding YouTube data has `fetched_at`. Rows are re-fetched after 25 days. Videos that went private, became unembeddable or were deleted are removed, and so are channels that are gone. Anything that still couldn't be refreshed is deleted at 30 days, whatever happened. `/library` sends the deletions so clients drop the rows too. `/admin/catalog` shows the oldest row, which should never pass 30 days.
- **Quota:** usage is counted per Pacific day, when YouTube's quota resets, by purpose and by user, and `/admin/quota` shows it.

  | Limit | Default |
  |---|---|
  | Units the server allows itself per day (`YOUTUBE_DAILY_QUOTA`) | 9,000 |
  | Units held back for the 25-day refresh, which other work can't spend | 1,500 |
  | Search and lookup units per user per day (a search costs 100) | 1,000 |
  | New channel imports per user per day | 10 |

  When a limit is reached, the request is answered with `429` and imports wait for the next day.
- **No key:** with `YOUTUBE_API_KEY` empty, the server still serves what it has, but it doesn't import or refresh anything. Rows still age out at 30 days.

## Each user's data and sync (#25)

Each user's own data is stored per user and synced across their devices: the channels in their library, their state for each video (favorite, kind and trick fixes, resume point, last played), saved loops, play history, trick renames, hidden elements and settings. It is defined in `V4__user_data.sql` and `UserData.kt`.

- **Download:** `GET /me/sync?since=<cursor>` returns the caller's rows changed since the cursor, in pages, the same way `/library` does for the catalog. A trigger numbers every write from one sequence. Writes to one user's rows take that user's lock, so a cursor can't skip a row that committed late.
- **Upload:** `POST /me/sync` takes what a device changed, including edits made offline. For each row, the newest `updatedAt` wins. A time later than the server's clock counts as now, so a device whose clock runs fast can't win every merge. Malformed rows come back in `rejected`, and the rest are stored. Uploading the same changes again does nothing.
- **Deletes:** deletes are soft (`deleted`), so other devices hear about them. A deleted loop or history entry stays deleted, even if an offline device later uploads an edit to it. A first sync from 0 leaves deleted rows out.
- **Channels:** adding a channel goes through `POST /channels`, which imports it if needed. Sync can add a channel only if it's already in the catalog. Removing one works from either.
- **Loops and history outlive the catalog:** they have no foreign key to videos. When the catalog deletes a video (#45), the user's loops and history stay, and clients show "video unavailable".
- **History:** `DELETE /me/history` and `DELETE /me/history/{videoId}` remove history and keep resume points. With the `keep_history` setting at `false`, history uploads are dropped, and turning the setting off clears the existing history.
- **Export and deletion:**
  - `GET /me/export` downloads everything as one JSON file.
  - `DELETE /me`, with the email typed again, deletes the account, every row of theirs and their invite, at once. Admins can delete users the same way from `/admin/users`.
  - Backups keep a deleted account for `BACKUP_KEEP_DAYS` (30) at most.

## The web app and the fallback (#27)

The web app is served by the `web` container at `app.<domain>`, and `app.<domain>/api/*` is proxied to the API, so the browser sees one origin. How the app itself works (offline copy, outbox, service worker) is in [web/README.md](../web/README.md).

**When the Oracle host is down:** a Cloudflare Worker on `app.<domain>/*` (`web/worker/index.ts`) sends every request to the origin through the tunnel. If the origin doesn't answer within 4 seconds (15 for `/api`), or answers with a "host down" status (502, 504, 52x, 530), the Worker:
- serves pages and assets from its own copy of the build, which is the same `dist/` the web image holds
- answers `/api/*` with `503 {"error":"offline"}`, which switches the app to its saved copy
- adds `X-Served-By: fallback` to either answer

The app's own errors (a 500 or a 401 from the API) pass through unchanged.

The issue planned a Cloudflare Pages project for the fallback files. The Worker carries them as [static assets](https://developers.cloudflare.com/workers/static-assets/) instead. That leaves no `*.pages.dev` address to put behind Access, and no Access service token for the Worker to hold. It still fits the free plan: Workers allow 100,000 requests a day (reset at midnight UTC), and with `run_worker_first` every request to `app.<domain>` counts towards that. Set the route's request-limit failure mode to **fail open** (Workers & Pages → the Worker → Settings → Domains & Routes), so going over the limit just skips the Worker and requests go straight to the origin.

The Worker is deployed by `web.yml` on pushes to `main`, once the `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID` secrets and the `DOMAIN` variable are set (#30). The token needs Workers Scripts: Edit and Workers Routes: Edit, which #30's list already includes. Until those are set, the job is skipped with a note.

