# The Pressroom cutover (0.4.x to 0.5.0, once per host)

0.5.0 renames the database, the role, the tables (V041), the images, the
volumes, the compose project and the deploy directory. A 0.4.x host therefore
does not upgrade: it cuts over, once. `upgrade.sh` refuses the move in either
direction and points here. The one host this was written for, docker1, was cut
over with 0.5.0 (report: `docs/superpowers/reports/2026-10-29-pressroom-0.5.0-cutover.md`);
this page stays for any install still on 0.4.x.

The cutover copies the old stack into a new project and renames the copy.
Nothing in the old directory and nothing in the old volumes is modified, so
until the cleanup the rollback puts the old stack back as it was at step 5.
The scripts are `deploy/cutover-pressroom.sh` and `deploy/rollback-pressroom.sh`,
and each one's header is its manual. They are tested against a stub `docker`
in `CutoverScriptTest` and `RollbackScriptTest`, and were rehearsed for real on
a copy of production.

## What the cutover does, in order

Every step stops the script on failure. Up to step 4, the old site keeps
serving throughout.

1. It refuses unless all of these hold: `.env` is on 0.4.x; `POSTGRES_USER`
   and `POSTGRES_DB` are the old defaults, given or absent; `~/pressroom` does
   not exist; every old volume exists; no new volume exists; and
   `BACKUP_HOST_DIR` (from the environment, else the old `.env`) is an absolute,
   existing, **empty** folder. Nothing creates it: make it first, as root, mode
   0700, on a disk other than Docker's.
2. It fetches the release's `docker-compose.prod.yml`, `deploy.sh`,
   `env.example` and `upgrade.sh` into `~/pressroom`.
3. It takes a backup through the old stack's `backup` service, and refuses
   unless that backup holds the app's dump (`rollerdb-<stamp>.dump`, the 0.4.x <!-- rebrand:keep -->
   name) and the volumes archive; the umami and listmonk dumps are extras.
   It then copies that backup's files out of the backup volume into
   `~/pressroom-cutover-backup-<UTC stamp>/`: the app, umami and listmonk
   dumps and the volumes archive. It prints that path. Last, it records row
   counts into `~/pressroom/cutover-counts-before.txt`. The counts cover the
   app tables, umami's `website`/`website_event` and listmonk's
   `subscribers`.
4. It writes `~/pressroom/.env` from the old one:
   - `ROLLER_*` keys become `PRESSROOM_*`. <!-- rebrand:keep -->
   - The role, the database and the JDBC URL's database become `pressroom`.
   - `IMAGE_VERSION` becomes the new version.
   - Every other byte stays the same.

   It refuses, naming every key at fault and no values, when the new stack
   would trip on the result: a `ROLLER_` key the rewrite could not rename <!-- rebrand:keep -->
   (a bare `KEY` line), a `-Droller.` system property in any value (both <!-- rebrand:keep -->
   make Pressroom refuse to start), or a `COMPOSE_PROJECT_NAME` (a later
   `upgrade.sh` in `~/pressroom`, which names no project, would act on it).
   It prints the *names* of keys renamed and rewritten, and of keys whose
   value still mentions the old name, and no values. It then checks the
   result with `docker compose config` and pulls the new images.
5. It stops the old stack with `down`, which keeps the volumes. From here the
   site is down.
6. It copies each old volume into its new name with `cp -a`, then compares the
   two with `diff -r`. The source is mounted read-only. The old backups volume
   is the exception: its files go to `BACKUP_HOST_DIR`, where the new stack
   keeps its backups (and the script adds that key to the new `.env` when it
   has none).
7. It starts the new postgres alone.
8. It renames the database and the role. A temporary superuser does this,
   because a role cannot rename itself. If the rename cleared an MD5 password,
   it sets the password again from `.env`. It then proves that a password
   login over TCP works.
9. It runs `~/pressroom/deploy.sh`. The provision step applies V041, and the
   site is back up.
10. It recounts under the renamed tables into `cutover-counts-after.txt`. It
    fails if any count fell. A count that grew is reported, not failed: the
    old site served until step 5, and the new one serves from step 9.
11. It prints the manual steps below.

The downtime runs from step 5 to the end of step 9, and is mostly the volume
copy.

## Before

- **The 0.5.0 release is published:** both images
  (`ghcr.io/jakefearsd/pressroom`, `ghcr.io/jakefearsd/pressroom-caddy`), and
  the release files, `upgrade.sh` among them.
