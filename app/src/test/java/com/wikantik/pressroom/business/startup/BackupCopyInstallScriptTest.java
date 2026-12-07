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
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * deploy/backup/install-backup-copy.sh puts the off-host copy (SA-43) on its
 * two hosts from this repository, so nothing is hand-installed: the sender
 * (root's cron, the key, the backup folder) and the receiver (the forced
 * command and the one authorized_keys line). It runs as root on a host; here
 * PRESSROOM_INSTALL_ROOT moves every path it writes under a temporary folder
 * and ssh-keygen and ssh-keyscan are stubs. A mount check passes on {@code /}
 * and fails on a plain folder.
 */
class BackupCopyInstallScriptTest {

    private static final Path INSTALL = Paths.get("../deploy/backup/install-backup-copy.sh").toAbsolutePath();
    private static final String PUBKEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIFakeKeyForTests pressroom-backup-copy@docker1";

    @TempDir Path dir;
    private Path root;
    private final Map<String, String> env = new HashMap<>();

    @BeforeEach
    void stubs() throws Exception {
        root = Files.createDirectories(dir.resolve("root"));
        ScriptRun.stub(dir.resolve("bin"), "ssh-keygen", """
                echo "ssh-keygen $*" >> "$STUB_LOG"
                while [[ $# -gt 0 ]]; do
                  if [[ "$1" == "-f" ]]; then echo PRIVATE > "$2"; echo "%s" > "$2.pub"; fi
                  shift
                done
                """.formatted(PUBKEY));
        ScriptRun.stub(dir.resolve("bin"), "ssh-keyscan", """
                echo "ssh-keyscan $*" >> "$STUB_LOG"
                echo "${*: -1} ssh-ed25519 AAAAHOSTKEY"
                """);
        env.put("STUB_LOG", dir.resolve("calls.log").toString());
        env.put("PRESSROOM_INSTALL_ROOT", root.toString());
    }

    private ScriptRun.Result install(String... args) throws Exception {
        return ScriptRun.run(dir, dir.resolve("bin"), env, INSTALL, args);
    }

    private Path under(String absolute) {
        return root.resolve(absolute.substring(1));
    }

