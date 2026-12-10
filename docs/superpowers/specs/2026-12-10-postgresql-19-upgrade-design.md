# PostgreSQL 19 upgrade

Status: approved by Jake 2026-12-10 ("do the PostgreSQL upgrade first").
Ships as release 0.22.0, on its own.

## Why

PostgreSQL 19 went GA on 2026-11-19. Pressroom pins one major everywhere
(`PostgresMajorPinTest`). The production database is small (23 MB on
docker1), so dump and restore is the simplest correct upgrade.

## Facts this design rests on (verified 2026-12-10)

- `postgres:19` keeps its cluster in `/var/lib/postgresql/19/docker`; the
  compose files already mount the parent, so one volume holds `18/docker`
  and `19/docker` side by side.
- Started on a volume that holds an 18 cluster and no 19 cluster, the
  `postgres:19` entrypoint **refuses to start** ("old databases" error,
  exit 1). It does not initialise an empty cluster, but it leaves an empty
  `19/` directory behind. So a release that only moved the image would take
  production down.
- The app image (Ubuntu 26.04 "resolute") ships `postgresql-client` 18.
  `pg_dump` refuses a newer server, so the nightly backup would fail against
  19. PGDG publishes `resolute-pgdg` with `postgresql-client-19`.
- Production has two roles: `pressroom` and `grafana_ro`. `grafana_ro`'s
  LOGIN password was set by hand (docs/dev/audience-and-analytics.md);
  jakemon's Grafana uses it. `backup.sh` dumps the database only, so a restore
  into a fresh cluster loses it (open item "backup globals").

## Design

1. **Pins move to 19 together**: both compose files (by digest), the
   Testcontainers constant, `it.postgres.image`, and the `Dockerfile`'s
   `PG_CLIENT_MIN_MAJOR`, with `postgresql-client-19` installed from the PGDG
   apt repository (signed key, pinned to the `resolute-pgdg` suite).
   `UmamiContainer` stays on the back-office suite's major; it is not ours.
2. **Major migration in `deploy.sh`**, before the stack starts: if the
   pgdata volume holds a cluster of an older major and none of the image's
   major, migrate. Every step prints a `==>` line.
   1. Stop every service that writes (everything but `postgres`).
   2. Dump from the old-major server: `pg_dumpall --globals-only` and
      `pg_dump -Fc` of the Pressroom database, into the backup folder
      (`BACKUP_HOST_DIR`), named so they are recognisable as the
      pre-upgrade dump. If the old server is not running, start a temporary
      `postgres:<old major>` container on the volume to dump from.
   3. Remove any empty `<new major>/` directory a refused start left behind.
   4. Initialise the new major's cluster with the same `POSTGRES_*`
      settings, restore the globals (the bootstrap role already exists; that
      one error is expected and nothing else may fail), then `pg_restore`
      the database.
   5. Verify before going on: every table's row count matches the old
      cluster, and `grafana_ro`'s `rolpassword` and `rolcanlogin` match.
   6. Any failure: stop, delete the half-built new-major directory, leave the
      old cluster untouched, print how to roll back (redeploy the previous
      release), exit non-zero. **Fail closed.**
   The old cluster's directory is never modified or deleted. Removing it is
   a later, manual step, documented.
3. **Backups include globals**: `backup.sh` also writes
   `pressroom-globals-<ts>.sql` (`pg_dumpall --globals-only`), atomically
   like the dump, and retention and the off-host copy treat it like the
   dumps. The restore documentation restores globals first.
4. **Dev**: `./pressroom` detects an older-major dev volume and runs the
   same migration (or refuses with the exact command that does), rather than
   leaving the developer a postgres that will not start.
5. **Docs**: `docker_deployment.md` "Upgrading PostgreSQL across a major
   version" describes what `deploy.sh` now does and the manual cleanup;
   `docs/dev/database.md`; `CLAUDE.md`, README and CONTRIBUTING say 19.
6. **Decision log**: an `SA-<n>` entry, because jakemon's Grafana reads
   this database through `grafana_ro` (Decision: Pressroom runs PostgreSQL
   19, and its backups carry roles; Consequences: the Grafana datasource
   is unchanged, and the login survives restores).

## Acceptance criteria

1. `PostgresMajorPinTest` asserts 19 in every pin, including the Dockerfile
   client floor, and fails when any one of them says 18.
2. The app image's `pg_dump --version` reports 19 (the Dockerfile's own
   assertion fails the build otherwise).
3. A script test (`DeployScriptTest` style, stubbed docker) shows: an
   18-only volume triggers migration; a volume that already has a 19
   cluster does not; a failed restore or a row-count mismatch exits
   non-zero, removes the new-major directory and never touches `18/`.
4. `BackupScriptTest` shows the globals file written atomically next to the
   dump and pruned with it.
5. **Rehearsal on real Docker** (recorded in the report): a scratch stack
   on the 0.21.7 compose with seeded content and a `grafana_ro` LOGIN
   password, upgraded with the new release's files (`--no-pull`, images
   built locally), comes up healthy on 19 with identical row counts, the
   same `grafana_ro` password hash, and serves a seeded entry. Then rolled
   back to 0.21.7's compose: it comes up on 18 with the pre-upgrade data.
6. The full build (`mvn clean install`) and the browser suite at both
   context paths pass on PostgreSQL 19.
7. After the production deploy: docker1 runs `postgres:19`, every weblog
   answers 200, the row counts match the pre-upgrade dump, and the
   `grafana_ro` hash matches.
