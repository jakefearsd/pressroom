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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The off-host copy of Pressroom's backups (docker1 to docker2, SA-43):
 * deploy/backup/pressroom-backup-copy, run by root's cron on the host that
 * holds the backups, pushes them over ssh to deploy/backup/pressroom-backup-receive,
 * the forced command of the one key the receiving host accepts for this job.
 *
 * <p>Runs the two shipped scripts end to end with the real rsync and rrsync;
 * only ssh is a stub, which plays the forced command: it drops the options
 * and the host, and starts the receiver with SSH_ORIGINAL_COMMAND set, as
 * sshd would. A mount check passes on {@code /} (always a mountpoint) and
 * fails on a plain folder.
 */
class BackupCopyScriptTest {

    private static final Path COPY = Paths.get("../deploy/backup/pressroom-backup-copy").toAbsolutePath();
    private static final Path RECEIVE = Paths.get("../deploy/backup/pressroom-backup-receive").toAbsolutePath();
    private static final String HOST = "docker2.test";

    @TempDir Path dir;
    private Path src;
    private Path dest;
    private Path textfile;
    private Path notMounted;
    private final Map<String, String> env = new HashMap<>();

    @BeforeEach
    void layOut() throws Exception {
        src = Files.createDirectories(dir.resolve("docker1/data/backups/pressroom"));
        dest = Files.createDirectories(dir.resolve("docker2/data/backups/pressroom"));
        textfile = Files.createDirectories(dir.resolve("textfile"));
        notMounted = Files.createDirectories(dir.resolve("plain-folder"));
        ScriptRun.stub(dir.resolve("bin"), "ssh", """
                echo "ssh $*" >> "$STUB_LOG"
                while [[ $# -gt 0 && "$1" != "$STUB_HOST" ]]; do shift; done
                shift
                if [[ -n "${STUB_SHRINK:-}" && "$*" == *--sender* ]]; then
                  truncate -s 1 "$STUB_R_DEST/$STUB_SHRINK"
                fi
                SSH_ORIGINAL_COMMAND="$*" exec bash "$STUB_RECEIVE" "$STUB_R_MOUNT" "$STUB_R_DEST" "${STUB_R_KEEP:-90}"
                """);
        env.put("STUB_LOG", dir.resolve("calls.log").toString());
        env.put("STUB_HOST", HOST);
        env.put("STUB_RECEIVE", RECEIVE.toString());
        env.put("STUB_R_MOUNT", "/");
        env.put("STUB_R_DEST", dest.toString());
        env.put("PRESSROOM_BACKUP_COPY_SRC", src.toString());
        env.put("PRESSROOM_BACKUP_COPY_MOUNT", "/");
        env.put("PRESSROOM_BACKUP_COPY_REMOTE", "jakefear@" + HOST);
        env.put("PRESSROOM_BACKUP_COPY_SSH", "ssh -o BatchMode=yes");
        env.put("PRESSROOM_BACKUP_COPY_LOCK", dir.resolve("copy.lock").toString());
        env.put("TEXTFILE_DIR", textfile.toString());
    }

    private ScriptRun.Result copy() throws Exception {
        return ScriptRun.run(dir, dir.resolve("bin"), env, COPY);
    }

    private Path backup(String name, String body, Instant mtime) throws Exception {
        Path f = Files.writeString(src.resolve(name), body);
        Files.setLastModifiedTime(f, FileTime.from(mtime));
        return f;
    }

    private Map<String, String> metrics() throws Exception {
        Map<String, String> values = new HashMap<>();
        for (String line : Files.readAllLines(textfile.resolve("pressroom_backup_copy.prom"))) {
            if (!line.startsWith("#") && !line.isBlank()) {
                String[] kv = line.split(" ");
                values.put(kv[0], kv[1]);
            }
        }
        return values;
    }

