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

import java.nio.file.Path;
import java.nio.file.Paths;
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
 * bin/install-backup-copy.sh, run from a checkout, installs the off-host
 * copy (SA-43) on both hosts with deploy/backup/install-backup-copy.sh:
 * the sender first (it makes the key), then the receiver with that key and
 * the sender's address, then one copy at once to prove the pair. ssh and scp
 * are stubs that record their calls and answer the reads.
 */
class BackupCopyHostsScriptTest {

    private static final Path SCRIPT = Paths.get("../bin/install-backup-copy.sh").toAbsolutePath();
    private static final String PUBKEY = "ssh-ed25519 AAAAKEY pressroom-backup-copy@docker1";

    @TempDir Path dir;
    private final Map<String, String> env = new HashMap<>();

    @BeforeEach
    void stubs() throws Exception {
        ScriptRun.stub(dir.resolve("bin"), "ssh", """
                echo "ssh $*" >> "$STUB_LOG"
                case "$*" in
                  *"cat /etc/pressroom-backup-copy.pub"*) echo "%s" ;;
                  *"hostname -I"*) echo "192.168.5.51" ;;
                  *"id -un"*) echo "jakefear" ;;
                  *"printenv HOME"*) echo "/home/jakefear" ;;
                  *"install-backup-copy.sh receiver"*) exit "${STUB_RECEIVER_RC:-0}" ;;
                esac
                exit 0
                """.formatted(PUBKEY));
        ScriptRun.stub(dir.resolve("bin"), "scp", "echo \"scp $*\" >> \"$STUB_LOG\"\n");
        env.put("STUB_LOG", dir.resolve("calls.log").toString());
    }

    private List<String> calls() throws Exception {
        return ScriptRun.log(dir.resolve("calls.log")).lines().toList();
    }

    private int indexOf(List<String> calls, String needle) {
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).contains(needle)) {
                return i;
            }
        }
        throw new AssertionError("no call with " + needle + ": " + calls);
    }

    @Test
    void installsTheSenderThenTheReceiverWithItsKeyThenCopiesOnce() throws Exception {
        ScriptRun.Result r = ScriptRun.run(dir, dir.resolve("bin"), env, SCRIPT);

        assertEquals(0, r.exit(), r.out());
        List<String> calls = calls();
        String sender = calls.get(indexOf(calls, "install-backup-copy.sh sender"));
        String receiver = calls.get(indexOf(calls, "install-backup-copy.sh receiver"));
        assertTrue(sender.startsWith("ssh -t docker1 sudo bash "), sender);
        assertTrue(sender.contains("--remote jakefear@docker2.lan"), sender);
        assertTrue(receiver.startsWith("ssh -t docker2 sudo bash "), receiver);
        assertTrue(receiver.contains("--user jakefear") && receiver.contains("--home /home/jakefear"), receiver);
        assertTrue(receiver.contains("--from 192.168.5.51"), receiver);
        assertTrue(receiver.contains("--pubkey " + PUBKEY.replace(" ", "\\ "))
                || receiver.contains("--pubkey '" + PUBKEY + "'"), "the key, quoted for the remote shell: " + receiver);
        assertTrue(indexOf(calls, "sender") < indexOf(calls, "cat /etc/pressroom-backup-copy.pub"));
        assertTrue(indexOf(calls, "cat /etc/pressroom-backup-copy.pub") < indexOf(calls, "receiver"));
        int first = indexOf(calls, "/usr/local/sbin/pressroom-backup-copy");
        assertTrue(first > indexOf(calls, "receiver"), "the proving copy comes last");
        assertTrue(calls.get(first).startsWith("ssh -t docker1 sudo "), calls.get(first));
        assertTrue(calls.get(first).contains("PRESSROOM_BACKUP_COPY_REMOTE=jakefear@docker2.lan"), calls.get(first));
        assertTrue(calls.stream().filter(c -> c.startsWith("scp ")).count() >= 2, "the scripts reach both hosts: " + calls);
    }

    @Test
    void aFailedReceiverInstallStopsBeforeTheCopy() throws Exception {
        env.put("STUB_RECEIVER_RC", "1");

        ScriptRun.Result r = ScriptRun.run(dir, dir.resolve("bin"), env, SCRIPT);

        assertEquals(1, r.exit(), r.out());
        assertFalse(calls().stream().anyMatch(c -> c.contains("/usr/local/sbin/pressroom-backup-copy")), String.valueOf(calls()));
    }
}