    private String perms(Path p) throws Exception {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p));
    }

    @Test
    void theSenderGetsTheScriptTheKeyThePinnedHostKeyTheFolderAndAnHourlyCron() throws Exception {
        ScriptRun.Result r = install("sender", "--remote", "jakefear@docker2.lan", "--mount", "/",
                "--backup-dir", "/data/backups/pressroom");

        assertEquals(0, r.exit(), r.out());
        assertTrue(Files.isExecutable(under("/usr/local/sbin/pressroom-backup-copy")));
        assertEquals(Files.readString(Paths.get("../deploy/backup/pressroom-backup-copy")),
                Files.readString(under("/usr/local/sbin/pressroom-backup-copy")), "the repository's script, as it is");
        assertEquals("rwx------", perms(under("/data/backups/pressroom")), "the dumps hold password hashes");
        assertEquals("PRIVATE\n", Files.readString(under("/root/.ssh/pressroom-backup-copy")));
        assertEquals(PUBKEY + "\n", Files.readString(under("/etc/pressroom-backup-copy.pub")),
                "the public half where the receiver's install can read it");
        assertTrue(Files.readString(under("/root/.ssh/pressroom-backup-copy.known_hosts")).contains("docker2.lan ssh-ed25519"),
                "the receiving host's key, pinned");
        String cron = Files.readString(under("/etc/cron.d/pressroom-backup-copy"));
        assertTrue(cron.contains("PRESSROOM_BACKUP_COPY_REMOTE=jakefear@docker2.lan"), cron);
        assertTrue(cron.contains("PRESSROOM_BACKUP_COPY_SRC=/data/backups/pressroom"), cron);
        assertTrue(cron.contains("PRESSROOM_BACKUP_COPY_MOUNT=/"), cron);
        assertTrue(cron.lines().anyMatch(l -> l.matches("\\d+ \\* \\* \\* \\* root /usr/local/sbin/pressroom-backup-copy .*logger.*")),
                "hourly, as root, into syslog: " + cron);
        assertTrue(r.out().contains(PUBKEY), "prints the key for the receiver: " + r.out());
    }

    @Test
    void aSecondSenderInstallKeepsTheKeyAndTheFolder() throws Exception {
        assertEquals(0, install("sender", "--remote", "jakefear@docker2.lan", "--mount", "/",
                "--backup-dir", "/data/backups/pressroom").exit());
        Files.writeString(under("/data/backups/pressroom/pressroom-20261207T030000Z.dump"), "dump");
        Files.writeString(dir.resolve("calls.log"), "");

        ScriptRun.Result r = install("sender", "--remote", "jakefear@docker2.lan", "--mount", "/",
                "--backup-dir", "/data/backups/pressroom");

        assertEquals(0, r.exit(), r.out());
        assertFalse(Files.readString(dir.resolve("calls.log")).contains("ssh-keygen"), "an existing key is kept");
        assertTrue(Files.exists(under("/data/backups/pressroom/pressroom-20261207T030000Z.dump")));
    }

    @Test
    void noInstallWritesOntoADiskThatIsNotMounted() throws Exception {
        Path plain = Files.createDirectories(dir.resolve("plain"));
        ScriptRun.Result sender = install("sender", "--remote", "jakefear@docker2.lan", "--mount", plain.toString(),
                "--backup-dir", "/data/backups/pressroom");
        assertEquals(1, sender.exit(), sender.out());
        assertTrue(sender.out().contains("not a mounted filesystem"), sender.out());
        assertFalse(Files.exists(under("/data/backups/pressroom")), "the folder is not created");
        assertFalse(Files.exists(under("/etc/cron.d/pressroom-backup-copy")));

        ScriptRun.Result receiver = install("receiver", "--user", "jakefear", "--home", "/home/jakefear",
                "--from", "192.168.5.51", "--pubkey", PUBKEY, "--mount", plain.toString(),
                "--dest", "/data/backups/pressroom");
        assertEquals(1, receiver.exit(), receiver.out());
        assertFalse(Files.exists(under("/home/jakefear/.ssh/authorized_keys")));
    }

    @Test
    void theReceiverAcceptsTheOneKeyForTheOneCommandFromTheOneHost() throws Exception {
        Path ssh = Files.createDirectories(under("/home/jakefear/.ssh"));
        Files.writeString(ssh.resolve("authorized_keys"), "ssh-ed25519 AAAAOWNER jake@laptop\n"
                + "restrict,command=\"/old\" " + PUBKEY + "\n");

        ScriptRun.Result r = install("receiver", "--user", "jakefear", "--home", "/home/jakefear",
                "--from", "192.168.5.51", "--pubkey", PUBKEY, "--mount", "/", "--dest", "/data/backups/pressroom");

        assertEquals(0, r.exit(), r.out());
        assertTrue(Files.isExecutable(under("/usr/local/sbin/pressroom-backup-receive")));
        assertEquals("rwx------", perms(under("/data/backups/pressroom")));
        List<String> keys = Files.readAllLines(ssh.resolve("authorized_keys"));
        assertEquals(List.of("ssh-ed25519 AAAAOWNER jake@laptop",
                "restrict,from=\"192.168.5.51\",command=\"/usr/local/sbin/pressroom-backup-receive / /data/backups/pressroom 90\" "
                        + PUBKEY), keys, "the owner's key kept, this key's old line replaced");
        assertEquals("rw-------", perms(ssh.resolve("authorized_keys")));
    }

    @Test
    void theReceiverRefusesAKeyThatIsNotOneLineOfEd25519() throws Exception {
        for (String bad : List.of("", "ssh-rsa AAAA x", PUBKEY + "\nssh-ed25519 AAAAOTHER y", "command=\"x\" " + PUBKEY)) {
            ScriptRun.Result r = install("receiver", "--user", "jakefear", "--home", "/home/jakefear",
                    "--from", "192.168.5.51", "--pubkey", bad, "--mount", "/", "--dest", "/data/backups/pressroom");
            assertEquals(1, r.exit(), bad + ": " + r.out());
        }
        assertFalse(Files.exists(under("/home/jakefear/.ssh/authorized_keys")));
    }
}
