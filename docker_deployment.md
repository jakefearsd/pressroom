# Deploying Pressroom with Docker

A from-scratch runbook for taking Pressroom from a fresh VPS to a TLS-terminated,
backed-up, one-command-upgradeable deployment using `docker-compose.prod.yml`.
This describes the actual production stack shipped in this tree, not a
hypothetical one — every file it references exists in the repo.

If you're looking for the **local development** stack instead (Postgres
only, run the app via `./pressroom dev`), see the root `docker-compose.yml` and
`CLAUDE.md`. This document is for a real deployment on a server with a
public IP.

## Contents

1. [Prerequisites](#prerequisites)
2. [Get the deploy files onto the host](#get-the-deploy-files-onto-the-host)
3. [Configure `.env`](#configure-env)
4. [DNS](#dns)
   - [Behind a tunnel or a proxy on another host](#behind-a-tunnel-or-a-proxy-on-another-host)
   - [Large uploads](#large-uploads)
5. [First run](#first-run)
   - [Mail and account recovery](#mail-and-account-recovery)
   - [The context path](#the-context-path)
   - [Custom domains (virtual hosting)](#custom-domains-virtual-hosting)
6. [TLS](#tls)
7. [Health monitoring](#health-monitoring)
8. [The back-office suite](#the-back-office-suite)
9. [Analytics](#analytics)
10. [Newsletter](#newsletter)
11. [Reader sign-in (Google)](#reader-sign-in-google)
    - [Two-realm sign-in (Keycloak)](#two-realm-sign-in-keycloak)
12. [Comments](#comments)
13. [Backup and restore](#backup-and-restore)
14. [Test a release locally before deploying it](#test-a-release-locally-before-deploying-it)
15. [Upgrades](#upgrades)
16. [Firewall](#firewall)
17. [Troubleshooting](#troubleshooting)

## Prerequisites

- A host with a public IP and a Docker Engine with the Compose plugin,
  **v2.17 or newer** (`docker compose version`) — the compose file uses
  `depends_on: condition: service_completed_successfully`, which older
  Compose rejects with a schema error rather than misbehaving quietly. Any
  VPS-sized box works otherwise; Pressroom plus Postgres is comfortable on
  1 vCPU / 2GB RAM for a handful of low-traffic blogs.
- A domain name (e.g. `blog.example.com`) with an A/AAAA record you control,
  **or** none at all if you only want to run over plain HTTP on a LAN (see
  [DNS](#dns) — Caddy supports both modes).
- Ports 80 and 443 reachable from the internet (Caddy needs 80 for the ACME
  HTTP-01 challenge even if you only ever browse over HTTPS), **or** a tunnel
  connector such as `cloudflared` on another machine that forwards to this
  host (see [Behind a tunnel or a proxy on another
  host](#behind-a-tunnel-or-a-proxy-on-another-host)).
- Outbound SMTP relay credentials if you want password-reset mail to work
  (`mail.hostname`/`mail.port`/optional `mail.username`/`mail.password`).
  Pressroom runs fine without mail configured; that feature just won't send
  anything.
- A folder for backups on a disk other than the one holding Docker's volumes
  (`BACKUP_HOST_DIR`). It must exist before the first deploy; see [First
  run](#first-run).
- Nothing needs to be pre-installed on the host besides Docker: the app image
  bakes in its own JRE, themes, and migration SQL (see `Dockerfile`); Caddy
  and Postgres run from their own images. The app image also bakes in
  `cwebp` (the `webp` package, Debian's name for libwebp-tools), so WebP
  renditions of uploaded images are generated in production automatically.
  If you ever run the WAR outside this image, install libwebp-tools/webp
  yourself — Pressroom feature-detects the binary at startup and quietly falls
  back to a JPEG/PNG-only rendition ladder when it is missing.

## Get the deploy files onto the host

There is no git checkout on the deploy host at all. Everything the stack
needs lives in two published images (`ghcr.io/jakefearsd/pressroom` and
`ghcr.io/jakefearsd/pressroom-caddy`) — nothing is bind-mounted from a working
tree. The host needs exactly three files, all attached to the GitHub Release
for the version you're deploying: `docker-compose.prod.yml`, `env.example` and
`deploy.sh`. Download them into one directory, e.g. `/opt/pressroom`. The
`latest` links below name the newest release; for a particular one, use
`releases/download/v<version>/` instead, as [Upgrades](#upgrades) does:

```bash
mkdir -p /opt/pressroom && cd /opt/pressroom
curl -LO https://github.com/jakefearsd/pressroom/releases/latest/download/docker-compose.prod.yml
curl -LO https://github.com/jakefearsd/pressroom/releases/latest/download/env.example
curl -LO https://github.com/jakefearsd/pressroom/releases/latest/download/deploy.sh
chmod +x deploy.sh
mv env.example .env
```

The release also carries `upgrade.sh`, which [Upgrades](#upgrades) uses, and
`pressroom-api`, the command-line client for the automation API
(`docs/api/README.md`); a first deploy needs neither.

(The release asset is named `env.example`, not `.env.example` — GitHub
renames any release asset whose filename starts with a dot, so a link built
from the dotted name would 404.)

(If you maintain a different fork, the `IMAGE_VERSION` tag in your `.env`
still resolves against `ghcr.io/jakefearsd/pressroom` unless you also edit the
image names in `docker-compose.prod.yml` to point at your fork's GHCR path.)

## Configure `.env`

`docker-compose.prod.yml` reads all of its configuration — infrastructure
settings **and** the app's own runtime properties — from a `.env` file next
to it (gitignored — it holds secrets). You already renamed the downloaded
`env.example` to `.env` above; edit it in place. Every `changeme-...` value
in it is a placeholder: `deploy.sh` refuses to start the stack while any
setting still holds one, and names each.

The `app` service loads `.env` wholesale via `env_file: .env`, not just the
`PRESSROOM_*` keys `WebloggerConfig` actually reads — every variable in the
file, including `POSTGRES_PASSWORD` and `PRESSROOM_ANALYTICS_UMAMI_PASSWORD`,
ends up in the `app` container's environment and
is visible to anything that can read it: `docker inspect`, `/proc/1/environ`
inside the container, `docker compose config`. This is a deliberate
tradeoff (one file, one place to look, matching what a bare-metal deploy
would keep in environment variables anyway), not an oversight — but it does
mean `.env`'s file permissions and who has shell access to the host are the
actual secret boundary, same as they would be for any other
environment-variable-configured container.

`.env` has four parts:

- **Images.** `IMAGE_VERSION` is the tag shared by both
  `ghcr.io/jakefearsd/pressroom` and `ghcr.io/jakefearsd/pressroom-caddy` — they are
  published together from one release job and must move together. Published
  only when a `v*.*.*` tag is pushed (`.github/workflows/release.yml`), so
  this is always a specific release, never "whatever was on master." Pin it
  to the version you intend to run rather than floating; see
  [Upgrades](#upgrades) for how to move it forward deliberately.

  **After the first tagged release:** GHCR packages are private by default
  the first time they're published, so an anonymous `docker compose pull`
  will fail with "denied"/"unauthorized" until you do one of the following:
  on GitHub, go to the package's own page (under your account/org's Packages
  tab) → Package settings → Change visibility → Public; or keep it private
  and instead `docker login ghcr.io` on the VPS with a PAT that has
  `read:packages`.
- **`SITE_DOMAIN`** — your real domain (e.g. `blog.example.com`) for
  auto-TLS, or `:80` for a domain-less LAN/testing deployment with plain
  HTTP only (see [TLS](#tls)). Deliberately not named `PRESSROOM_DOMAIN`: that
  prefix is reserved for app configuration (below), and a stray
  `PRESSROOM_DOMAIN` would be overlaid onto the app's properties as a junk key
  named `domain`.
- **The `PRESSROOM_*` block — the app's entire runtime configuration.** There is
  no properties file in the image; every property the app reads comes from
  `PRESSROOM_*` variables in this file, overlaid onto the image's built-in
  defaults by `WebloggerConfig.applyEnvironmentOverrides` at startup: strip
  the `PRESSROOM_` prefix, lowercase the remainder, turn `_` into `.` to get the
  property name — so `PRESSROOM_DATABASE_JDBC_USERNAME` sets
  `database.jdbc.username`, `PRESSROOM_MAIL_HOSTNAME` sets `mail.hostname`, and
  so on for any key documented in
  `app/src/main/resources/com/wikantik/pressroom/config/pressroom.properties`.
  The variables `.env.example` ships (and their meaning) are:
  - `PRESSROOM_INSTALLATION_TYPE=auto` — the app applies no migration itself;
    by then the `provision` service has already applied every pending one
    (see [First run](#first-run)). If one is still pending, the app does not
    start and every request, public pages included, lands on the install
    wizard: check `docker compose logs provision`.
    (The other value, `manual`, the built-in default, applies pending
    migrations silently at startup. The names read backwards.)
  - `PRESSROOM_DATABASE_CONFIGURATIONTYPE`, `PRESSROOM_DATABASE_JDBC_DRIVERCLASS`,
    `PRESSROOM_DATABASE_JDBC_CONNECTIONURL` — fixed by the image's layout and the
    compose network (the connection URL's host is the `postgres` service
    name); normally leave these as shipped.
  - `PRESSROOM_DATABASE_JDBC_USERNAME` / `PRESSROOM_DATABASE_JDBC_PASSWORD` — **must
    match** `POSTGRES_USER` / `POSTGRES_PASSWORD` below. The two are not
    templated against each other; keep them in sync by hand. The same is true
    of the database **name**: `PRESSROOM_DATABASE_JDBC_CONNECTIONURL`'s trailing
    path segment (`.../pressroom`) and `POSTGRES_DB` below are two independent
    strings, not one templated value. Changing `POSTGRES_DB` alone makes
    `provision` create and migrate a database under the new name while the
    app's connection URL still points at the old one — the app fails to
    bootstrap against a database that was never migrated, rather than
    against a missing one, which reads like a permissions problem rather
    than the name mismatch it actually is. Change both together.
  - `PRESSROOM_THEMES_DIR`, `PRESSROOM_MEDIAFILES_STORAGE_DIR`,
    `PRESSROOM_SEARCH_INDEX_DIR`, `PRESSROOM_UPLOADS_DIR` — match the image's own
    layout and the volumes `docker-compose.prod.yml` mounts; no reason to
    change them.
  - `PRESSROOM_MAIL_CONFIGURATIONTYPE`, `PRESSROOM_MAIL_HOSTNAME`,
    `PRESSROOM_MAIL_PORT`, and optionally `PRESSROOM_MAIL_USERNAME` /
    `PRESSROOM_MAIL_PASSWORD` — your SMTP relay, for password-reset and
    notification mail. Pressroom runs fine without these set; those two
    features just won't send anything. `PRESSROOM_MAIL_SECURITY` defaults to
    `starttls` (required, not just offered, once username/password are set),
    use `ssl` for a port-465 relay or `none` only for a local relay with no
    TLS.
  - `PRESSROOM_NEWSLETTER_LISTMONK_BASEURL` and the
    `PRESSROOM_ANALYTICS_UMAMI_*` settings — where the app reaches listmonk
    and Umami, which run in the back-office suite. A blank listmonk URL makes
    `/newsletter/subscribe` return 503; a blank Umami API URL turns analytics
    off. See [The back-office suite](#the-back-office-suite).
- **Postgres credentials, backup schedule and analytics settings** —
  `POSTGRES_DB`/`POSTGRES_USER`/`POSTGRES_PASSWORD` (shared by
  `postgres`, `provision`, `admin` and `backup` — generate a real
  password with `openssl rand -base64 33 | tr '+/' '-_'`: 44 characters, no
  padding, only URL-safe ones),
  `BACKUP_HOUR`/`BACKUP_RETENTION_DAYS`
  (defaults `3`, `14` are reasonable starting points), `BACKUP_HOST_DIR`
  (required: the backup folder, on a disk other than Docker's, which you
  create first; see [Backup and restore](#backup-and-restore)), `JAVA_OPTS` (optional
  extra JVM flags, e.g. `-Xmx1g`), and `ANALYTICS_UPSTREAM` /
  `UMAMI_SCRIPT_NAME`, which Caddy uses for the tracker (see
  [Analytics](#analytics)).

## DNS

Point your domain's A (and AAAA, if you have an IPv6 address) record at the
host's public IP **before** starting the stack. Caddy requests a Let's
Encrypt certificate on first request to the domain and needs port 80
reachable from the public internet to complete the ACME HTTP-01 challenge;
if DNS isn't live yet, certificate issuance fails and Caddy retries with
backoff until it is.

Umami and listmonk are not served by this stack, so they need no names here.
The owner reaches them at the suite's own hostnames (`umami.wikantik.com`,
`listmonk.wikantik.com`), routed by the Cloudflare tunnel straight to the
suite's host (see [The back-office suite](#the-back-office-suite)).

If you don't have a domain (LAN deployment, quick local test of the
production stack), set `SITE_DOMAIN=:80` in `.env` instead — Caddy then
serves plain HTTP on port 80 only and never attempts ACME/TLS (a bare port
with no hostname isn't a certificate-able name, so automatic HTTPS simply
doesn't activate for it). See `deploy/caddy/Caddyfile` for the exact logic.
`SITE_HTTP_PORT` in `.env` moves the host side of that port (for example to
8080); Caddy itself still listens on 80 inside its container.

### Behind a tunnel or a proxy on another host

Some hosts never face the internet. A connector on another machine (the
Cloudflare Tunnel daemon `cloudflared`, or a reverse proxy) receives public
traffic, holds the public certificate, and forwards plain HTTP to this host
over the LAN. For that layout:

1. **In `.env`**, keep Caddy on plain HTTP, name the connector's machine as
   the proxy whose forwarded headers Caddy keeps and, if 80 and 443 belong to
   something else on this host, move the published ports:

   ```bash
   SITE_DOMAIN=:80
   TRUSTED_PROXIES=192.168.1.50   # the connector's address; separate several with spaces
   SITE_HTTP_PORT=8080     # host side only; Caddy still listens on 80 in the container
   SITE_HTTPS_PORT=8443    # unused in this layout, but published; moved off 443
   ```

   Don't set `SITE_DOMAIN` to the public hostname. Caddy would then redirect
   port 80 to HTTPS, and a connector that forwards to port 80 gets that
   redirect back for every request, which loops. (`http://blog.example.com`
   also works, if you want Caddy to answer only that name.)
2. **Apply it** with `./deploy.sh`, or `docker compose up -d`.
   The app takes its whole configuration from `.env`, so any `.env` change
   recreates the app as well as Caddy: expect a short restart.
3. **Point the connector** at `http://<this host>:<SITE_HTTP_PORT>`, for
   example `http://<host>.lan:8080`, and let it pass the request's `Host`
   header through unchanged. `cloudflared` does by default.
4. **Set the site's address.** In Server admin → Configuration, set **Absolute URL
   of the site (if required)** to the public `https://` address. Feed ids, the
   sitemap and password-reset links are built from it. A value saved there
   wins over `PRESSROOM_SITE_ABSOLUTEURL`.

**Why `TRUSTED_PROXIES`.** Caddy discards `X-Forwarded-For` and
`X-Forwarded-Proto` from any peer it doesn't trust, writing the peer's own
address and `http` in their place. With it unset behind a connector, the
app's per-client throttles (password reset, contact form, newsletter sign-up)
count every reader as the connector, and the app takes every request for
plain HTTP, so redirects it builds point at `http://`. With the connector
named, Caddy keeps both headers and appends the connector's address; the app
reads `X-Forwarded-For` right to left and stops at the first address that
isn't private, which is the reader's. Name that one machine, never a private
range: where Docker's userland proxy carries a connection, an internet client
arrives from a private address and could then write its own
`X-Forwarded-For`. A malformed value stops Caddy, and the site with it.
The setting needs the caddy image from 0.1.12 on;
older images ignore it. Umami on the back-office suite reads `X-Forwarded-For`
(its `CLIENT_IP_HEADER`), so the same setting decides whether it records the
reader or the connector.

### Large uploads

**The Cloudflare tunnel refuses a request body over 100 MB** (Cloudflare's
limit on its free and pro plans; check the current plan terms). That is why
the per-file limit for video and audio, **`uploads.av.maxsize`, defaults to
90 MB**: a file under it, plus the form around it, passes through the tunnel.
Images, documents and captions keep their own limit, `uploads.file.maxsize`
(25 MB), and every file counts toward the blog's quota,
`uploads.dir.maxsize` (3 GB by default).

To take larger files:

1. **Raise `uploads.av.maxsize`** in Server admin → Configuration (Uploads), or with
   `PATCH /api/v1/admin/config` or the MCP `config` tool. The server's own
   multipart limit, about 953 MB (1,000,000,000 bytes), is the ceiling: a
   larger value is refused when you save it, and the limit the upload screen
   shows never exceeds it. Raise the blog quota with it if needed.
2. **Upload from the local network**, where no tunnel stands in the way: open
   the admin at `http://<this host>:<SITE_HTTP_PORT>/pressroom-ui/app/` (for
   example `http://<host>.lan:8080/pressroom-ui/app/`) and sign in there
   with your author password, or send the file with an API token:

   ```bash
   curl -H "Authorization: Bearer $TOKEN" -F "file=@clip.mp4;type=video/mp4" \
        http://<this host>:<SITE_HTTP_PORT>/api/v1/weblogs/<handle>/media
   ```

   This works in the tunnel layout above, where Caddy answers any host name
   on `SITE_HTTP_PORT` (`SITE_DOMAIN=:80`). Signing in, the admin screens and
   their CSRF token, and an upload all stay on the address you used (the
   browser suite checks this from a second address of the same server,
   `VideoAudioIT`). What does not follow you there: every **link the site
   generates** (permalinks, the media URL an upload answers with, the "view"
   links, feeds) is built from the Absolute URL setting, so it points at the
   public address; **reader sign-in** ("Continue with ..." and any OIDC
   provider) returns to the public address too, so on the local address
   sign in with the author password. Your session on one address is not a
   session on the other.

On a host that faces the internet itself (Caddy holding the public name and
its certificate, no tunnel), there is no 100 MB limit in front of the app;
`uploads.av.maxsize` and the multipart ceiling are the only limits.

**Serve short clips yourself, embed long ones.** Every view of a first-party
video is a download from this server through the tunnel. Cloudflare's terms
have at times restricted serving video through its network on plans without
a video product; re-check the current terms before serving much video. For
anything long or popular, upload it to YouTube or Vimeo and use
`[video url=".."]`, which loads nothing from the provider until a reader
clicks.

## First run

With `.env` filled in, first create the backup folder `BACKUP_HOST_DIR` names.
Nothing creates it for you, and `deploy.sh` refuses to start while it is missing
(see [Backup and restore](#backup-and-restore)):

```bash
sudo install -d -m 0700 /data/backups/pressroom   # the value of BACKUP_HOST_DIR, on a disk other than Docker's
```

Then deploy with the script, from the directory holding the three files:

```bash
./deploy.sh
```

There is no separate migration step and no ordering to get right: compose
runs the one-shot `provision` service first (applies the migration chain
via `migrate.sh`, grants `grafana_ro` — see `deploy/provision.sh`), and
`app` declares `depends_on: { provision: { condition: service_completed_successfully } }`,
so it does not start until provisioning has exited successfully. `deploy.sh`
(see [Upgrades](#upgrades)) wraps this same `up -d` with a health-check wait
and is the command to use for a first run as well as an upgrade; a plain
`docker compose up -d` starts the same stack, without the checks. Umami and listmonk are not part of this stack; see [The
back-office suite](#the-back-office-suite).

When it finishes, browse to `https://<your-domain>/` (or `http://<host>/` in
`:80` mode). A fresh install has no accounts and no registration page, so
the first administrator is made from the host, in this order:

1. **Create the admin.** `./deploy.sh` ends by checking for one and, if there
   is none, prints this command:

   ```bash
   docker compose run --rm admin create --username NAME --email ADDRESS
   ```

   It prompts for the password twice. For a script, pipe one line in and use
   `-T`: `docker compose run --rm -T admin create
   --username NAME --email ADDRESS --password-stdin`. The username is ASCII
   letters and digits only; the email (at most 255 characters) must be a real address you read, because
   password-reset links are sent there; the password is at least 8
   characters. The `admin` service is in the `tools` profile, so `up -d`
   never starts it. Being able to run it at all means controlling this host
   and its `.env`, which is the trust it relies on.
2. **Log in** at `/pressroom-ui/login.rol`, then in Server admin → Configuration set
   **Absolute URL of the site (if required)** (`PRESSROOM_SITE_ABSOLUTEURL`) and
   **Site administrator's email address** (`site.adminemail`). That address is the From address of every mail Pressroom sends, and
   password-reset mail cannot go out without it.
3. **Set up mail**, next section: [Mail and account recovery](#mail-and-account-recovery).
4. **Check it.** `docker compose run --rm admin status`
   lists the enabled admin accounts (people only; an agent never signs in) (and exits 3 with the create command if
   there are none).

Then create a weblog.

### Mail and account recovery

Pressroom sends password-reset and notification mail through an SMTP relay.
Worked example with Brevo, in `.env`:

```bash
PRESSROOM_MAIL_CONFIGURATIONTYPE=properties
PRESSROOM_MAIL_HOSTNAME=smtp-relay.brevo.com
PRESSROOM_MAIL_PORT=587
PRESSROOM_MAIL_USERNAME=<Brevo SMTP login>
PRESSROOM_MAIL_PASSWORD=<Brevo SMTP key>
```

`mail.security` defaults to `starttls`, which is what port 587 wants (`ssl`
for a port-465 relay, `none` only for a local relay). The From address is the
Site administrator's email address, so it must be a sender or domain you have verified in Brevo
or the relay will refuse the mail.

Reset mail needs **both** halves: the SMTP settings above **and** the site
admin email (`site.adminemail`, labelled **Site administrator's email address**
in Server admin → Configuration). Until both are set, the forgot-password page says
the server has no outgoing mail configured (or no site email address set). The reset link
is built from **Absolute URL of the site (if required)** (`PRESSROOM_SITE_ABSOLUTEURL`), lasts 1 hour, works
once, and goes to the email address on the account.

**Applying changes.** A change to `.env` needs
`docker compose up -d --force-recreate app`
(a plain `restart` does not re-read `.env`). Pressroom caches runtime settings
and loaded accounts, so a setting or account changed directly in the database
needs `docker compose restart app`.

**Recovering a lost password**, in order:

1. "Forgot your password?" on the login page. Enter the username or the email
   address.
2. Last resort, when mail is broken, from the host:

   ```bash
   docker compose run --rm admin reset-password --username NAME
   docker compose restart app
   ```

   The restart is required: the running app keeps the accounts it has loaded,
   so it still holds the old password until it restarts.

### The context path

Pressroom serves from the **root**: a weblog is at `https://<domain>/<handle>/`,
not `https://<domain>/pressroom/<handle>/`. That is the shipped default
(`server.servlet.context-path=/`), and it is deliberate — the segment would
otherwise end up in every canonical url, `og:url`, sitemap `<loc>`, feed id and
inbound link, where removing it later costs a redirect map rather than a config
edit.

To deploy under a prefix instead — sharing a hostname with another app, or
matching an existing installation's urls — set it in `.env`:

```bash
SERVER_SERVLET_CONTEXT_PATH=/blog
```

`env_file` passes the whole `.env` into the app container and Spring Boot's
relaxed binding maps that variable onto `server.servlet.context-path`, so no
image change is involved. Nothing else needs adjusting: Caddy already proxies
`/*` wholesale, and the app builds every url it emits — links, redirects,
canonicals — from the context path the request actually arrived on.

**Upgrading a site that was already crawled at `/roller`** (Roller ≤ 0.1.3 <!-- rebrand:keep -->
defaulted there): either keep the old urls with the variable above, or move to
the root and add a permanent redirect ahead of the `reverse_proxy` in the
Caddyfile, so existing inbound links and the search index survive the move:

```caddyfile
# Inside the {$SITE_DOMAIN} block, BEFORE `handle { reverse_proxy app:8080 }`.
# The bare prefix needs its own line: the capture group in the regexp below
# would be empty for it, and an empty redirect target is not a url.
redir /roller / permanent # rebrand:keep
@rollerlegacy path_regexp rollerlegacy ^/roller(/.+)$ # rebrand:keep
redir @rollerlegacy {re.rollerlegacy.1} permanent # rebrand:keep
```

### Custom domains (virtual hosting)

A weblog can serve from its own domain — `blog.example.org` instead of
`https://<SITE_DOMAIN>/<handle>/` — with no per-blog deploy step. This works
by putting a **wildcard** certificate on the proxy for a whole DNS zone, so
adding another weblog's custom domain later needs only a DNS record and a
blog Settings edit, not a new certificate or a Caddy change.

A wildcard can only be proven with the ACME **DNS-01** challenge (unlike
`SITE_DOMAIN` above, which uses ordinary HTTP-01) — `*.example.org` has no
single URL an HTTP challenge could be served from. That's why
`deploy/caddy/Dockerfile` builds Caddy with `xcaddy` and the
`github.com/caddy-dns/cloudflare` module baked in, rather than shipping stock
`caddy:*`: DNS-01 needs a provider-specific module compiled into the binary,
and `ProductionComposeTest` fails the build if that stops being true.

Five steps, in order:

0. **Set `site.absoluteurl`** (`PRESSROOM_SITE_ABSOLUTEURL` in `.env`, or
   Server admin → Configuration → "Absolute URL of the site"; a value saved on that page
   wins over the variable) to the site's own address, e.g.
   `https://blog.example.com`. This becomes required the moment ANY weblog
   has a custom domain — with it blank, `InitFilter` latches the absolute
   context URL from whichever request happens to arrive first after boot,
   and if that is a custom domain, every weblog WITHOUT one inherits that
   domain's hostname in its own canonical url, `og:url`, feed id, sitemap,
   `robots.txt` and password-reset links. It is also what lets
   `ControlPlaneHostFilter` send `/pressroom-ui/**` and `/api/**` requests that
   arrive on a custom domain back to the site host, rather than serving the
   admin UI/API on the weblog's own domain; startup logs a warning if it
   finds a weblog with a domain and this still unset.
1. **Tell the app which domains are covered**, so a mistyped custom domain is
   caught on the blog's Settings instead of surfacing later as a browser TLS
   error. `vhost.cert.zones` is a startup property (`pressroom.properties`), not
   a runtime one — it isn't on Admin Settings and a change needs a restart —
   so set it via the environment override in `.env`:
   ```bash
   PRESSROOM_VHOST_CERT_ZONES=example.org
   ```
   (comma-separated apex names, e.g. `example.org` for a `*.example.org`
   cert). This is advisory only: nothing refuses to save a domain outside
   these zones, it only warns.
2. **Point the proxy at the same zone**, in `.env`:
   ```bash
   VHOST_ZONE=example.org
   VHOST_DNS_API_TOKEN=<a Cloudflare API token scoped to Zone:DNS:Edit on example.org>
   ```
   See `deploy/.env.example` for how to scope the token narrowly. Restart
   Caddy (`docker compose up -d caddy`) after
   changing either value — Caddy reads them once, at startup.
3. **Add a wildcard DNS record** at your registrar/DNS provider:
   `*.example.org` → the host's public IP (A/AAAA, same as `SITE_DOMAIN`'s
   own record). Caddy requests the certificate the first time it needs it and
   retries with backoff if the record isn't live yet, the same as any other
   domain in this stack.
4. **Set the domain on the weblog**: the blog's Settings → Custom domain
   (`blog.example.org`) → Save. The weblog is then reachable at that host
   immediately — `VirtualHostRegistry` resolves the `Host` header to a weblog
   on every request, so there is nothing else to deploy.

**The `www` twin.** A weblog answers on exactly one hostname. Route the other
spelling (`example.org` for a weblog at `www.example.org`, or the reverse) to
the same origin and Pressroom answers it with a 301 to the weblog's domain,
path and query kept. Any other hostname that matches no weblog gets the main
site, so route only a weblog's domain and its twin.

**Both `VHOST_ZONE` and `VHOST_DNS_API_TOKEN` are optional.** Left unset,
`docker-compose.prod.yml` substitutes safe placeholders (an unresolvable
`.invalid` zone and a token-shaped-but-fake string) so the wildcard site
block still parses and Caddy still starts — `SITE_DOMAIN` and everything else
keep working exactly as before. Only `SITE_DOMAIN`'s own certificate is real
in that configuration; the placeholder wildcard simply fails to obtain a
certificate in the background, forever, which is harmless.

**Not verified by this repo's automated tests**: actually obtaining a
certificate needs a real DNS zone and real provider credentials, neither of
which exist in CI or in a local checkout. `docker build -f deploy/caddy/Dockerfile .`
(from the repo root) proves the `xcaddy` stage actually compiles with the DNS
module linked in — that's what `ProductionComposeTest` pins — but the DNS-01
handshake against a real Cloudflare zone can only be proven on a real deploy
host. After step 3 above, confirm it actually worked with:
```bash
docker compose logs caddy | grep -i "vhost\|certificate obtained\|<your-domain>"
curl -vI https://blog.example.org/ 2>&1 | grep -i "SSL certificate\|subject"
```

## TLS

Handled entirely by Caddy (`deploy/caddy/Caddyfile`, baked into the
`ghcr.io/jakefearsd/pressroom-caddy` image) — there is nothing to configure
beyond setting `SITE_DOMAIN` to a real domain in `.env`. Caddy
obtains a Let's Encrypt certificate for that domain on first use, renews it
automatically well before expiry, and redirects HTTP to HTTPS. Certificate
state lives in the `caddy-data` named volume, so it survives
`docker compose down` (but not `down -v`).

The app honors `X-Forwarded-Proto`/`X-Forwarded-For` from the reverse proxy
(`server.forward-headers-strategy=native` in `application.properties`:
Tomcat's RemoteIpValve, which trusts only internal-proxy hops, reads
`X-Forwarded-For` from the right, and never takes the host or the client
address from an RFC 7239 `Forwarded` header, which Caddy also strips), so
absolute URLs the app generates — redirects, sitemap entries — use `https://`
even though Caddy talks plain HTTP to the container. Caddy
sets these headers automatically for proxied requests; there is nothing to
configure, and existing deployments pick this up on their next image update
with no action needed.

That header-forwarding filter only affects `getScheme()`/`isSecure()`/
`getRequestURL()` — it does **not** change what `HttpServletRequest
.getRemoteAddr()` reports. Without a second piece of configuration, every
request the app tier sees, from any reader anywhere on the internet, would
report Caddy's own container IP as its remote address, because Caddy — not
the reader — is the TCP peer. That collapses every per-client throttle
(contact form, newsletter subscribe, password-reset) onto one shared key,
so `server.tomcat.remoteip.remote-ip-header=x-forwarded-for` and
`server.tomcat.remoteip.protocol-header=x-forwarded-proto` (also in
`application.properties`) install Tomcat's `RemoteIpValve`, which rewrites
`getRemoteAddr()`/`getScheme()` from those headers before the request ever
reaches the app. Caddy is this stack's only ingress, and the valve only
trusts `X-Forwarded-For` from its default internal-proxies address ranges
(private/loopback), so an external client cannot spoof its way past a
throttle by forging the header itself — Caddy's own hop is the only one the
valve believes. The security-relevant case is the password-reset throttle,
which suppresses a flood of reset requests per source address; without the
valve it would suppress (or fail to suppress) based on Caddy's address
instead of the reader's.

## Health monitoring

The app's health endpoint (`/actuator/health`, Spring Boot Actuator) lives
on a separate **management port, 8090**, which — per the runtime contract —
is **never published to the host**. `docker-compose.prod.yml` doesn't map
it, and it shouldn't be added to an override file for a production
deployment either: it's meant to be reached only from inside the Docker
network (the `app` service's own healthcheck) or via `docker exec`, never
from the internet.

To check health from the host:

```bash
# Compose's own view (uses the same internal healthcheck):
docker compose ps

# Or query the endpoint directly via exec:
docker compose exec app \
    curl -sf http://localhost:8090/actuator/health

# Or inspect Docker's healthcheck state/history directly:
docker inspect --format '{{json .State.Health}}' \
    $(docker compose ps -q app) | python3 -m json.tool
```

`docker compose ps` reporting `app` as `healthy` is normally enough for
day-to-day monitoring; wire up an external uptime check against the public
`https://<domain>/pressroom-ui/login.rol` URL (200 OK) for outside-in
monitoring, since that's the only thing actually exposed to the internet.

The same port serves Prometheus metrics at `/actuator/prometheus`. A scraper
reads them from the `app` container's own address on the Docker network, so
this needs no published port either:

```bash
docker compose exec app curl -sf http://localhost:8090/actuator/prometheus | grep '^pressroom_'
```

Logs:

```bash
docker compose logs -f app
docker compose logs -f caddy
docker compose logs -f postgres
docker compose logs -f backup
```

Every Pressroom logger writes to the app container's standard output, which is
what `logs app` shows (sign-in, comment and admin-audit lines included). The
same lines also go to `/app/logs/pressroom.log` inside the container. Every
service's container log is rotated by Docker: `docker-compose.prod.yml` caps
each at five 10 MB files (the `x-logging` block), so the oldest lines drop
off a busy log. Both logs belong to the container, so a deploy, which
recreates it, starts both afresh. Save what you need first:

```bash
docker compose logs --no-color app > app-$(date +%F-%H%M).log
```

Caddy writes an **access log** for the blog sites: one JSON line per request on
its standard output (its own runtime log stays on standard error), each with
`"logger":"http.log.access.blog"`. `request.client_ip` is the reader, so behind a
tunnel it is only right when `TRUSTED_PROXIES` names the tunnel's machine
(see "Behind a tunnel or a proxy on another host"). A log collector reading
the container's output, jakemon's agent for example, picks the lines out by that logger:

```bash
docker compose logs --no-color caddy | grep '"http.log.access.blog"' | tail -5
```

Secrets are kept out: Caddy redacts `Cookie` and `Authorization` itself, and the
Caddyfile's `(redacted)` filter replaces the password-reset `token` and the
sign-in callback's `code` and `state`, in the URL and in the `Referer`. The
blog's error lines (`http.log.error.blog`, a failed request such as a 502 during
a restart) pass through the same filter. A new secret query parameter belongs in that filter
(`ProductionComposeTest` pins it).

## The back-office suite

Umami (analytics) and listmonk (newsletter) are not part of Pressroom's
stack. Since 2026-11-24 they run in the back-office suite (repo
`jakefearsd/backoffice`, wiki page `SimpleAgilityBackOfficeSuite`, decision
SA-15), on a host of its own: Umami on port 8085 and listmonk on
8086, each with its own database, with the suite's own nightly backup and Umami
retention, and with its own provisioning of Pressroom's Umami account and the
Grafana read-only role and views. Pressroom is only a client of their APIs.
The owner reaches the dashboards at `umami.wikantik.com` and
`listmonk.wikantik.com`, routed by the Cloudflare tunnel straight to the suite
host, not through Pressroom.

`COMPOSE_FILE` in `.env` is unset, or just `docker-compose.prod.yml`. Every
command in this runbook is a plain `docker compose ...`, with no `-f`.

Pressroom reaches the suite only through addresses in `.env`, all on the
suite's **LAN** address (use the IP, not a `.lan` name, and not the public
hostname: through the edge, Umami records the edge's address for every
reader):

| Setting | Example | Used by |
|---|---|---|
| `PRESSROOM_ANALYTICS_UMAMI_APIURL` | `http://192.168.1.30:8085` | the app, for Umami's API. Blank turns analytics off |
| `PRESSROOM_ANALYTICS_UMAMI_USERNAME` | `pressroom` (the default) | the app's Umami account |
| `PRESSROOM_ANALYTICS_UMAMI_PASSWORD` | the suite's password for that account, from `secrets/umami-accounts` on the suite host | the app's Umami account |
| `PRESSROOM_ANALYTICS_UMAMI_DASHBOARDURL` | `https://umami.wikantik.com` | the "Open in Umami" link; Pressroom never calls it |
| `PRESSROOM_NEWSLETTER_LISTMONK_BASEURL` | `http://192.168.1.30:8086` | the app, for subscribe and send |
| `ANALYTICS_UPSTREAM` | `192.168.1.30:8085` (host:port) | Caddy: the tracker paths |
| `UMAMI_SCRIPT_NAME` | must match the suite's tracker name | Caddy, and the app's tag |

Nothing in `docker-compose.prod.yml` waits for, networks with, or holds the
credentials of a suite service, so Pressroom starts and serves whether or not
the suite is up. Backups, Umami's retention and restores of the suite's
databases are the suite's business; see its README.

**A host that still ran the old `docker-compose.backoffice.yml` add-on** (0.16.6
or earlier) cuts over to a suite before it upgrades: see the note at the top
of [Upgrades](#upgrades).

## Analytics

[Umami](https://umami.is) is self-hosted page analytics that sets no cookie
and writes nothing to the reader's device. Analytics is automatic. There is
nothing to switch on per blog and no website to create in Umami: Pressroom
registers every blog itself, in the background, through Umami's API.

What an operator does: set the Umami keys and `ANALYTICS_UPSTREAM` in `.env`
(see [The back-office suite](#the-back-office-suite)) and deploy. Umami's own
dashboard is the suite's, at its own hostname; Pressroom's Traffic pages need
nothing more.

### How it works

- **Registration.** Every weblog, inactive ones and the site space included,
  is registered with Umami through its HTTP API, as a dedicated non-admin
  account named `pressroom`, which the suite provisions. The blog's website ID
  in Umami is its weblog ID. Startup registers every blog; afterwards a blog
  save syncs only when the blog is unregistered or its name or domain changed.
  Deleting a blog never touches Umami. Each change of registration state
  advances the blog's last-modified time, so cached pages re-render with the
  tracker tag. Do not move a Pressroom-registered website to another user or a
  team in Umami's dashboard: Pressroom's reads of it then answer 401, so it
  treats the website as missing and cannot re-create it, and the blog loses
  its tracker until the website is handed back to the `pressroom` account.
- **Reading traffic.** Every 15 minutes (`tasks.AnalyticsSyncTask.interval`)
  Pressroom batch-reads Umami into its own tables, for 24 hours, 7, 30 and 90
  days and the front-page discovery window. Day boundaries follow the site
  space's time zone. A failed read keeps the previous snapshot and marks it
  stale.
- **Where the numbers show.** The blog's Traffic; Server admin → Traffic; a Views (30d)
  column on the entries list; and Maintenance, Analytics (with **Sync now**).
  They all read the local copy; no page request ever calls Umami, so a slow
  or stopped Umami costs nothing but fresh numbers. The front page's
  popularity ranking reads the same copy (see [Front page
  popularity](#front-page-popularity)).
- **The tracker.** Registered blogs carry the tag automatically, served from
  the blog's own origin (next section).
- **Retention** of Umami's data is the suite's setting, not Pressroom's.

### Why the tracker is served from your blog's own domain

Every bundled theme sends a Content-Security-Policy of `default-src 'none'`
with `script-src 'self'` and `connect-src 'self'`. A tracker loaded from
another hostname is therefore blocked by the reader's browser, and its beacon
never sends: you would see an empty dashboard and no error anywhere.

So Caddy serves the two pieces the policy governs from the origin of every
blog site and custom-domain site, and nothing else:

| URL | What it is |
| --- | --- |
| `https://<your blog>/analytics/<UMAMI_SCRIPT_NAME>` (`script.js` by default) | the tracker |
| `POST https://<your blog>/analytics/api/send` | where it reports |

Caddy proxies both to `ANALYTICS_UPSTREAM`, stripping the `/analytics`
prefix, and forwards `X-Forwarded-For` with the reader first, which Umami on
the suite reads (its `CLIENT_IP_HEADER`). Behind a tunnel that is the reader
only when `TRUSTED_PROXIES` names the connector (see [Behind a tunnel or a
proxy on another host](#behind-a-tunnel-or-a-proxy-on-another-host)).
`ANALYTICS_UPSTREAM` is the suite's LAN address, `192.168.1.30:8085` for
example. Unset, it defaults to an unresolvable placeholder: Caddy still
starts and only the tracker fails (502).

Every other path under `/analytics/` answers 404 from Caddy, so Umami's login
page and API are not public here. The tag Pressroom emits is
`<script defer src="/analytics/script.js" data-website-id="…" data-host-url="…"
data-domains="<the blog's real hostname>" data-performance="true">`; it is
built from the registered ID and two startup properties
(`analytics.umami.basePath`, default `/analytics`, and
`analytics.umami.scriptName`, default `script.js`), never from anything an
author types. `UMAMI_SCRIPT_NAME` must match the suite's tracker name. If the
suite uses something other than `script.js` (the cheapest defence against
content blockers that match the default path), also set
`PRESSROOM_ANALYTICS_UMAMI_SCRIPTNAME` to the same value in `.env`, or the tag
points at a script Caddy never serves. Session replay and heatmaps are off;
the Caddyfile has commented-out lines for them.

### Switching analytics off

Set `PRESSROOM_ANALYTICS_UMAMI_APIURL` to a **blank** value in `.env`: no
tracker on any blog, no calls to Umami, and the Traffic pages say analytics
is not configured.

### Checking that it works

Open Server admin → Maintenance and read the Analytics block: it shows
how many blogs are registered: one more than the number of blogs, because the
site pages count as one (a host with six blogs shows 7 of 7), when the last read ran
and whether it failed. **Sync now** runs a registration and read at once.
View a blog page's source: a registered blog carries the `/analytics/script.js`
tag. A blog that is not registered yet carries none, so a freshly created blog
may show the tag only after the next sync.

### If Umami loses its websites

Restoring Umami's database from an older backup, losing its volume, or
pointing Pressroom at a fresh Umami leaves blogs registered in Pressroom whose
websites Umami no longer has. Pressroom heals this itself: Umami answers a
read of a website it does not have with HTTP 401, even after Pressroom logs in
afresh, and Pressroom takes that as "the website is missing". It clears that
blog's registration (Maintenance lists the blog with "the website was missing
from Umami; it is registered again on the next sync", and its Traffic page
keeps the last numbers, marked stale), and the next sync registers the
website again under the same ID and reads it. So the recovery is: wait for
the next scheduled sync (15 minutes), or press **Sync now** once the first
sync has reported the blogs missing. Nothing needs SQL. Traffic recorded while
the website was missing is lost: Umami drops beacons for a website it does not
have.

This assumes Pressroom's own Umami account survived. If Umami's database was
replaced wholesale, that account is gone too, and every read fails with
"Umami login failed" instead (no blog is cleared, since that is not a missing
website): run the suite's provisioning, which creates the account again, and
the next sync then re-registers each blog as above.

Configuration keys, for reference: `analytics.umami.apiUrl`, `.username`,
`.password` and `.dashboardUrl`, each overridable as
`PRESSROOM_ANALYTICS_UMAMI_<KEY>` in the environment; the developer notes are
in `docs/dev/audience-and-analytics.md` and `docs/dev/umami-api.md`.

### Front page popularity

The front page (`/`) and the "more from the site" block on every blog mix
popular posts with random ones. Popularity comes from the same local copy of
Umami's numbers that the Traffic pages read (the discovery window), so it
needs no setting of its own. With analytics off, or before the first read,
nothing is scored and the front page is built from the newest and random
posts, with no error. To verify, open Server admin → Maintenance and
read "Front page discovery": it shows whether scores are being read, when the
last refresh ran and whether it failed. "Refresh now" rebuilds at once;
otherwise it rebuilds hourly (Server admin → Configuration, "Front page discovery", also
sets the window, the share of random slots and the refresh interval).

Each blog is its own Umami website, so traffic is credited to the right blog.

### The Grafana contract

Pressroom and Umami both expose their data to Grafana as small, versioned SQL
**views** — never raw tables, and Grafana is never granted anything beyond
`SELECT` on those views.

**Two databases, two view halves, and why.** `pressroom` lives on
Pressroom's server (`postgres`) and Umami's database on the suite's own
server; no query spans two databases, let alone two servers, so the contract
is split down that seam — each half lives with the data it reads:

| View | Lives in | Ships via | What it holds |
| --- | --- | --- | --- |
| `analytics_events` | `pressroom` | `bin/db/migrations/V017__analytics_contract.sql` (the migration chain) | First-party outcomes from `pressroom_event` — form submissions, newsletter subscriptions, entry publishes — grouped by weblog handle, event type, day |
| `analytics_weblog_sites` | `pressroom` | same migration | The join key: which Umami website UUID belongs to which weblog handle |
| `analytics_traffic` | Umami's database, on the suite | the suite's provisioning (its `sql/` directory) | Umami's raw `website_event` rolled up to sessions/views by website, path and day |

Grafana joins the two halves itself: two PostgreSQL datasources (one per
database, both authenticating as `grafana_ro`), with `analytics_traffic.website_id`
joined to `analytics_weblog_sites.website_id` using a panel-level join
transformation (Grafana's "Outer join" / "Join by field" transform) —
Postgres cannot do this join server-side because it spans two databases.

**`grafana_ro`: created `NOLOGIN`, enabled out of band.** `V017` creates the
role with `CREATE ROLE grafana_ro NOLOGIN` (guarded by a `DO $$ … EXCEPTION
WHEN duplicate_object …` block, since roles are cluster-global and the
migration chain re-applies on every deploy) and grants it `SELECT` on
exactly the contract views — never the underlying tables, never
`pressroom_user`'s privileges. A migration cannot carry a secret, so the role
ships with no password and cannot log in until you set one:

```bash
docker compose exec postgres \
    psql -U "${POSTGRES_USER:-pressroom}" -d "${POSTGRES_DB:-pressroom}" \
    -c "ALTER ROLE grafana_ro LOGIN PASSWORD 'choose-a-strong-password-here';"
```

That is Pressroom's server. The suite provisions the Umami side's
`grafana_ro` itself; see its README.

**Access is tunnel-only.** Postgres never gets a published host port in this
stack (see [Firewall](#firewall) — port 5432 is reachable only on the
stack's Docker networks). Point Grafana's datasource at an SSH tunnel or a
bastion into the host, never at a directly exposed port; do not add a host
port mapping for `postgres` to make this easier.

**Two labels on `analytics_events` are untrusted display text, not
metadata.** `page_slug` and `entry_anchor` on `FORM_SUBMITTED` rows are
copied from the contact form's reader-controlled `source` field — a visitor
chooses that text, not Pressroom. Treat them as display strings in any
dashboard, never as something safe to interpolate elsewhere. Separately,
`ENTRY_PUBLISHED` counts publish **events**, not distinct published entries:
unpublishing and republishing an entry records a second event, so a
"posts published" panel built naively from this view will over-count
republished entries.

## Newsletter

[listmonk](https://listmonk.app) is a self-hosted mailing list manager. It
owns the subscriber list, the double opt-in flow, the sending and the
unsubscribe links, and it runs in the back-office suite, not in this stack.
**Pressroom stores no subscriber data at all**, which is what keeps consent
and retention obligations out of the blog software. Pressroom is a client of
listmonk's API.

### Turning it on

1. Set `PRESSROOM_NEWSLETTER_LISTMONK_BASEURL` in `.env` to the suite's LAN
   address, for example `http://192.168.1.30:8086`. Not its public hostname:
   that is for a browser, not for Pressroom reaching the API. Blank (the
   `pressroom.properties` built-in default) is what makes
   `/newsletter/subscribe` return 503: the intended fallback where no listmonk
   exists, not a bug.
2. Run `./deploy.sh` (or `docker compose up -d`).
3. Sign in to listmonk's admin on the suite (`https://listmonk.wikantik.com/admin`
   for this install). Subscribers confirm and unsubscribe through links
   listmonk builds from its own root URL, which is the suite's setting.
4. **Set up SMTP** under *Settings -> SMTP*. Nothing sends until you do; those
   credentials live in listmonk's own database, not in Pressroom's `.env`.
5. Create a list, set it to **double opt-in**, and copy its UUID.

### Putting a subscribe form on a blog

Two ways, both feeding the same weblog field (the blog's Settings → Newsletter
list UUID) and the same client-side injection
(`#showAudienceAssets`/`data-list-uuid`):

- The `[subscribe]` shortcode, dropped into any entry or page body.
- The shared template library's macro, for a fixed spot in a theme (a
  sidebar, a footer):

  ```velocity
  #showSubscribeForm($model.weblog "Get new guides by email")
  ```

  It takes the weblog, not a raw UUID — the macro reads
  `$weblog.newsletterListUuid` itself and renders nothing at all when that
  field is blank, so a theme can call it unconditionally on every page.

The form posts to `/newsletter/subscribe` **on the blog's own domain**, which
is required, not decorative: every bundled theme sends `connect-src 'self'`,
so a form posting to listmonk's hostname would be blocked by the
reader's browser and nothing would happen. **Pressroom itself serves that
endpoint** — `NewsletterController` throttles it, checks the honeypot,
refuses to forward a list uuid this install never configured, records a
first-party `NEWSLETTER_SUBSCRIBED` event on success, and only then forwards
to listmonk over the LAN using `newsletter.listmonk.baseurl` from
above. This used to be a Caddy `rewrite` straight to listmonk's public API;
it is not anymore — `deploy/caddy/Caddyfile` now carries only a comment where
that rewrite used to be (`/newsletter/subscribe is served by the app itself
(throttle + events); do not re-add a rewrite here.`), because a path-specific
proxy rule in front of the app would silently skip both the throttle and the
event write with no error anywhere. The opt-in and unsubscribe pages still
stay on listmonk's own host on the suite — those are followed from an email client, where no
theme CSP applies, so routing them through the app buys nothing.

> **Deployments running an older Caddyfile:** the Caddyfile is baked into the
> `ghcr.io/jakefearsd/pressroom-caddy` image now, not read from a checkout, so
> picking up the current one means pulling a newer `IMAGE_VERSION` (see
> [Upgrades](#upgrades)) — bump it in `.env` and run `./deploy.sh`. Until you
> do, an old rewrite from before this design keeps forwarding subscribe
> requests straight to listmonk — Pressroom's own `/newsletter/subscribe` route
> is registered and correct underneath, but Caddy never lets a request reach
> it, so the throttle and the `pressroom_event` write are silently bypassed the
> whole time the stale image is running.

A subscriber who is already on the list gets the same "check your email"
message as a new one. That is deliberate: a different message would let anyone
use the form to test whether a given address is subscribed.

### Sending

There are three ways to mail a list: a one-off campaign written in listmonk's
own console; the entry editor's **"Send as newsletter"** button, which mails one
published post at once; and **"Email new posts automatically"** in a blog's
settings, which mails each new post about an hour after it is published. A post
is mailed once, whichever way it goes.

The last two need a *second* credential beside the public subscribe endpoint
above: a listmonk **API user** that may create and start campaigns, and nothing
else.

1. In the listmonk console, make a **user role** (*Users → User roles*) with
   the permissions `campaigns:manage` and `campaigns:send` only, and a **list
   role** (*Users → List roles*) with *get* and *manage* on just the lists
   Pressroom mails to. Not Super Admin: the token then opens subscribers and
   settings too.
2. *Users → + New*: type **API**, with those two roles. Copy the token at once;
   listmonk shows it exactly once.
3. Put both in Pressroom's `.env`, on the host:

   ```bash
   PRESSROOM_NEWSLETTER_LISTMONK_APIUSER=your-api-username
   PRESSROOM_NEWSLETTER_LISTMONK_APITOKEN=the-generated-token
   ```

4. Redeploy (`./deploy.sh`). Leaving either blank disables sending
   (`newsletter.notConfigured`); the public subscribe form keeps working, since
   `ListmonkClient` checks the two credential tiers independently.
5. In **Global Config → Newsletter emails**, fill in the postal address (it is
   printed under every email, as the law asks of such mail) and, if answers
   should reach you, the reply address.

A blog with a list can then turn on **Email new posts automatically**
(*Settings → Newsletter*). What to expect of it:

- Only posts published after it was turned on are mailed. One dated more than 24
  hours back counts as an import and is not.
- During the hour the post can be corrected, unpublished, or kept from being
  mailed ("Don't email this post" in the editor). What goes out is the post as it
  stands then. Posts from the scheduler and from agents are treated the same.
- A send that fails is tried again after 5 minutes, 15 minutes, 1, 3 and 6
  hours, then given up with an ERROR in the log. The editor says so, and the
  button still works.
- Once three of a blog's posts were mailed within 24 hours, the next is not
  mailed automatically, so that a runaway agent cannot flood subscribers.
- Only a signed-in person changes the setting; an API token cannot.
- Deleting an unsent Pressroom campaign in listmonk's console leaves its post
  unsendable: Pressroom only ever starts the campaign it made, so that nobody is
  mailed twice. To let it make a new one, set that entry's `campaign_id` in
  `pressroom_entry_mailing` to null.

## Reader sign-in (Google)

Readers can sign in with Google and get a `reader` account (no author
rights; they can comment). It is off until both credentials are set.
Developer notes: `docs/dev/sso.md`.

1. **Create the OAuth client.** In the wiki's Google Cloud project, add an
   OAuth client of type "Web application" named for the blog. Give it one
   authorized redirect URI, matched exactly:
   `https://blog.wikantik.com/pressroom-ui/sso/callback`. The URI must match
   character for character, scheme and host included, or Google refuses the
   sign-in.
2. **Update the consent screen**, which is shared by the project. Give it a
   suite-level app name, and make its privacy policy cover the blog. The
   blog stores readers' names and email addresses.
3. **Set the Absolute URL** in Server admin → Configuration to `https://blog.wikantik.com`.
   Setting `PRESSROOM_SITE_ABSOLUTEURL` in `.env` does the same; the Global
   Config value wins when both are set. The callback is built from this
   address, never from the visitor's host, and with none set sign-in answers
   "unavailable".
4. **Add the credentials** to `.env` on the deploy host as
   `PRESSROOM_SSO_OIDC_CLIENT_ID` and `PRESSROOM_SSO_OIDC_CLIENT_SECRET`, then run
   `./deploy.sh`. The compose file does not change. The client secret goes
   only into `.env`: never into Configuration, a commit, a chat or a ticket.
5. **Check it.** The login page shows "Continue with Google", and the app
   log has the self-check's success line ("OIDC discovery reachable"):

   ```bash
   docker compose logs app | grep "OIDC discovery"
   ```

   Then test the sign-in itself at the public URL,
   `https://blog.wikantik.com/pressroom-ui/login.rol`. A sign-in started on a
   LAN address (`http://<host>.lan:8080`) redirects there first, because
   Google returns the browser to the Absolute URL's host.

`PRESSROOM_SSO_OIDC_DISCOVERY_URI` and `PRESSROOM_SSO_PROVIDER_LABEL` are optional;
the defaults are Google's discovery document and the label "Google".

**Letting a reader write.** Server admin → Users, open the account (marked "Signs in
with Google"), tick "Can write", save. The reader must then **sign out and
sign in again**: their roles are read when they sign in, so until then the
menu still refuses them. They write in the admin UI only: with no password
they cannot mint an API token, so the `pressroom-api` CLI and the MCP endpoint
are not for them.

### Two-realm sign-in (Keycloak)

Two Keycloak realms can take part. `accounts` holds readers' accounts and can
replace Google as the public sign-in. `internal` holds the staff, and is the
only provider that vouches for an administrator. Administrators keep their
password in every step, so Keycloak being down never locks anybody out.

`<Keycloak>` below is Keycloak's public address. It, the realms and the script
that sets them up are described in the back-office suite's `docs/keycloak.md`.

Do the steps in this order, and check each before the next:

| Step | What changes |
|---|---|
| 1 | The release, with today's Google settings |
| 2 | The staff sign-in, through `internal` |
| 3 | Readers move from Google to `accounts` |

#### The settings

All go into `.env` on the deploy host. `./deploy.sh` applies them.

| Variable | Step 1 | Step 2 | Step 3 |
|---|---|---|---|
| `PRESSROOM_SSO_OIDC_CLIENT_ID` | Google's | unchanged | `pressroom` |
| `PRESSROOM_SSO_OIDC_CLIENT_SECRET` | Google's | unchanged | the secret of `pressroom` in `accounts` |
| `PRESSROOM_SSO_OIDC_DISCOVERY_URI` | blank (Google) | unchanged | `<Keycloak>/realms/accounts` |
| `PRESSROOM_SSO_PROVIDER_LABEL` | blank (`Google`) | unchanged | blank (`Google`) |
| `PRESSROOM_SSO_OIDC_IDP_HINT` | blank | blank | `google` |
| `PRESSROOM_SSO_INTERNAL_OIDC_CLIENT_ID` | blank | `pressroom` | unchanged |
| `PRESSROOM_SSO_INTERNAL_OIDC_CLIENT_SECRET` | blank | the secret of `pressroom` in `internal` | unchanged |
| `PRESSROOM_SSO_INTERNAL_OIDC_DISCOVERY_URI` | blank | `<Keycloak>/realms/internal` | unchanged |

The two Keycloak secrets are files on the Keycloak host, in the suite's directory:
`secrets/keycloak-client-pressroom-internal` for step 2 and
`secrets/keycloak-client-pressroom-accounts` for step 3.

The staff sign-in is off until all three of its values are set, and while the
public sign-in is off. It is also off, with an ERROR in the log, when its
discovery address is the public sign-in's or Google's.

#### What Keycloak needs

- **A fixed hostname** (`KEYCLOAK_HOSTNAME` in the suite). Pressroom compares
  issuers by their text. A Keycloak that answers under any name could pass the
  public realm off as the staff one.
- **A client `pressroom` in each realm**, with a secret, browser sign-in only and
  PKCE `S256` required:

  | | In `accounts` | In `internal` |
  |---|---|---|
  | Redirect address | `https://blog.wikantik.com/pressroom-ui/sso/callback` | `https://blog.wikantik.com/pressroom-ui/sso/internal/callback` |
  | After sign-out | `https://blog.wikantik.com/pressroom-ui/sso/signed-out` | the same |
  | Back-channel logout, session ID included | `https://blog.wikantik.com/pressroom-ui/sso/backchannel/public` | `https://blog.wikantik.com/pressroom-ui/sso/backchannel/staff` |

  Each address is matched exactly. No wildcard.
- **`google_sub` and `auth_time` in the ID token of both clients.** `google_sub` is
  Google's own ID for the person: by it Pressroom finds the account a reader
  already has, and an unlock needs it. Without `auth_time` nobody can connect a
  sign-in. The client scope `basic` writes it.
- **`google_sub` editable by administrators only**, in the user profile of both
  realms. Pressroom believes it, so a person who could write someone else's Google
  ID there would sign in to that person's account.
- **Keycloak reaches Pressroom's back-channel address** through its public name.
  From the Keycloak host:

  ```bash
  curl -s -o /dev/null -w '%{http_code}\n' -d logout_token=x https://blog.wikantik.com/pressroom-ui/sso/backchannel/staff
  ```

  Once the step is deployed, 400 is right: Pressroom answered and refused the
  junk. 404 means that the staff sign-in is off; 403 means that something in
  front refuses the call. Not yet tried through the tunnel.

The suite's `bin/keycloak-products.py` sets all of this up; `--check` says what
differs, who may edit `google_sub` included.

**Do not rebuild a realm lightly.** It gives everyone a new subject, by which
Pressroom knows them. Readers are found again by their Google ID. Whoever connected
that sign-in in Profile signs in with the password, disconnects it and connects it
again; until then an administrator cannot unlock.

#### Step 1: ship with today's Google settings

1. **Before deploying, look for an administrator without a password.** From this
   release on, a session signed in with Google has a reader's rights when the
   account is an administrator's, so such a person would be locked out:

   ```bash
   docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
   SELECT u.username FROM pressroom_user u JOIN userrole r ON r.username = u.username
   WHERE u.sso_subject IS NOT NULL AND r.rolename = 'admin';
   SQL
   ```

   It should return no rows. For each row, give that person a second account, with a
   password and the administrator role, and sign in with it once. Then take the
   administrator role from the account in the list. Such an account cannot be given a
   password.
2. Leave the four new variables blank, and deploy as usual ([Upgrades](#upgrades)).
   The migration `V070` runs by itself.
3. **Check:** the log has "OIDC discovery reachable" once. The login page shows
   "Continue with Google" and no "Staff sign-in". A reader from before the release
   signs in and finds their account, with the same name and comments.

**Going back, in step 1 only:** deploy the previous release. It ignores the new table,
and every reader keeps their Google identity in the columns that release reads.

**From step 2 on, go back by settings, not by release.** Undo step 3's settings first,
then step 2's, each as its own "Going back" says. Only then start an older release. An
older release knows nothing of `accounts` as a second name for the same person, nor of
what was connected. On it, anyone who connected a sign-in or merged a reader account
signs in with the password: Google would give them a new reader account.

#### Step 2: turn on the staff sign-in through `internal`

Before it, jakemon's alert `BackofficeKeycloakDown` becomes critical. From here on,
Keycloak being down closes the staff sign-in.

1. In the suite, keep the output of `keycloak-products.py --check` and back up
   Keycloak's database. Then run `keycloak-products.py`, and `--check` once more: it
   must end without a WRONG.
2. Give each administrator an account in `internal` with the email address of their
   Google account. **One Google account unlocks one Pressroom account.** A person with
   two administrator accounts connects one of them; the other goes on with its
   password, or needs a Google account and an `internal` account of its own.
3. **Replace Keycloak's temporary bootstrap administrator** with a permanent one
   that has two-factor. From this step on, whoever administers Keycloak can let
   themselves into the admin area. Run the script first, because it signs in as
   the temporary one.
4. Set the three `PRESSROOM_SSO_INTERNAL_OIDC_*` variables and run `./deploy.sh`.
5. **Check the start:** the log has "OIDC discovery reachable" twice, and the login
   page shows "Staff sign-in".
6. **Check that Keycloak reaches Pressroom**, with the `curl` line above, from the
   Keycloak host. Only 400 is right.
7. **Connect once with a real Google account.** Sign in with the password, open
   Profile, type the password again and connect the staff sign-in. Google asks which
   account to use. This is a trial as well as a step: everything else was rehearsed
   with a stand-in for Google. Step 2 is not done before it has worked.
8. **Check the unlock:** sign out. Sign in with the Google button and read a page.
   Open an admin page: it goes through the staff realm and comes back to that
   page.
9. **Check signing out:** sign out in Pressroom. "Staff sign-in" then goes to
   Google again. Then unlock once more, and sign out on the realm's own account
   page, `<Keycloak>/realms/internal/account/`. The next admin page asks for the
   unlock again, and the log says "Signed out at the staff realm".

From now on authors, too, see "Connect Google sign-in" in Profile. It connects the public
sign-in, which is still Google itself.

**If connecting ends in "failed"**, the log line on `pressroom.sso` names the
reason. "not a fresh sign-in" means that `auth_time` is missing or old. "no Google
id" means that `google_sub` is missing: sign in to that realm with Google once
more, which fills it in.

**Going back:** blank the three variables and run `./deploy.sh`. Administrators sign
in with their password. What was connected stays stored and works again when the
variables are back.

#### Step 3: move readers to `accounts`

**Only once the wiki is live on `accounts`, and signing out works in both
directions there**: signing out of the wiki ends the realm's session, and ending
the realm's session signs the person out of the wiki. Readers have one account
for both sites from here on.

**The `google_sub` mapper must be in `accounts` before the wiki goes live there**
(`keycloak-products.py`). Otherwise end all sessions of `accounts` before the switch.
The realm copies the Google ID only when a person comes from Google, and a session
opened before the mapper goes on without it for up to 30 days. Such a reader is not
signed in: the login page asks them to try again, and the next attempt goes to Google,
which fills it in.

1. Publish the privacy policy that describes the sign-in account
   (`docs/legal/blog-privacy-policy.md`) at the same time, not before. Set its
   "Effective" date to that day, and remove the comment at its top. Before publishing,
   check the `Set-Cookie` lines of a real sign-in at `<Keycloak>` (the browser's network
   view) against what it says of the sign-in server's cookies.
2. Copy `.env` first: going back needs Google's client ID and secret. Leave that
   client in the Google console.
3. Set the public variables as in the table and run `./deploy.sh`. Readers who were
   signed in sign in again.
4. **Check the account:** a reader from before the switch signs in, goes straight
   to Google, which asks which account to use, and finds the same name, comments and
   saves. A person new to the site
   gets one new account.
5. **Connect once with a real Google account here too**, from an author's Profile
   (an account with a password that is not an administrator). It is the same trial
   as in step 2, with the other realm's Google provider.
6. **Check signing out in both directions:** signing out of Pressroom makes the next
   sign-in go to Google again. Signing out at `<Keycloak>/realms/accounts/account/`
   ends the session in Pressroom.

An address that a person changes at Google does not reach Pressroom afterwards:
the realm keeps the one from their first sign-in. The account stays the same.

**Going back:** put Google's client ID and secret back, blank
`PRESSROOM_SSO_OIDC_DISCOVERY_URI` and `PRESSROOM_SSO_OIDC_IDP_HINT`, and run
`./deploy.sh`. Every reader is found by their Google ID, also one whose account was
made in the meantime. The staff sign-in is not affected. Restore the earlier
privacy policy.

#### When a person is stuck on a Keycloak page

Keycloak shows some refusals itself, and its page does not lead back. Nothing has
changed in Pressroom.

| Keycloak says | What to do |
|---|---|
| "User ... does not exist. Please contact your administrator." | That Google account is not in `internal`. Open Pressroom again and choose the right one, or add the person to the realm. |
| "You are already authenticated as different user", or "Unexpected error when authenticating with identity provider" | Another person's session is open in that realm in this browser. Sign out at `<Keycloak>/realms/<realm>/account/`, then start again from Pressroom. In `internal`, it also ends after 30 idle minutes. |

## Comments

Signed-in readers (see "Reader sign-in" above) can comment once an owner turns
comments on, per weblog.

- **Turn them on:** in the blog's Settings, "Allow comments". A single entry can be
  closed with "Comments closed" in its editor. Comments are not offered on
  custom-domain weblogs.
- **Mail:** held-comment notices go to each weblog admin only when mail is
  configured (see "Mail and account recovery") and "Email me when a comment
  needs approval" is ticked. Without mail, nothing is lost; check the Comments
  page.
- **Held comments:** a reader's first comment on a weblog waits for approval.
  It appears on the weblog's Comments page (also a count on Main menu) and
  through MCP (`comments list`, status `PENDING`).
- **Rate limit:** each account may post 5 comments or replies in 10 minutes
  and 30 a day; the next is refused. To change it, set in `.env` (read at
  startup, so restart the app):
  `PRESSROOM_COMMENTS_THROTTLE_WINDOW_LIMIT` (default 5),
  `PRESSROOM_COMMENTS_THROTTLE_WINDOW_SECONDS` (default 600, at most 86400) and
  `PRESSROOM_COMMENTS_THROTTLE_DAILY_LIMIT` (default 30), the
  `comments.throttle.*` properties. An unusable value keeps the default.
- **Developer notes:** `docs/dev/comments.md`.

## Backup and restore

The `backup` service (the app image, which bakes in `postgresql-client-19` for
`pg_dump`/`pg_dumpall`/`psql` alongside `tar` from the base image) runs
`/app/backup/loop.sh` (baked in from `deploy/backup/loop.sh`), a cron-less
scheduler that wakes hourly and, once a day at `BACKUP_HOUR` (UTC), runs
`/app/backup/backup.sh` (`deploy/backup/backup.sh`). It runs as root (`user:
"0:0"` in `docker-compose.prod.yml`), unlike every other use of the image —
the backup folder is root-owned (mode 0700), and the image's unprivileged
`pressroom` user cannot write into it. Each cycle:

1. `pg_dump -Fc` the database to `/backups/pressroom-<timestamp>.dump`.
   The dump is read back with `pg_restore -l` before it is published; one
   that cannot be listed fails the backup.
2. `pg_dumpall --globals-only` to `/backups/pressroom-globals-<timestamp>.sql`:
   the roles, with password hashes and LOGIN flags (a database dump holds
   none, so `grafana_ro` would be lost on a restore into a fresh cluster).
   It is published only if it holds the connecting role. The off-host copy
   (`pressroom-backup-copy`) carries it like a dump.
3. `tar` the `mediafiles`/`uploads` volumes to
   `/backups/volumes-<timestamp>.tar.gz`. The volumes are live, so a file
   that changes while tar reads it is expected and does not fail the run
   (tar's exit 1); a real tar failure (exit 2) does. The search index is not
   archived: the app rebuilds it from the database whenever it finds none.
4. Deletes anything in `/backups` older than `BACKUP_RETENTION_DAYS`.

Every artifact is written atomically: each is built under a `.tmp` suffix
and only `mv`'d to its final name once the write completes, so a backup
killed mid-write (OOM, container restart, disk full) never leaves a
truncated file sitting under a name a restore would trust — it leaves an
orphaned `.tmp` file instead, which rotation also cleans up once it ages
past the retention window.

**Backups land in a host folder, `BACKUP_HOST_DIR` in `.env`**, mounted at
`/backups` in the container. Put it on a disk **other than the one holding
Docker's volumes** (the database and the media), so one dead disk cannot take
the blog and every copy of it. It is required, and nothing creates it, on
purpose: create it once, as root, mode 0700 (the dumps hold password hashes):

```bash
sudo install -d -m 0700 /data/backups/pressroom   # then BACKUP_HOST_DIR=/data/backups/pressroom
```

The compose file mounts it with the long syntax and `create_host_path: false`.
If its disk is missing (mounted with `nofail`, a missing disk leaves its mount
point an empty folder on the system disk), the `backup` container refuses to
start rather than writing the backups back onto the system disk, and
`PressroomBackupStale` fires. `deploy.sh` refuses a `BACKUP_HOST_DIR` that
does not exist, before anything is pulled or started. On docker1 it is
`/data/backups/pressroom`, on the second SSD (1.8 TB free).

Umami's and listmonk's databases are not backed up here: they live in the
back-office suite, which has its own nightly backup, Umami retention and
restore procedure (see the suite's README and the header of its `backup.sh`).
The `backup` service covers Pressroom's own database and volumes only.
A successful cycle logs `[<timestamp>] Backup complete.` from
`pressroom-backup-1`; jakemon's `PressroomBackupStale` alert watches that
container only. The suite has its own `BackofficeBackupStale` and
`BackofficeServiceDown` alerts.

These dumps contain the full database, including user password hashes —
treat them as sensitive. **A second disk survives a dead disk, not a dead
host**: copy the backups off the host every day, after `BACKUP_HOUR`, and
restrict access to wherever they land.

### The off-host copy

`deploy/backup/pressroom-backup-copy` does this for docker1 ([SA-43](https://wiki.wikantik.com/SimpleAgilityDecisionLog)):
root's cron runs it hourly (`/etc/cron.d/pressroom-backup-copy`, logged to
syslog as `pressroom-backup-copy`), and it pushes the finished dumps and media
archives over ssh to `docker2:/data/backups/pressroom` (0700 folder, 0600
files). Each run checks that `/data` is a mounted filesystem at both ends
before it writes, then checks each file's size on the other host, and writes
its outcome for jakemon to `/var/lib/jakemon/textfile/pressroom_backup_copy.prom`
(`pressroom_backup_copy_last_run_timestamp_seconds`, `_last_run_success`,
`_last_success_timestamp_seconds`, `_files`, `_bytes`,
`_newest_dump_timestamp_seconds`).

The receiving host accepts the job's one key (root's
`/root/.ssh/pressroom-backup-copy` on docker1) from docker1's address only,
forced to `pressroom-backup-receive`: it checks its own `/data`, runs `rsync`
through `rrsync -no-del` confined to that folder (the sender can write and
list, never delete or reach elsewhere), and prunes its copies after **90
days**, whatever this host keeps. Install or re-install both ends from a
checkout, in a terminal (sudo asks for your password on each host):

```bash
bin/install-backup-copy.sh            # --sender docker1 --receiver docker2 by default
```

Nothing is installed by hand. Another host pair, or a non-Docker target, can
use the same two scripts (`deploy/backup/install-backup-copy.sh sender|receiver --help`).

**Backups grow with video.** Each daily archive holds every media file
again, and gzip does nothing for MP4, WebM or MP3 (they are already
compressed), so plan the two disks as

```
Docker's disk:            free >= media                          (the live volumes)
BACKUP_HOST_DIR's disk:   free >= BACKUP_RETENTION_DAYS x media  (one archive per day kept; 14 by default)
```

Ten blogs each at the 3 GB default quota could mean 30 GB of media and 420 GB
of backups. On docker1 the backups' disk is `/data` (1.8 TB free). The
off-host copy keeps **90** days, so the receiving disk needs 90 x media
(docker2's `/data`: 1.7 TB free, so about 19 GB of media before it is full);
lower `--keep-days` there (re-run the receiver install) before media grows
past that. **Check `df -h` on both hosts before switching video on** and
lower `BACKUP_RETENTION_DAYS` or the quotas if it does not fit. The tar of
multi-GB live files also lengthens each backup run, and with it the window in
which a changing file is archived mid-write (logged, not fatal).

Run a backup by hand at any time:

```bash
docker compose exec backup /app/backup/backup.sh
docker compose exec backup ls -la /backups
```

### Restore

Full restore commands (with exact flags) live in the header comment of
`deploy/backup/backup.sh` (baked into the image at `/app/backup/backup.sh`)
— read that before restoring for real. Summary:

**Roles** (only into a FRESH cluster: a new host or a lost volume; the running
cluster has them). Restore the globals first. The bootstrap role exists
already, so the one error `role "<POSTGRES_USER>" already exists` is expected
and any other is not:

```bash
docker compose exec -T postgres bash -c '
    export PGHOST=localhost PGUSER="${POSTGRES_USER}" PGPASSWORD="${POSTGRES_PASSWORD}"
    psql -d postgres
' < /path/on/host/to/pressroom-globals-<timestamp>.sql
```

**Database** (app must be stopped first):

The restore command must be run as a single-quoted `bash -c '...'` INSIDE
the postgres container, exactly like below — `$POSTGRES_USER` /
`$POSTGRES_PASSWORD` / `$POSTGRES_DB` only exist in the postgres container's
own environment (set by `docker-compose.prod.yml`). A double-quoted or
unquoted command would instead expand them in your host shell, where
they're unset, and `pg_restore` would silently get empty values (this is
the same in-container pattern `provision.sh` uses for migrations):

```bash
docker compose stop app

docker compose exec -T postgres bash -c '
    set -euo pipefail
    export PGHOST=localhost
    export PGUSER="${POSTGRES_USER}"
    export PGPASSWORD="${POSTGRES_PASSWORD}"
    pg_restore -d "${POSTGRES_DB}" --clean --if-exists
' < /path/on/host/to/pressroom-<timestamp>.dump

docker compose start app
```

(The dump is `$BACKUP_HOST_DIR/pressroom-<timestamp>.dump` on the host; a
copy from docker2's `/data/backups/pressroom` serves if docker1's is gone.)

**The client that restores must be at least as new as the client that
dumped.** `pg_restore` refuses an archive written by a newer `pg_dump`, with
`unsupported version (1.16) in file header` and nothing else. The command
above restores with the client *inside the postgres container*, which is the
server's own major — correct as long as the dump came from a client no newer
than the server. The dumps are taken by the app image's client, so if a base
image bump ever moves that client ahead of the server (it has happened: the
base moved to Ubuntu 26.04 and took the client from 16 to 18), restore with
the app image instead, which always has the client that wrote the file:

```bash
docker compose run --rm --entrypoint bash backup -c '
    set -euo pipefail
    export PGHOST=postgres
    export PGUSER="${POSTGRES_USER}"
    export PGPASSWORD="${POSTGRES_PASSWORD}"
    pg_restore -d "${POSTGRES_DB}" --clean --if-exists /backups/pressroom-<timestamp>.dump
'
```

`PostgresMajorPinTest` keeps the image's declared client floor
(`PG_CLIENT_MIN_MAJOR` in the `Dockerfile`) at or above the server major the
compose file runs, so the ordinary path stays the one above.

**Media/uploads volumes** (stack must be fully down — the archive extracts
to `/data/...` paths matching the volume mount points). The search index is
not in the archive: remove its volume, and the app rebuilds the index from
the restored database when it starts (an index kept from before the restore
would answer for entries the database no longer has):

The volume names below are Compose's default PROJECT-PREFIXED names, not
the bare names declared in `docker-compose.prod.yml` — the project name is
derived from the directory the compose file lives in (`pressroom` if you put
the deploy files in `/opt/pressroom` per [Get the deploy files onto the
host](#get-the-deploy-files-onto-the-host)), giving e.g.
`pressroom_pressroom-mediafiles`. Run `docker volume ls` FIRST to confirm the
exact names on your host and substitute them below if they differ:

```bash
docker compose down
docker volume rm pressroom_pressroom-search-index
docker run --rm \
    -v pressroom_pressroom-mediafiles:/data/mediafiles \
    -v pressroom_pressroom-uploads:/data/uploads \
    -v "$BACKUP_HOST_DIR":/backups:ro \
    postgres:19@sha256:063f4a764cad949f953a00cc1495682c3f4cffdf8412b2c9270984041e274027 \
    tar xzf /backups/volumes-<timestamp>.tar.gz -C /
docker compose up -d
```

(Set `BACKUP_HOST_DIR` in the shell first, to `.env`'s value.)

Test your restore procedure at least once before you need it for real —
against a scratch copy of the stack, not production.

## Test a release locally before deploying it

The deploy files and images are the same in both places; only `.env` differs.
On your workstation, in a directory holding the same compose file and a
`.env` (the release's `env.example`, filled in):

```bash
IMAGE_VERSION=<version> docker compose pull
IMAGE_VERSION=<version> docker compose up -d
```

(The prefix has to be on **both** lines, or `export`ed first — an
`IMAGE_VERSION=<version>` prefix on the `pull` line alone only scopes the
override to that one command, so `up -d` would fall back to whatever
`IMAGE_VERSION` is already in `.env`, silently defeating the point of this
snippet.)

with a local `.env` carrying `SITE_DOMAIN=:80`, throwaway secrets and a
`BACKUP_HOST_DIR` that exists (compose refuses to start without one). The
blog is at `http://localhost/`. Analytics and the newsletter need the
back-office suite; without it the blog still runs, with no tracker and
`/newsletter/subscribe` answering 503.

This pulls the exact images the server will pull, so it is the only form of
local testing that is byte-identical to production. Building locally
(`docker build -t ghcr.io/jakefearsd/pressroom:test .`) is faster and catches
nearly everything, but CI runs its own build, so those bytes are merely
equivalent rather than identical.

Building the image needs outbound network access, and not only for the
Maven/apt steps already implied by "a build": the builder stage's
`generate-resources` phase runs `frontend-maven-plugin`, which fetches Node
`v26.15.1` from `nodejs.org` and then the editor bundle's npm packages from
`registry.npmjs.org`, fresh, every time, because the builder stage starts
from a clean `maven:3.10-eclipse-temurin-25` image with no cached
`app/frontend/node/` or `node_modules/` on it. An air-gapped `docker build`
fails at that step. (This is the image-build case specifically; see
"Frontend build" in `docs/dev/build-and-ci.md` for how a persistent checkout avoids re-paying
that cost on every local `mvn` run.)

## Upgrades

> **A 0.4.x host moving to 0.5.0 or later does not upgrade: it cuts over.**
> 0.5.0 renames the database, the role, the tables, the images, the volumes
> and the deploy directory, so `upgrade.sh` refuses that move (and the move
> back) and names the one path: `bin/deploy-host.sh HOST VERSION --cutover`,
> which copies the old stack into a new `pressroom` project and leaves the old
> one untouched for a rollback. The checklist, the rollback and the cleanup
> are in [docs/dev/pressroom-cutover.md](docs/dev/pressroom-cutover.md).
>
> **A host that still runs Umami and listmonk from `docker-compose.backoffice.yml`
> (0.16.6 or earlier) must cut over to the back-office suite before upgrading.**
> This release no longer ships that file. Move the data into the suite, point
> the `.env` keys in [The back-office suite](#the-back-office-suite) at it,
> take the overlay out of `COMPOSE_FILE`, run `docker compose up -d
> --remove-orphans`, and remove the old volumes (`pressroom-umami-pgdata`,
> `pressroom-listmonk-pgdata`, `pressroom-backoffice-backups`) once the suite
> has served real traffic. The procedure is on the wiki page
> `SimpleAgilityBackOfficeSuite`.
>
> **Upgrading to 0.21.3 or later from an earlier release: set `BACKUP_HOST_DIR`
> first.** The backups leave the `pressroom-backups` volume for a host folder
> on another disk ([Backup and restore](#backup-and-restore)). Before the
> upgrade, create the folder, copy the volume's files into it, and add the key
> to `.env`; without it `deploy.sh` stops before anything changes.
>
> ```bash
> sudo install -d -m 0700 /data/backups/pressroom
> docker run --rm -v pressroom_pressroom-backups:/from:ro -v /data/backups/pressroom:/to \
>     postgres:19@sha256:063f4a764cad949f953a00cc1495682c3f4cffdf8412b2c9270984041e274027 \
>     sh -c 'cp -a /from/. /to/ && diff -rq /from /to'
> echo 'BACKUP_HOST_DIR=/data/backups/pressroom' >> .env
> ```
>
> Keep the old volume until one nightly backup has landed in the new folder,
> then `docker volume rm pressroom_pressroom-backups`.

Re-download the compose file and `deploy.sh` from the new release
alongside bumping `IMAGE_VERSION` in `.env`. The compose file and the script
are **not** guaranteed to be unchanged between releases, so always re-download
both rather than bumping `IMAGE_VERSION` alone. Keeping an older `backup`
service definition against a newer app image, for instance, would point its
entrypoint at a path the new image does not carry:

```bash
curl -LO https://github.com/jakefearsd/pressroom/releases/download/v<new-version>/docker-compose.prod.yml
curl -LO https://github.com/jakefearsd/pressroom/releases/download/v<new-version>/deploy.sh
chmod +x deploy.sh
```

`.env` is yours — re-downloading `env.example` and diffing it against your
`.env` is worth doing on any release whose notes mention new `.env` keys, but
never overwrite `.env` itself; it holds your secrets.

Once the two files are in place:

```bash
./deploy.sh              # pull the images, deploy, clear out old images, or:
./deploy.sh --no-prune   # the above, keeping every image
```

(equivalently, `docker compose pull && docker compose up -d`.) There is no `git pull` — the host
holds no checkout to update.

This is the same script used for [first run](#first-run) — running it again
is safe and idempotent. Each run: pulls the images, brings the stack up (which
re-runs the now-current `provision` service — a no-op if every migration is
already applied, since `migrate.sh` tracks what's applied in
`schema_migrations`), and waits for `app` to report healthy (up to 120s,
exits non-zero if it doesn't). Nothing is silently swallowed: a failed pull
or an app that never goes healthy both cause `deploy.sh` to exit non-zero
rather than leaving the stack in a half-upgraded state without telling you.

Once `app` is healthy, `deploy.sh` keeps the release it runs and the two newest
other releases on the host (the two before it, or a newer one after a rollback),
for the app image and the caddy image alike, so a rollback to either needs no
pull. Older release tags of those two images are removed, then dangling images
(`docker image prune -f`). It never removes another image by tag (other stacks
share the host, and the 0.4.x images the cutover's rollback needs are in
a different repository), and it removes no release at all when `app` runs an
image that is not a release tag, such as one built on the host. A removal that
fails is a warning, never a failed deploy. `--prune`, the opt-in before pruning
became the default, is still accepted and changes nothing.

Always have a recent, verified backup before upgrading across a schema
change (see [Backup and restore](#backup-and-restore)).

### In one command

`deploy/upgrade.sh` does every step of an upgrade, in an order that changes nothing until it can
finish. From a checkout, `bin/deploy-host.sh HOST VERSION` copies it to the host and runs
it there. It is a release asset from 0.5.0 on; on a host with no checkout, download it
beside the others and run it from the deploy directory:

```bash
./upgrade.sh 0.2.3          # or: --no-backup, --no-prune
```

The steps, in order:

1. Downloads the release's files. If one is missing, it stops.
2. Takes a backup through the `backup` service. If the backup fails, it stops.
3. Shows how each downloaded file differs from the one in place.
4. Keeps `.env` and the replaced files as `<name>.bak-<UTC stamp>`, then moves the new
   files in and sets `IMAGE_VERSION`.
5. Names any key the new `env.example` sets that your `.env` does not.
6. Runs `./deploy.sh`.
7. Checks that `app` is running the new image. An `IMAGE_VERSION` exported in your shell
   overrides `.env` and would leave the old image up, healthy.
8. Keeps the two newest sets of `.bak-<UTC stamp>` files and removes older sets. This
   upgrade's set rolls back to the release before it and the previous set to the one
   before that, the same two releases whose images `deploy.sh` keeps. A `.bak` it did
   not write stays. `--no-prune` keeps every set, and every image.

It prints the one-line rollback, which restores the `.bak` files and reruns `./deploy.sh`.
On a host the cutover made, it also says that the `.bak` files reach only the version they
replaced: going back to the 0.4.x stack is the old directory's `rollback-pressroom.sh --yes`.
`deploy.sh --no-pull` starts the images already on the host, for images built there.

### Upgrading PostgreSQL across a major version

The server is pinned by digest, so a major upgrade is a deliberate edit to
the compose file and ships in a release (0.22.0 moved 18 to 19). Two things
move with it, and `PostgresMajorPinTest` fails the build if they disagree:
the mount path (18 and later keep the cluster in
`/var/lib/postgresql/<major>/docker` and declare the parent as the volume,
so the parent is what gets mounted) and the app image's client floor
(`PG_CLIENT_MIN_MAJOR` in the `Dockerfile`, because that image also runs the
nightly `pg_dump`; the 19 client comes from the PGDG apt repository).

A newer image started on a volume that holds only the older cluster
**refuses to start** (the entrypoint's "old databases" error, exit 1) and
leaves an empty `<major>/` directory behind. That is the safe outcome, not a
silent re-initialisation, but a release that only moved the image would take
the site down, so **`deploy.sh` does the migration itself**, before the stack
starts, whenever the volume holds an older cluster and none of the image's
major (`upgrade.sh` runs `deploy.sh`, so this is part of every upgrade). Every
step prints a `==>` line:

1. Stops every service that writes (everything but `postgres`).
2. Dumps the old cluster into `BACKUP_HOST_DIR`, from the running old server
   (or a temporary `postgres:<old major>` on the volume if it is not running):
   `pressroom-preupgrade<old>-<stamp>.dump` (`pg_dump -Fc`),
   `pressroom-globals-preupgrade<old>-<stamp>.sql` (`pg_dumpall
   --globals-only`, every role with its password hash) and a `.verify.txt`
   with every table's row count and every role's login flag and hash. The
   dump is read back with `pg_restore -l` first.
3. Builds the new cluster in a temporary server that mounts only the new
   major's subdirectory of the volume (the new image will not initialise while
   it can see the old cluster), with the same `POSTGRES_*` settings, restores
   the roles (the bootstrap role exists already: that one error is expected,
   any other fails the migration) and the database.
4. Verifies the new cluster against the old: every table's row count, and every
   role's `rolcanlogin` and `rolpassword` (so `grafana_ro`'s hand-set password
   survives). Only then does the stack start.

**It fails closed.** Any failure deletes the half-built new directory (a marker
file in the volume covers a run killed half way: the next deploy rebuilds),
never touches the old cluster, exits non-zero and prints the rollback. The old
cluster's directory (`/var/lib/postgresql/18/docker` in the volume) is **never
modified or deleted by the script**.

**Rollback** is redeploying the previous release. With the staff sign-in or the realm
`accounts` in use, undo their settings first (see
[Two-realm sign-in](#two-realm-sign-in-keycloak), "From step 2 on"). Then redeploy it: put back the `.bak-<stamp>` files
`upgrade.sh` kept and run `./deploy.sh`, or run `./upgrade.sh <previous version>`.
Its compose file runs PostgreSQL 18, which starts happily on a volume that also
holds a `19/` directory, on the pre-upgrade data. Anything written after the
upgrade is not in it.

**Cleanup, manual and later**, once the new major has served real traffic for a
while and a backup taken on it exists: remove the old cluster's directory from
the volume.

```bash
docker run --rm -v pressroom_pressroom-pgdata:/var/lib/postgresql --entrypoint sh \
    postgres:19 -c 'rm -rf /var/lib/postgresql/18'
```

(Check the volume's real name with `docker volume ls`, and keep the
`preupgrade` dumps as long as you keep the backups they sit beside.) After
that, a rollback to 0.21.x is a restore from a dump, not a redeploy.

The alternative for a large database is `pg_upgrade --link`, which needs both
majors' binaries and so runs from a purpose-built image; one volume already
holds each major in its own directory. Either way, rehearse against a scratch
copy of the stack first: `deploy.sh --no-pull` with images built locally, under
its own `COMPOSE_PROJECT_NAME` and ports.

## Firewall

Only 80 and 443 need to be open to the internet, or the ports
`SITE_HTTP_PORT`/`SITE_HTTPS_PORT` moved them to. Behind a tunnel connector
(see [Behind a tunnel or a proxy on another
host](#behind-a-tunnel-or-a-proxy-on-another-host)) nothing needs to be open
to the internet; only the connector's host needs to reach `SITE_HTTP_PORT`.
Nothing else in `docker-compose.prod.yml` publishes a host port by default
(`postgres` and the app's `8080`/`8090` are reachable only on the internal
Docker network), so there's nothing else to explicitly block on a default-deny
host firewall, but locking it down explicitly is still good practice. Umami
and listmonk are not on this host; the suite's host publishes their ports
(see [The back-office suite](#the-back-office-suite)):

```bash
ufw default deny incoming
ufw allow 22/tcp    # SSH — or your actual admin access port
ufw allow 80/tcp
ufw allow 443/tcp
ufw enable
```

Do **not** add host port mappings for `postgres` (5432) or the app's
`8080`/`8090` in a compose override file for a real deployment; if you need
one-off DB access for debugging, use `docker compose exec postgres psql
...` instead of exposing the port.

## Troubleshooting

**The forgot-password page says the server has no outgoing mail configured**

Reset mail needs both the `PRESSROOM_MAIL_*` SMTP settings in `.env` (applied
with `up -d --force-recreate app`) and the **Site administrator's email address** in Server admin → Configuration
(`site.adminemail`). Check both; see [Mail and account recovery](#mail-and-account-recovery).
If the relay did not answer when the app started, the log has one line,
`Mail is unavailable: the mail server at <host>:<port> did not answer (...)`.
The app tries the relay again on the next mail it sends, at most once a
minute, so once the relay is back, a second reset request a minute later
goes through without a restart.

**The new password from `reset-password` doesn't work**

The running app caches accounts it has loaded. Run
`docker compose restart app`, then log in again.

**A container won't start / keeps restarting**

```bash
docker compose ps
docker compose logs provision
docker compose logs app
docker compose logs postgres
```

**Caddy won't start: `bind: address already in use`**

Something else on the host already listens on 80 or 443. Caddy is the stack's
only ingress, so the blog goes dark with it. Find the owner with `ss -ltn` /
`docker ps`, then move the published ports in `.env` rather than editing the
compose file (a re-download on the next upgrade would silently put the edit
back): `SITE_HTTP_PORT` and `SITE_HTTPS_PORT`. Do that only when a connector
on another host forwards to them (see [Behind a tunnel or a proxy on another
host](#behind-a-tunnel-or-a-proxy-on-another-host)): a host serving its own
domain needs 80 and 443 reachable from the internet.

**App container is up but the blog isn't reachable through Caddy**

Check Caddy's own logs for ACME/certificate errors (common cause: DNS isn't
pointed at the host yet, or port 80 isn't reachable from the internet):

```bash
docker compose logs caddy
```

**Blog pages carry the tracker tag but the tracker answers 502**

Caddy cannot reach Umami. `ANALYTICS_UPSTREAM` in `.env` is unset (it then
defaults to an unresolvable placeholder, so Caddy still starts and only the
tracker fails) or points at the wrong address. Set it to the suite's LAN
address, `192.168.1.30:8085` for example (host and port; an IP, not a `.lan`
name), and run `docker compose up -d caddy`. See [Analytics](#analytics).

**App health check never turns green**

The app needs a reachable, migrated Postgres to bootstrap
(`SpringWebloggerProvider.bootstrap()`), and it won't even start until the
`provision` service has exited successfully — check
`docker compose logs provision` first. If
provisioning succeeded, confirm `.env`'s
`PRESSROOM_DATABASE_JDBC_USERNAME`/`PRESSROOM_DATABASE_JDBC_PASSWORD` match
`POSTGRES_USER`/`POSTGRES_PASSWORD` exactly — the two are not templated
against each other. Re-running `./deploy.sh` (or `docker compose up -d`) is
safe and idempotent if you want to retry provisioning from scratch.

**App crash-loops with `EclipseLink-7360` "Database password was encrypted by
deprecated algorithm"**

Images up to and including 0.1.10 hand the database password to EclipseLink,
which treats any even-length, all-hex value (what `openssl rand -hex N`
prints) as one of its own encrypted passwords, fails to decrypt it and never
bootstraps. Nothing was encrypted and `passwordUpdate.sh` is not the fix: give
the role a password containing at least one non-hex character (the generator
in [Configure `.env`](#configure-env) does), then update `.env` to match:

```bash
NEW='...'   # e.g. $(openssl rand -base64 33 | tr '+/' '-_')
docker compose exec postgres \
    psql -U pressroom -d pressroom -c "ALTER ROLE pressroom PASSWORD '$NEW'"
# then set BOTH POSTGRES_PASSWORD and PRESSROOM_DATABASE_JDBC_PASSWORD in .env
# to $NEW, and re-run ./deploy.sh (or docker compose up -d)
```

(`pressroom`/`pressroom` are the `.env.example` defaults for `POSTGRES_USER` and
`POSTGRES_DB`. `POSTGRES_PASSWORD` only takes effect when the data volume is first
initialised, so changing `.env` alone does not change the role's password.)
Fixed in 0.1.11, which passes the password through as
plaintext whatever it looks like.

**Disk filling up**

Backups accumulate in `BACKUP_HOST_DIR` until
`BACKUP_RETENTION_DAYS` rotates them out; lower the retention window in
`.env` (and restart the `backup` service) if backups are consuming more
disk than expected, or check for orphaned `*.tmp` files from a backup that
was killed mid-write (see [Backup and restore](#backup-and-restore) —
rotation cleans these up too, just on the same delay).

**Starting over on this host**

`docker compose down -v` removes every named
volume (`pressroom-pgdata`, `pressroom-mediafiles`, `pressroom-search-index`,
`pressroom-uploads`, `caddy-data`, `caddy-config`) — irreversible without a
backup. The backups, in `BACKUP_HOST_DIR`, are not a volume and stay. Only use it when you actually intend to
destroy all data on this host.
