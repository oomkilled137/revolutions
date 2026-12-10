# Deploying the Revolutions server

Everything needed to run the server stack on a fresh machine: production on Oracle Cloud and staging on the home host (#21). Nothing here is exposed on an open port. All traffic arrives through a Cloudflare Tunnel.

| File | What it is |
|---|---|
| `setup.sh` | Prepares a fresh Ubuntu 24.04, Debian 12 or EL9 (Rocky, Alma, Oracle Linux) machine: Docker, automatic security updates, swap, log limits, SSH hardening, backup timer. Safe to run again |
| `cloud-init.yaml` | Pasted into Oracle when creating the instance; fetches this folder and runs `setup.sh` on first boot |
| `compose.yml` | The stack: `db` (Postgres), `web` (Caddy), `cloudflared`, and `api` (once it exists, behind `--profile app`) |
| `Caddyfile` | Serves the web app and passes `/api/*` to the API |
| `site/` | A placeholder page until the web app is built (#27) |
| `.env.example` | Settings and secrets; copied to `.env` (never committed) |
| `backup.sh`, `restore.sh` | Nightly Postgres dump to Cloudflare R2, and restoring one |

## 1. Oracle: create the instance

Before you start: upgrade the account to **Pay As You Go** (Billing > Upgrade) so Oracle doesn't reclaim an instance it thinks is idle, and add a **budget** with an alert at $1 (Billing > Budgets).

Compute > Instances > **Create instance**:

- **Image:** Canonical Ubuntu 24.04 (pick the aarch64 build; the console usually offers the matching one once the shape is set). Oracle Linux 9 or Rocky Linux 9 work with the same scripts.
- **Shape:** Ampere > `VM.Standard.A1.Flex`, 2 OCPUs, 12 GB memory (the free allowance goes up to 4 and 24).
  If it says "out of host capacity", try another availability domain, or try again later. If every
  domain is full, `oracle-launch-retry.sh` keeps trying from Oracle Cloud Shell until one has room.
- **Networking:** create a new virtual cloud network and public subnet (the defaults), with a public IPv4 address. The public address is needed for outgoing traffic. Nothing will listen on it.
- **SSH keys:** upload your public key.
- **Boot volume:** 100 GB (the free allowance is 200 GB in total).
- **Show advanced options > Management > Initialization script:** paste `cloud-init.yaml`.
  It clones `main`, so this folder must be merged first. Before that, SSH in, clone the branch yourself, and run `sudo ./deploy/setup.sh`.

After it boots, SSH in as `ubuntu` (Oracle Linux: `opc`) and watch setup finish:

```sh
ssh ubuntu@<public-ip>
sudo tail -f /var/log/cloud-init-output.log   # ends with "Done. Next:"
```

Note the public IP: it's the address to restrict the server's YouTube API key to.

**Don't enable `ufw`** on Oracle's Ubuntu images. They ship their own iptables rules, and Oracle's network security list is the real firewall. Change it there instead (step 4).

## 2. Cloudflare: the tunnel

Zero Trust > Networks > Tunnels > **Create a tunnel** (type Cloudflared), named for example `revolutions-prod`. Copy the token from the install command (the long string after `--token`) into `.env` as `TUNNEL_TOKEN`. You don't need to install anything; the `cloudflared` container uses the token.

On the tunnel's **Public hostnames** tab, add:

| Hostname | Service |
|---|---|
| `app.<domain>` | `http://web:80` |
| `api.<domain>` | `http://api:8080` |
| `ssh.<domain>` | `ssh://host.docker.internal:22` |

Then start the stack and check the placeholder page loads at `https://app.<domain>`:

```sh
cd /opt/revolutions/deploy
nano .env          # TUNNEL_TOKEN; the database password and signing key are already generated
docker compose up -d
docker compose ps
```

`api.<domain>` answers with an error until the API exists. That's expected.

## 3. SSH through Cloudflare

Zero Trust > Access > Applications > **Add an application** (Self-hosted) for `ssh.<domain>`, with a policy that allows only your email.

On your own computer, install `cloudflared` and add to `~/.ssh/config`:

```
Host revolutions-prod
  HostName ssh.<domain>
  User ubuntu
  ProxyCommand cloudflared access ssh --hostname %h
```

`ssh revolutions-prod` opens a browser to sign in to Access the first time, then connects.

## 4. Close port 22

Once `ssh revolutions-prod` works: Networking > Virtual cloud networks > your network > Security Lists > Default Security List, and **delete the ingress rule for port 22**. The instance then accepts no inbound connections at all. (If the tunnel ever breaks, add the rule back from the Oracle console, limited to your own IP, until it's fixed.)

## 5. Backups to R2

In Cloudflare: R2 > **Create bucket** (`revolutions-backups`), then on the bucket's settings add a **lifecycle rule** deleting objects under `postgres/` after 30 days. R2 > Manage API tokens > **Create token** with *Object Read & Write* on that bucket only. Put the access key, secret and the account's S3 endpoint into `.env` (the `RCLONE_CONFIG_R2_*` lines).

```sh
sudo ./backup.sh                                       # one backup now
sudo systemctl enable --now revolutions-backup.timer   # then nightly at 03:15 UTC
sudo ./restore.sh                                      # lists backups
```

Do one restore on the home host to prove the backups work (#21): run `setup.sh` there, use the same R2 settings in its `.env`, and `sudo ./restore.sh <file>`.

## Updates and reboots

- **Security updates** install daily. Ubuntu reboots at 04:30 UTC only when an update needs it; on EL9 a weekly check does the same. Containers start again on their own.
- **The stack:** `docker compose pull && docker compose up -d` (in this folder). `git -C /opt/revolutions pull` updates these files.
- **The API**, once its image is published (#21): fill in the API lines in `.env`, then `docker compose --profile app up -d`.

## The home host (staging)

Same steps, with its own tunnel (`revolutions-staging`, hostnames `staging.<domain>` and `staging-api.<domain>`, both behind an Access application), its own `.env` and database. Skip step 4: at home your router already blocks inbound traffic.