- **docker1 can pull both new images.** GHCR makes a new package private,
  and `pressroom` and `pressroom-caddy` are new packages. After the release,
  set both public (GitHub, Packages, each package's settings, "Change
  visibility"), or confirm that docker1's `docker login ghcr.io` can read
  them. Then prove it from docker1:

  ```bash
  ssh docker1 'docker manifest inspect ghcr.io/jakefearsd/pressroom:0.5.0 >/dev/null && echo app ok'
  ssh docker1 'docker manifest inspect ghcr.io/jakefearsd/pressroom-caddy:0.5.0 >/dev/null && echo caddy ok'
  ```

  The cutover pulls at step 4, before anything stops, so an unreadable image
  fails there; this check finds it a day earlier.
- **The GitHub repository is renamed** to `jakefearsd/pressroom` (plan ruling
  1). GitHub redirects the old URL, but `upgrade.sh` and the cutover
  download from the new one.
- **jakemon needs no silence.** No jakemon alert selects the blog's containers:
  the product relabel stayed on docker2 when the stack moved to docker1. The
  Pressroom rule (`pressroom-.+` on docker1, jakemon commit `d242318`) ships
  with jakemon's own deploy.
- **Jake knows the gap is coming:** the site is down from step 5 to step 9.
- **Open editor drafts are saved or published.** Their localStorage keys
  change with 0.5.0, so an unsaved draft is not offered back afterwards.
- **`BACKUP_HOST_DIR` is ready** (see step 1): an empty folder on another
  disk, named in the old `.env` or in the environment the cutover runs in.
- **docker1 has room for the copies.** It needs a second copy of every old
  volume under Docker's data root, plus the host-side copy of the
  pre-cutover backup (the app, umami and listmonk dumps and the volumes
  archive) in `~`. Each needs a margin of 10% plus 1 GiB. When both are on
  one filesystem, budget for the sum. Compare `docker system df -v` with
  `df -h ~ /var/lib/docker`. The cutover measures all of this at step 3 and
  refuses, before anything stops, if it will not fit.
- **The check passes (required).** Run it after the release, again just
  before the window, and fix whatever it names:

  ```bash
  bin/deploy-host.sh docker1 0.5.0 --cutover --check
  ```

  It copies `cutover-pressroom.sh` into `~/roller` and runs <!-- rebrand:keep -->
  `bash cutover-pressroom.sh --check 0.5.0` there in the foreground. The
  check is read only and safe on the live site: it runs step 1's checks and
  step 4's `.env` rewrite into a temporary file, prints the key names that
  change and every refusal, deletes the file, and exits 0 or 1. It takes no
  backup, stops and copies nothing, writes no lock file, and its only Docker
  calls are `docker volume inspect`. It does not measure disk space (that
  needs a container on each volume); step 3 still does.
- **The ssh connection need not hold.** The cutover runs on docker1 under
  `setsid nohup`, so a dropped session stops only `deploy-host.sh`'s view of
  the log, never the cutover. Reattach as described under "Run it". A second
  `--cutover` refuses while an earlier one's log has no `.exit` file. The
  cutover also holds a lock (`~/.pressroom-cutover.lock`) for its whole run.

## Run it

```bash
bin/deploy-host.sh docker1 0.5.0 --cutover --url https://blog.wikantik.com/
```

This copies both scripts into `~/roller` and starts the cutover there. <!-- rebrand:keep -->
The cutover runs detached from the ssh session, under `setsid nohup`, and
logs to `~/pressroom-cutover-<UTC stamp>.log`. `deploy-host.sh` follows that
log until the cutover exits, then reports the exit status. It then requires
the public URL to answer 200.

If the connection drops, the cutover keeps going. To reattach, using the log
name that `deploy-host.sh` printed:

```bash
ssh docker1 'tail -f ~/pressroom-cutover-<stamp>.log'
ssh docker1 'cat ~/pressroom-cutover-<stamp>.log.exit'   # the exit status, once it is done
```

## After the cutover

Checks:

- **Health.** On docker1, in `~/pressroom`, run
  `docker compose -f docker-compose.prod.yml ps`. Every service is up, and `app`
  is healthy on `ghcr.io/jakefearsd/pressroom:0.5.0`.
- **A weblog page** renders, with its images.
- **An admin login** works.
- **Old admin links redirect.**
  `curl -sI https://blog.wikantik.com/roller-ui/login.rol` <!-- rebrand:keep -->
  answers 301, with `Location: /pressroom-ui/login.rol`.
- **MCP works.** An MCP call with a newly minted `prs_` token succeeds.
- **umami and listmonk answer and hold their data.** Their counts in
  `cutover-counts-after.txt` are no lower than before.

Manual steps:

- **Google console:** add the redirect URI
  `https://blog.wikantik.com/pressroom-ui/sso/callback`. Remove the old one
  once sign-in works.
- **The agent token:** revoke the old agent token row, then mint a new `prs_`
  token for blogger-agent. Old-prefix tokens are refused from 0.5.0.
- **The CLI credentials:** on the machine that holds them, run
  `mv ~/.roller ~/.pressroom`. <!-- rebrand:keep -->
- **Prose:** the privacy page and the `site.description` prose are Jake's call
  (Phase 3).

Accepted side effects:

- **Users are signed out once.** They sign in again.
- **The old dev volumes are orphaned** on developer machines (dev only). The
  `./pressroom` script starts fresh ones, and the old ones can be removed by
  hand.
- **The blog's container logs carry no `service` label** until jakemon's
  `pressroom-.+` rule is deployed on docker1; they had none on docker1 before
  either.
- **Grafana has no datasource on the app database yet** (Jake confirmed it is
  not wired up), so the renamed database, role and tables break nothing
  there.

## Release note for 0.5.0

What changes for the people and tools that use the site:

- **Everyone is signed out once.** The session key and the cookie names
  changed. Sign in again.
- **Old API tokens are refused.** Tokens with the old `rlr_` prefix no <!-- rebrand:keep -->
  longer authenticate. Mint a `prs_` token (Profile → API tokens, or an
  agent's page) and replace the old one wherever it is configured.
- **The CLI moved.** It is `bin/pressroom-api` now. Its credentials file is
  `~/.pressroom/credentials`: run `mv ~/.roller ~/.pressroom` once (the CLI <!-- rebrand:keep -->
  says so when it finds only the old file). It reads `PRESSROOM_API_URL` and
  `PRESSROOM_API_TOKEN`. Unset any exported `ROLLER_*` variable: the CLI <!-- rebrand:keep -->
  ignores them, and a Pressroom server started with one in its environment
  refuses to start, naming it.
- **Old admin links keep working.** Anything under `/roller-ui/` <!-- rebrand:keep -->
  redirects permanently to the same path under `/pressroom-ui/`, query
  string kept; a POST gets a 308, so it stays a POST.
- **The old login form's POST is not redirected.** It went to
  `/roller_j_security_check`, which no longer exists. A login page cached <!-- rebrand:keep -->
  from 0.4.x fails once; reloading the page fixes it.
- **Unsaved editor drafts are not carried over.** The editor keeps drafts in
  the browser's storage under a key that changed, so a draft left unsaved in
  0.4.x is not offered back. Save or publish open drafts before the
  cutover.

## Rollback

```bash
ssh docker1 'cd roller && bash rollback-pressroom.sh --yes'   # rebrand:keep
```

Without `--yes` it refuses, so a stray run cannot take a healthy site back
to 0.4.x. The rollback:

1. stops the new stack, keeping its volumes;
2. starts the old directory's stack on its untouched `.env` (0.4.x) and its
   old volumes, with `docker compose up -d --pull never`. It uses the 0.4.2
   images already on the host, because the old `deploy.sh` would pull first,
   and a registry that cannot be reached must not block a rollback;
3. waits for the app to report healthy.

Anything written to the new stack since the cutover does not come back.
That covers posts, comments, subscribers and page views. The rollback works
for as long as the old directory and volumes are kept. A later `upgrade.sh`
on `~/pressroom` says so when it prints its own rollback.

## Trying again

A second cutover refuses while `~/pressroom` or any new volume exists. Fix
the cause first, then do the following.

1. Make sure the new stack is down. The rollback does this.
2. Remove the new directory and volumes. They hold only copies:

   ```bash
   rm -r ~/pressroom
   docker volume rm pressroom_pressroom-pgdata pressroom_pressroom-mediafiles \
       pressroom_pressroom-search-index pressroom_pressroom-uploads \
       pressroom_caddy-data pressroom_caddy-config
   # and empty BACKUP_HOST_DIR, which the cutover copied the old backups into
   ```

3. Run the cutover again.

## Cleanup, after 30 days

Keep the old directory, its volumes and the 0.4.2 images for 30 days.

**The pre-cutover backup lives in `~/pressroom-cutover-backup-<UTC stamp>/`
on docker1**, outside every volume. The old backup volume was also copied
into the new one, but the new stack's rotation deletes those copies once
they are older than `BACKUP_RETENTION_DAYS`. The host directory survives
the cleanup below. It stays until Jake deletes it.

Once the new stack has run for 30 days and its own daily backups have
rotated in, run:

```bash
rm -r ~/roller                                                    # rebrand:keep
for v in pgdata mediafiles search-index uploads backups; do docker volume rm "roller_roller-$v"; done  # rebrand:keep
docker volume rm roller_caddy-data roller_caddy-config            # rebrand:keep
docker image rm ghcr.io/jakefearsd/roller:0.4.2 ghcr.io/jakefearsd/roller-caddy:0.4.2  # rebrand:keep
```

After the cleanup, the only way back to 0.4.x is a restore from
`~/pressroom-cutover-backup-<UTC stamp>/`, onto a 0.4.2 stack.