    private String perms(Path p) throws Exception {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p));
    }

    private long count(Path d) throws Exception {
        try (Stream<Path> s = Files.list(d)) {
            return s.count();
        }
    }

    @Test
    void copiesTheDumpsAndArchivesPrivatelyAndReportsThem() throws Exception {
        Instant newest = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        backup("pressroom-20261206T030000Z.dump", "older dump", newest.minus(1, ChronoUnit.DAYS));
        backup("volumes-20261206T030000Z.tar.gz", "older media", newest.minus(1, ChronoUnit.DAYS));
        backup("pressroom-20261207T030000Z.dump", "newest dump", newest);
        backup("volumes-20261207T030000Z.tar.gz", "newest media", newest);
        backup("pressroom-20261208T030000Z.dump.tmp", "still being written", newest);
        backup("notes.txt", "not a backup", newest);

        ScriptRun.Result r = copy();

        assertEquals(0, r.exit(), r.out());
        assertEquals(4, count(dest), "dumps and archives only: no .tmp, nothing else");
        assertEquals("newest dump", Files.readString(dest.resolve("pressroom-20261207T030000Z.dump")));
        assertEquals("rw-------", perms(dest.resolve("volumes-20261207T030000Z.tar.gz")), "the dumps hold password hashes");
        assertEquals("rwx------", perms(dest));
        Map<String, String> m = metrics();
        assertEquals("1", m.get("pressroom_backup_copy_last_run_success"));
        assertEquals("4", m.get("pressroom_backup_copy_files"));
        assertEquals(String.valueOf("older dumpolder medianewest dumpnewest media".length()), m.get("pressroom_backup_copy_bytes"));
        assertEquals(String.valueOf(newest.getEpochSecond()), m.get("pressroom_backup_copy_newest_dump_timestamp_seconds"));
        assertEquals(m.get("pressroom_backup_copy_last_run_timestamp_seconds"),
                m.get("pressroom_backup_copy_last_success_timestamp_seconds"));
        assertEquals(6, m.size(), "exactly the six gauges: " + m);
        assertEquals("rw-r--r--", perms(textfile.resolve("pressroom_backup_copy.prom")), "node_exporter reads it");
        assertTrue(r.out().contains("Pressroom backup copy complete"), r.out());
    }

    /**
     * The roles file (pressroom-globals-*.sql) is a backup like the dump: a
     * restore into a fresh cluster needs it, and it holds password hashes. It
     * is copied privately, verified by size, counted, and pruned by the
     * receiver on its own schedule; it is not a dump, so it never sets the
     * newest-dump gauge.
     */
    @Test
    void theRolesFileIsCopiedPrivatelyVerifiedCountedAndPrunedLikeTheDumps() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant dumpTime = now.minus(3, ChronoUnit.HOURS);
        backup("pressroom-20261207T030000Z.dump", "dump", dumpTime);
        backup("pressroom-globals-20261207T030000Z.sql", "CREATE ROLE grafana_ro;", now);
        Path ancient = Files.writeString(dest.resolve("pressroom-globals-20260801T030000Z.sql"), "old");
        Files.setLastModifiedTime(ancient, FileTime.from(now.minus(120, ChronoUnit.DAYS)));

        ScriptRun.Result r = copy();

        assertEquals(0, r.exit(), r.out());
        assertEquals("CREATE ROLE grafana_ro;", Files.readString(dest.resolve("pressroom-globals-20261207T030000Z.sql")));
        assertEquals("rw-------", perms(dest.resolve("pressroom-globals-20261207T030000Z.sql")));
        assertFalse(Files.exists(ancient), "older than 90 days: pruned by the receiver");
        Map<String, String> m = metrics();
        assertEquals("2", m.get("pressroom_backup_copy_files"), "the dump and the roles file");
        assertEquals(String.valueOf("dump".length() + "CREATE ROLE grafana_ro;".length()), m.get("pressroom_backup_copy_bytes"));
        assertEquals(String.valueOf(dumpTime.getEpochSecond()), m.get("pressroom_backup_copy_newest_dump_timestamp_seconds"));
    }

    @Test
    void aRolesFileWhoseCopyDiffersInSizeFails() throws Exception {
        backup("pressroom-20261207T030000Z.dump", "dump", Instant.now());
        backup("pressroom-globals-20261207T030000Z.sql", "CREATE ROLE grafana_ro;", Instant.now());
        env.put("STUB_SHRINK", "pressroom-globals-20261207T030000Z.sql");

        ScriptRun.Result r = copy();

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("pressroom-globals-20261207T030000Z.sql") && r.out().contains("bytes"), r.out());
    }

    @Test
    void aMissingDiskOnThisHostFailsLoudlyAndWritesNothing() throws Exception {
        backup("pressroom-20261207T030000Z.dump", "dump", Instant.now());
        assertEquals(0, copy().exit());
        String lastSuccess = metrics().get("pressroom_backup_copy_last_success_timestamp_seconds");
        Files.delete(dest.resolve("pressroom-20261207T030000Z.dump"));

        env.put("PRESSROOM_BACKUP_COPY_MOUNT", notMounted.toString());
        ScriptRun.Result r = copy();

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("FAILED") && r.out().contains("not a mounted filesystem"), r.out());
        assertEquals(0, count(dest), "nothing copied");
        assertEquals("0", metrics().get("pressroom_backup_copy_last_run_success"));
        assertEquals(lastSuccess, metrics().get("pressroom_backup_copy_last_success_timestamp_seconds"),
                "the last success is kept, so staleness is measured from it");
    }

    @Test
    void aMissingDiskOnTheReceivingHostFailsLoudlyAndWritesNothing() throws Exception {
        backup("pressroom-20261207T030000Z.dump", "dump", Instant.now());
        env.put("STUB_R_MOUNT", notMounted.toString());

        ScriptRun.Result r = copy();

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("not a mounted filesystem"), "the receiver says why: " + r.out());
        assertEquals(0, count(dest));
        assertEquals("0", metrics().get("pressroom_backup_copy_last_run_success"));
    }

    @Test
    void noDumpToCopyIsAFailure() throws Exception {
        backup("volumes-20261207T030000Z.tar.gz", "media only", Instant.now());

        ScriptRun.Result r = copy();

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("no pressroom-*.dump"), r.out());
        assertEquals("0", metrics().get("pressroom_backup_copy_last_run_success"));
    }

    @Test
    void aCopyWhoseSizeDiffersFails() throws Exception {
        backup("pressroom-20261207T030000Z.dump", "a dump of some length", Instant.now());
        env.put("STUB_SHRINK", "pressroom-20261207T030000Z.dump");

        ScriptRun.Result r = copy();

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("pressroom-20261207T030000Z.dump") && r.out().contains("bytes"), r.out());
        assertEquals("0", metrics().get("pressroom_backup_copy_last_run_success"));
    }

    /**
     * The receiver keeps its own history (90 days) whatever the sender's
     * retention (14): a dump the sender has rotated out stays, and only the
     * receiver's own pruning removes one.
     */
    @Test
    void theReceiverKeepsItsOwnHistoryAndPrunesOnItsOwnSchedule() throws Exception {
        Instant now = Instant.now();
        backup("pressroom-20261201T030000Z.dump", "rotated out on the sender", now.minus(6, ChronoUnit.DAYS));
        assertEquals(0, copy().exit());
        Files.delete(src.resolve("pressroom-20261201T030000Z.dump"));
        Path ancient = Files.writeString(dest.resolve("pressroom-20260801T030000Z.dump"), "old");
        Files.setLastModifiedTime(ancient, FileTime.from(now.minus(120, ChronoUnit.DAYS)));
        backup("pressroom-20261207T030000Z.dump", "today", now);

        ScriptRun.Result r = copy();

        assertEquals(0, r.exit(), r.out());
        assertTrue(Files.exists(dest.resolve("pressroom-20261201T030000Z.dump")), "the receiver's history stays");
        assertFalse(Files.exists(ancient), "older than 90 days: pruned by the receiver");
        assertEquals("2", metrics().get("pressroom_backup_copy_files"));
    }

    @Test
    void theReceiverRunsNothingButRsyncAndNeverDeletesForTheSender() throws Exception {
        Files.writeString(dest.resolve("pressroom-20261207T030000Z.dump"), "kept");
        for (String command : new String[] {"", "sh -c 'rm -rf /'", "cat /etc/passwd",
                "rsync --server -logDtpre.iLsfxCIvu --delete . ."}) {
            ProcessBuilder pb = new ProcessBuilder("bash", RECEIVE.toString(), "/", dest.toString(), "90")
                    .redirectErrorStream(true);
            pb.environment().put("SSH_ORIGINAL_COMMAND", command);
            Process p = pb.start();
            p.getOutputStream().close();
            String out = new String(p.getInputStream().readAllBytes());
            assertTrue(p.waitFor() != 0, "refused: [" + command + "] " + out);
        }
        assertEquals("kept", Files.readString(dest.resolve("pressroom-20261207T030000Z.dump")));
    }

    @Test
    void theScriptsShipWithTheirMetricNamesAndCheckBothMounts() throws Exception {
        String copy = Files.readString(COPY);
        Matcher names = Pattern.compile("(?m)^pressroom_backup_copy_[a-z_]+").matcher(copy);
        java.util.Set<String> found = new java.util.TreeSet<>();
        while (names.find()) {
            found.add(names.group());
        }
        assertEquals(java.util.Set.of("pressroom_backup_copy_bytes", "pressroom_backup_copy_files",
                "pressroom_backup_copy_last_run_success", "pressroom_backup_copy_last_run_timestamp_seconds",
                "pressroom_backup_copy_last_success_timestamp_seconds",
                "pressroom_backup_copy_newest_dump_timestamp_seconds"), found, "SA-43 names these");
        assertTrue(copy.contains("mountpoint -q"), "the sender checks its own disk");
        assertTrue(Files.readString(RECEIVE).contains("mountpoint -q"), "the receiver checks its own disk");
    }
}
