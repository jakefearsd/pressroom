/*
* Licensed to the Apache Software Foundation (ASF) under one or more
*  contributor license agreements.  The ASF licenses this file to You
* under the Apache License, Version 2.0 (the "License"); you may not
* use this file except in compliance with the License.
* You may obtain a copy of the License at
*
*     http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing, software
* distributed under the License is distributed on an "AS IS" BASIS,
* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
* See the License for the specific language governing permissions and
* limitations under the License.  For additional information regarding
* copyright in this work, please see the NOTICE file in the top level
* directory of this distribution.
*/
package com.wikantik.pressroom.business.startup;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the shipped deploy/deploy.sh against a stub {@code docker} (no daemon)
 * to pin its PostgreSQL major-version migration.
 *
 * <p>The facts it rests on were observed on real Docker (the rehearsal in the
 * spec's acceptance criterion 5): a {@code postgres:19} started on a volume
 * holding only an 18 cluster refuses to start and leaves an empty {@code 19/}
 * behind, so a release that only moved the image would take production down.
 * deploy.sh therefore dumps, restores into a new cluster and verifies before
 * the stack starts, and on any failure deletes what it built, leaves the old
 * cluster alone and exits non-zero.
 *
 * <p>The stub answers what each step asks, steered by environment variables,
 * and records every call. The one real thing it does is run the shell
 * snippets deploy.sh sends to a container that mounts the backup folder, with
 * {@code /backups} mapped to the test's folder, so the dump files are really
 * written (atomically) and can be asserted on.
 */
class DeployPostgresUpgradeScriptTest {

    private static final Path DEPLOY = Paths.get("../deploy/deploy.sh").toAbsolutePath();
    private static final String VOLUME = "pressroom_pressroom-pgdata";
    private static final String ROLES = "role grafana_ro true SCRAM-SHA-256$4096:salt$stored:server\n"
            + "role pressroom true SCRAM-SHA-256$4096:salt2$stored2:server2";
    private static final String ROWS = "rows public.entry 41\nrows public.weblog 7";

    @TempDir Path dir;
    private Path backups;
    private final Map<String, String> env = new HashMap<>();

    private record Result(int exit, String out, String calls) {}

    @BeforeEach
    void layOut() throws Exception {
        backups = Files.createDirectories(dir.resolve("backups"));
        Files.writeString(dir.resolve("docker-compose.prod.yml"), """
                services:
                  postgres:
                    image: postgres:19@sha256:feedface
                """);
        Files.writeString(dir.resolve(".env"),
                "IMAGE_VERSION=0.22.0\nPOSTGRES_PASSWORD=s3cret\nBACKUP_HOST_DIR=" + backups + "\n");
        Path bin = Files.createDirectories(dir.resolve("bin"));
        ScriptRun.stub(bin, "docker", STUB);
        env.put("STUB_LOG", dir.resolve("calls.log").toString());
        env.put("STUB_VERIFY_OLD", ROWS + "\n" + ROLES);
        env.put("STUB_VERIFY_NEW", ROWS + "\n" + ROLES);
        env.put("STUB_GLOBALS_OUT", "psql:/dev/stdin:9: ERROR:  role \"pressroom\" already exists");
        env.put("STUB_MAJORS", "18");
    }

    private Result deploy(String... args) throws Exception {
        ScriptRun.Result r = ScriptRun.run(dir, dir.resolve("bin"), env, DEPLOY, args);
        return new Result(r.exit(), r.out(), ScriptRun.log(dir.resolve("calls.log")));
    }

    private List<String> published() throws Exception {
        try (Stream<Path> files = Files.list(backups)) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }

    private static boolean ran(String calls, String needle) {
        return calls.contains(needle);
    }

    /** The calls that delete or change files in the volume. */
    private static List<String> destructive(String calls) {
        return calls.lines().filter(l -> l.contains("rm -rf") || l.contains("rmdir")
                || l.contains("chown") || l.contains("chmod")).toList();
    }

    // ---------------------------------------------------------------------
    // When to migrate
    // ---------------------------------------------------------------------

    @Test
    void aVolumeHoldingOnlyAnOlderMajorIsMigratedBeforeTheStackStarts() throws Exception {
        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        assertTrue(r.out().contains("==> Migrating PostgreSQL 18 to 19"), r.out());
        String calls = r.calls();
        int stopWriters = calls.indexOf("compose stop app backup caddy");
        int globals = calls.indexOf("pg_dumpall --globals-only");
        int dump = calls.indexOf("pg_dump -Fc");
        int newServer = calls.indexOf("pgmigrate-new");
        int up = calls.indexOf("compose up -d");
        assertTrue(stopWriters >= 0 && stopWriters < globals, "writers stop before the dump: " + calls);
        assertTrue(globals < dump && dump < newServer && newServer < up,
                "dump, restore, then the stack: " + calls);
        assertEquals(calls.lastIndexOf("compose up -d"), up, "the stack starts once");
        // Every step says what it is doing.
        for (String step : List.of("Stopping every service that writes", "Dumping the 18 cluster",
                "Initialising the 19 cluster", "Restoring the roles", "Restoring the database",
                "Verifying", "PostgreSQL 19 holds the database")) {
            assertTrue(r.out().contains("==> ") && r.out().contains(step), step + ": " + r.out());
        }
    }

    @Test
    void thePreUpgradeDumpsAreRecognisableAndKeptWithTheOtherBackups() throws Exception {
        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        List<String> names = published();
        assertTrue(names.stream().anyMatch(n -> n.matches("pressroom-preupgrade18-\\d{8}T\\d{6}Z\\.dump")), names.toString());
        assertTrue(names.stream().anyMatch(n -> n.matches("pressroom-globals-preupgrade18-\\d{8}T\\d{6}Z\\.sql")), names.toString());
        assertTrue(names.stream().noneMatch(n -> n.endsWith(".tmp")), "published atomically: " + names);
        String dump = names.stream().filter(n -> n.endsWith(".dump")).findFirst().orElseThrow();
        assertEquals("PGDMP-DATA", Files.readString(backups.resolve(dump)));
        assertTrue(Files.readString(backups.resolve(names.stream().filter(n -> n.endsWith(".sql")).findFirst().orElseThrow()))
                .contains("CREATE ROLE grafana_ro"));
        // The dump is read back by pg_restore -l before the migration goes on.
        assertTrue(ran(r.calls(), "--entrypoint pg_restore postgres:19@sha256:feedface -l /backups/" + dump), r.calls());
        // What was counted and which roles existed, for the record.
        assertTrue(names.stream().anyMatch(n -> n.matches("pressroom-preupgrade18-\\d{8}T\\d{6}Z\\.verify\\.txt")), names.toString());
    }

    @Test
    void aVolumeThatAlreadyHasTheNewMajorIsNotMigrated() throws Exception {
        env.put("STUB_MAJORS", "18\n19");

        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out());
        assertFalse(r.out().contains("Migrating PostgreSQL"), r.out());
        assertFalse(ran(r.calls(), "pg_dump"), r.calls());
        assertFalse(ran(r.calls(), "compose stop"), r.calls());
        assertEquals(List.of(), destructive(r.calls()), r.calls());
        assertTrue(ran(r.calls(), "compose up -d"), r.calls());
        assertEquals(List.of(), published());
    }

    @Test
    void aVolumeWithNoClusterYetIsNotMigrated() throws Exception {
        env.put("STUB_MAJORS", "");

        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out());
        assertFalse(ran(r.calls(), "pg_dump"), r.calls());
        assertTrue(ran(r.calls(), "compose up -d"), r.calls());
    }

    @Test
    void aStackWithNoVolumeYetIsNotMigrated() throws Exception {
        env.put("STUB_VOLUME", "");

        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out());
        assertFalse(ran(r.calls(), "pg_dump"), r.calls());
        assertTrue(ran(r.calls(), "compose up -d"), r.calls());
    }

    // ---------------------------------------------------------------------
    // Where the old cluster is dumped from
    // ---------------------------------------------------------------------

    @Test
    void aRunningOldServerIsDumpedWhereItRuns() throws Exception {
        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        assertTrue(ran(r.calls(), "compose exec -T postgres sh -c"), r.calls());
        assertFalse(ran(r.calls(), "pgmigrate-old"), "no temporary old server needed: " + r.calls());
        assertTrue(r.calls().indexOf("compose stop postgres") > r.calls().indexOf("pg_dump -Fc"),
                "the old server stops only after it has been dumped: " + r.calls());
    }

    /** If the old server is not running, a temporary one of the old major is started on the volume. */
    @Test
    void anOldServerThatIsNotRunningIsStartedTemporarilyToDumpFrom() throws Exception {
        env.put("STUB_PG_CONTAINER", "");

        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        String calls = r.calls();
        int start = calls.indexOf("--name pressroom-pgmigrate-old");
        assertTrue(start >= 0 && calls.contains("postgres:18"), calls);
        assertTrue(start < calls.indexOf("pg_dump -Fc"), calls);
        assertTrue(calls.contains("exec -i pressroom-pgmigrate-old"), calls);
        assertTrue(calls.indexOf("stop -t 120 pressroom-pgmigrate-old") > calls.indexOf("pg_dump -Fc"), calls);
        assertEquals(0, r.exit());
    }

    /** A postgres container of another major (the new image refused to start) is stopped, not dumped from. */
    @Test
    void aRunningServerOfAnotherMajorIsNotDumpedFrom() throws Exception {
        env.put("STUB_RUNNING_MAJOR", "19");

        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        assertTrue(ran(r.calls(), "pressroom-pgmigrate-old"), r.calls());
        assertFalse(ran(r.calls(), "compose exec -T postgres sh -c pg_dump"), r.calls());
    }

    // ---------------------------------------------------------------------
    // Fail closed
    // ---------------------------------------------------------------------

    private void assertFailedClosed(Result r, boolean builtTheNewCluster) {
        assertNotEquals(0, r.exit(), r.out() + r.calls());
        assertFalse(ran(r.calls(), "compose up -d"), "the stack must not start: " + r.calls());
        assertFalse(r.calls().contains("postgresql/18"), "the old cluster is never touched: " + r.calls());
        for (String line : destructive(r.calls())) {
            assertTrue(line.contains("/var/lib/postgresql/19"), "only the new major is removed: " + line);
        }
        if (builtTheNewCluster) {
            assertTrue(destructive(r.calls()).stream().anyMatch(l -> l.contains("rm -rf /var/lib/postgresql/19")),
                    "the half-built new cluster is deleted: " + r.calls());
        }
        assertTrue(r.out().contains("rollback") || r.out().contains("roll back"), "says how to roll back: " + r.out());
        assertTrue(r.out().contains("previous release"), r.out());
        assertTrue(r.out().contains("18/docker") && r.out().contains("not modified"), "says the old cluster is intact: " + r.out());
        assertFalse(r.calls().contains("--name pressroom-pgmigrate-new") && !r.calls().contains("rm -f pressroom-pgmigrate-new")
                && !r.calls().contains("stop -t 120 pressroom-pgmigrate-new"), "the temporary server is gone: " + r.calls());
    }

    @Test
    void aFailedRestoreExitsNonZeroDeletesTheNewClusterAndTouchesNothingOld() throws Exception {
        env.put("STUB_RESTORE_RC", "1");

        assertFailedClosed(deploy("--no-pull"), true);
    }

    @Test
    void aRowCountMismatchFailsTheMigration() throws Exception {
        env.put("STUB_VERIFY_NEW", "rows public.entry 40\nrows public.weblog 7\n" + ROLES);

        Result r = deploy("--no-pull");

        assertFailedClosed(r, true);
        assertTrue(r.out().contains("row counts differ"), r.out());
    }

    @Test
    void aTableMissingFromTheNewClusterFailsTheMigration() throws Exception {
        env.put("STUB_VERIFY_NEW", "rows public.entry 41\n" + ROLES);

        assertFailedClosed(deploy("--no-pull"), true);
    }

    @Test
    void aChangedGrafanaPasswordHashFailsTheMigration() throws Exception {
        env.put("STUB_VERIFY_NEW", ROWS + "\nrole grafana_ro true SCRAM-SHA-256$4096:other$x:y\n"
                + "role pressroom true SCRAM-SHA-256$4096:salt2$stored2:server2");

        Result r = deploy("--no-pull");

        assertFailedClosed(r, true);
        assertTrue(r.out().contains("roles differ"), r.out());
    }

    @Test
    void aLostLoginFlagFailsTheMigration() throws Exception {
        env.put("STUB_VERIFY_NEW", ROWS + "\nrole grafana_ro false SCRAM-SHA-256$4096:salt$stored:server\n"
                + "role pressroom true SCRAM-SHA-256$4096:salt2$stored2:server2");

        assertFailedClosed(deploy("--no-pull"), true);
    }

    /** The bootstrap role existing is the one expected restore error; any other is a failure. */
    @Test
    void anyErrorBesidesTheExpectedOneInTheRolesRestoreFailsTheMigration() throws Exception {
        env.put("STUB_GLOBALS_OUT", "psql:/dev/stdin:9: ERROR:  role \"pressroom\" already exists\n"
                + "psql:/dev/stdin:12: ERROR:  syntax error at or near \"WITH\"");

        assertFailedClosed(deploy("--no-pull"), true);
    }

    @Test
    void aFailedDumpStopsBeforeAnythingIsBuilt() throws Exception {
        env.put("STUB_DUMP_RC", "1");

        Result r = deploy("--no-pull");

        assertFailedClosed(r, false);
        assertEquals(List.of(), destructive(r.calls()), "nothing to clean up: " + r.calls());
        assertFalse(ran(r.calls(), "--name pressroom-pgmigrate-new"), r.calls());
        assertTrue(published().stream().noneMatch(n -> n.endsWith(".dump")), "no truncated dump is published: " + published());
    }

    @Test
    void aDumpThatPgRestoreCannotListFailsBeforeAnythingIsBuilt() throws Exception {
        env.put("STUB_LIST_RC", "1");

        Result r = deploy("--no-pull");

        assertFailedClosed(r, false);
        assertFalse(ran(r.calls(), "--name pressroom-pgmigrate-new"), r.calls());
    }

    @Test
    void aMigrationWithNoBackupFolderSettingStopsBeforeStoppingAnything() throws Exception {
        Files.writeString(dir.resolve(".env"), "IMAGE_VERSION=0.22.0\nPOSTGRES_PASSWORD=s3cret\n");

        Result r = deploy("--no-pull");

        assertNotEquals(0, r.exit(), r.out());
        assertTrue(r.out().contains("BACKUP_HOST_DIR"), r.out());
        assertFalse(ran(r.calls(), "compose stop"), "no service is stopped: " + r.calls());
        assertFalse(ran(r.calls(), "compose up -d"), r.calls());
    }

    // ---------------------------------------------------------------------
    // A refused start, or an interrupted migration, leaves a 19 directory
    // ---------------------------------------------------------------------

    /**
     * A migration killed half way leaves a 19 cluster that looks complete (initdb
     * wrote its PG_VERSION first). A marker the migration writes before it builds
     * and removes after it verifies says otherwise: the next deploy rebuilds.
     */
    @Test
    void aMarkerFromAnInterruptedMigrationMakesTheNextDeployRebuildTheNewCluster() throws Exception {
        env.put("STUB_MAJORS", "18\n19");
        env.put("STUB_MARKER", "1");

        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        assertTrue(r.out().contains("==> Migrating PostgreSQL 18 to 19"), r.out());
        assertTrue(r.out().contains("interrupted"), r.out());
        assertTrue(destructive(r.calls()).stream().anyMatch(l -> l.contains("rm -rf /var/lib/postgresql/19")), r.calls());
        assertFalse(r.calls().contains("postgresql/18"), r.calls());
    }

    /** The marker is there while the new cluster is built and gone once it is verified. */
    @Test
    void theMarkerIsWrittenBeforeTheNewClusterIsBuiltAndRemovedAfterItIsVerified() throws Exception {
        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        String calls = r.calls();
        int write = calls.indexOf("pressroom-pg-migrating");
        int server = calls.indexOf("--name pressroom-pgmigrate-new");
        int remove = calls.lastIndexOf("rm -f /var/lib/postgresql/.pressroom-pg-migrating");
        assertTrue(write >= 0 && write < server, calls);
        assertTrue(remove > calls.indexOf("stop -t 120 pressroom-pgmigrate-new"), "removed once verified and shut down: " + calls);
    }

    // ---------------------------------------------------------------------
    // The new cluster is initialised without the old one visible
    // ---------------------------------------------------------------------

    /**
     * The new image's entrypoint refuses to initialise a cluster when it can
     * see an older one beside it. The temporary server therefore mounts only
     * the new major's subdirectory of the volume.
     */
    @Test
    void theNewServerSeesOnlyItsOwnSubdirectoryOfTheVolume() throws Exception {
        Result r = deploy("--no-pull");

        assertEquals(0, r.exit(), r.out() + r.calls());
        String start = r.calls().lines().filter(l -> l.contains("--name pressroom-pgmigrate-new")).findFirst().orElseThrow();
        assertTrue(start.contains("volume-subpath=19") && start.contains("dst=/var/lib/postgresql/19"), start);
        assertTrue(start.contains("src=" + VOLUME), start);
        assertTrue(start.contains("postgres:19@sha256:feedface"), "the image the compose file pins: " + start);
        assertTrue(start.contains("-e POSTGRES_PASSWORD") && !r.calls().contains("s3cret"),
                "the password reaches the container through the environment, never a command line: " + start);
    }

    // ---------------------------------------------------------------------
    // The migration alone (./pressroom, the dev entry point)
    // ---------------------------------------------------------------------

    @Test
    void migratePostgresOnlyMigratesAndStartsNothing() throws Exception {
        Result r = deploy("--no-pull", "--migrate-postgres-only");

        assertEquals(0, r.exit(), r.out() + r.calls());
        assertTrue(r.out().contains("==> Migrating PostgreSQL 18 to 19"), r.out());
        assertFalse(ran(r.calls(), "compose up -d"), r.calls());
        assertFalse(ran(r.calls(), "actuator/health"), r.calls());
        assertFalse(ran(r.calls(), "image prune"), r.calls());
    }

    @Test
    void migratePostgresOnlyWithNothingToMigrateDoesNothing() throws Exception {
        env.put("STUB_MAJORS", "19");

        Result r = deploy("--no-pull", "--migrate-postgres-only");

        assertEquals(0, r.exit(), r.out());
        assertFalse(ran(r.calls(), "pg_dump"), r.calls());
        assertFalse(ran(r.calls(), "compose up -d"), r.calls());
    }

    // ---------------------------------------------------------------------

    private static final String STUB = """
            echo "$*" >> "$STUB_LOG"

            # Answers for a command run inside a server container (compose exec or docker exec).
            in_server() {
              local who="$1" all="$2"
              case "$all" in
                *'$PG_MAJOR'*) echo "${STUB_RUNNING_MAJOR-18}" ;;
                *pg_dumpall*) printf 'CREATE ROLE pressroom;\\nCREATE ROLE grafana_ro;\\n'; exit "${STUB_GLOBALS_DUMP_RC:-0}" ;;
                *"pg_dump -Fc"*) printf 'PGDMP-DATA'; exit "${STUB_DUMP_RC:-0}" ;;
                *pg_restore*) cat > /dev/null; exit "${STUB_RESTORE_RC:-0}" ;;
                *"-d postgres"*) cat > /dev/null; printf '%s\\n' "${STUB_GLOBALS_OUT-}"; exit 0 ;;
                *pg_isready*) exit 0 ;;
                *psql*) cat > /dev/null
                        if [[ "$who" == *pgmigrate-new* ]]; then printf '%s\\n' "$STUB_VERIFY_NEW"; else printf '%s\\n' "$STUB_VERIFY_OLD"; fi ;;
              esac
              exit 0
            }

            case "$1" in
              volume) [[ -z "${STUB_VOLUME-x}" ]] || echo "${STUB_VOLUME-pressroom_pressroom-pgdata}"; exit 0 ;;
              logs) echo "PostgreSQL init process complete; ready for start up."; exit 0 ;;
              exec) shift; while [[ "$1" == -* ]]; do shift; done; who="$1"; shift; in_server "$who" "$*" ;;
              stop|rm|image) exit 0 ;;
              run)
                args=("$@"); host=""; script=""; rest=()
                for ((i = 0; i < ${#args[@]}; i++)); do
                  if [[ "${args[i]}" == -v && "${args[i+1]}" == *:/backups* ]]; then host="${args[i+1]%%:/backups*}"; fi
                  if [[ "${args[i]}" == -c ]]; then script="${args[i+1]}"; rest=("${args[@]:i+2}"); break; fi
                done
                if [[ -n "$host" && -n "$script" ]]; then exec bash -c "${script//"/backups"/$host}" "${rest[@]}"; fi
                case "$*" in
                  *"--entrypoint cat"*) f="${args[${#args[@]}-1]}"; exec cat "${f//"/backups"/$host}" ;;
                  *"--entrypoint pg_restore"*) exit "${STUB_LIST_RC:-0}" ;;
                  *PG_VERSION*) printf '%b\\n' "${STUB_MAJORS-}"; [[ -z "${STUB_MARKER:-}" ]] || echo MARKER; exit 0 ;;
                esac
                exit "${STUB_RUN_RC:-0}" ;;
              compose)
                shift
                case "$*" in
                  "config --services") printf '%s\\n' postgres app backup caddy ;;
                  "config"*) printf 'name: pressroom\\nservices:\\n  postgres:\\n    volumes:\\n      - type: volume\\n        source: pressroom-pgdata\\n        target: /var/lib/postgresql\\n' ;;
                  "ps -q postgres") echo "${STUB_PG_CONTAINER-abc123}" ;;
                  "exec -T postgres"*) shift 3; in_server postgres "$*" ;;
                  *" run --rm -T admin status"*) echo "STATUS-OUTPUT-LINE"; exit 0 ;;
                  "ps --format"*) echo "${STUB_RUNNING-}" ;;
                esac
                exit 0 ;;
            esac
            exit 0
            """;
}
