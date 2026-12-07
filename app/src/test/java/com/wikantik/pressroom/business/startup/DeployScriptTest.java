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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the shipped deploy/deploy.sh against a stub `docker` on PATH (no
 * daemon involved): the stub succeeds at everything, answers
 * `compose ... run --rm -T admin status` with $STUB_STATUS_RC, and records
 * every call. Spec acceptance criterion 7.
 */
class DeployScriptTest {

    private static final Path DEPLOY = Paths.get("../deploy/deploy.sh").toAbsolutePath();

    @TempDir Path dir;


    private record Result(int exit, String out, String calls) {}

    private Result deploy(int statusRc, String... args) throws Exception {
        Path bin = Files.createDirectories(dir.resolve("bin"));
        Path stub = bin.resolve("docker");
        Files.writeString(stub, """
                #!/bin/bash
                echo "$*" >> "$STUB_LOG"
                echo "compose-file: ${COMPOSE_FILE-unset}" >> "$STUB_LOG"
                case "$*" in
                  "volume ls"*) exit 0 ;;
                  *" run --rm -T admin status"*) echo "STATUS-OUTPUT-LINE"; exit "$STUB_STATUS_RC" ;;
                  "compose ps --format {{.Image}} app") echo "${STUB_RUNNING-}"; exit 0 ;;
                  "image ls --format {{.Tag}} "*-caddy) printf '%s' "${STUB_CADDY_TAGS-}"; exit 0 ;;
                  "image ls --format {{.Tag}} "*) printf '%s' "${STUB_APP_TAGS-}"; exit 0 ;;
                  "image rm "*) exit "${STUB_RM_RC:-0}" ;;
                esac
                exit 0
                """);
        stub.toFile().setExecutable(true);
        Files.writeString(dir.resolve("docker-compose.prod.yml"), "");
        if (!Files.exists(dir.resolve(".env"))) {
            Files.writeString(dir.resolve(".env"), "");
        }
        ProcessBuilder pb = new ProcessBuilder(command(args)).directory(dir.toFile())
                .redirectErrorStream(true);
        pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        pb.environment().put("STUB_LOG", dir.resolve("calls.log").toString());
        pb.environment().put("STUB_STATUS_RC", String.valueOf(statusRc));
        pb.environment().remove("COMPOSE_FILE");
        pb.environment().putAll(inherited);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "deploy.sh hung");
        Path calls = dir.resolve("calls.log");
        return new Result(p.exitValue(), out, Files.exists(calls) ? Files.readString(calls) : "");
    }

    /** An environment variable for the deploy.sh process itself, as upgrade.sh might leave one. */
    private final Map<String, String> inherited = new HashMap<>();

    private static List<String> command(String... args) {
        List<String> command = new ArrayList<>(List.of("bash", DEPLOY.toString()));
        command.addAll(List.of(args));
        return command;
    }

    private static final String CORE = "docker-compose.prod.yml";

    /** The COMPOSE_FILE each {@code docker compose} call saw (the stub logs it after each call). */
    private static Set<String> composeFiles(String calls) {
        List<String> lines = calls.lines().toList();
        Set<String> seen = new TreeSet<>();
        for (int i = 0; i + 1 < lines.size(); i++) {
            if (lines.get(i).startsWith("compose ")) {
                seen.add(lines.get(i + 1).replaceFirst("^compose-file: ", ""));
            }
        }
        assertFalse(seen.isEmpty(), "no compose call: " + calls);
        return seen;
    }

    /**
     * The host deploys the files COMPOSE_FILE in .env names, which plain
     * {@code docker compose} reads by itself. A .env without the line gets
     * the core file, once, so the operator's own commands see the same file,
     * and every compose call deploy.sh makes uses that setting. (0.8.5 to
     * 0.16.6 added the back-office add-on too; Umami and listmonk now run in
     * the back-office suite.)
     */
    @Test
    void deployAddsTheComposeFileSettingOnceAndUsesIt() throws Exception {
        Path env = dir.resolve(".env");
        Files.writeString(env, "IMAGE_VERSION=0.8.4\n");

        Result first = deploy(0);
        Result second = deploy(0);

        assertEquals(0, first.exit(), first.out());
        List<String> lines = Files.readAllLines(env, StandardCharsets.UTF_8);
        assertEquals(List.of("COMPOSE_FILE=" + CORE), lines.stream().filter(l -> l.startsWith("COMPOSE_FILE")).toList());
        assertTrue(first.out().contains("COMPOSE_FILE"), "the operator is told: " + first.out());
        assertFalse(first.calls().contains(" -f "), "no -f: the setting chooses the files: " + first.calls());
        assertEquals(Set.of(CORE), composeFiles(first.calls()), first.calls());
        assertEquals(0, second.exit(), second.out());
        assertEquals(lines, Files.readAllLines(env, StandardCharsets.UTF_8), "a second deploy keeps it");
    }

    /** deploy.sh deploys what .env says. */
    @Test
    void anExistingComposeFileSettingIsKept() throws Exception {
        Files.writeString(dir.resolve("docker-compose.override.yml"), "");
        Files.writeString(dir.resolve(".env"),
                "IMAGE_VERSION=0.8.5\nCOMPOSE_FILE=docker-compose.prod.yml:docker-compose.override.yml\n");

        Result r = deploy(0);

        assertEquals(0, r.exit(), r.out());
        assertEquals(Set.of("docker-compose.prod.yml:docker-compose.override.yml"), composeFiles(r.calls()),
                r.calls());
    }

    /**
     * A host still running Umami and listmonk from the 0.16.6 add-on must
     * cut over to the back-office suite first: the add-on's one-shots and
     * backup scripts are no longer in the image, so deploying it would leave
     * them failing. Stop before anything is pulled or started (even with the
     * old add-on file still lying in the directory), and say what to do.
     */
    @Test
    void theRetiredAddOnInComposeFileStopsTheDeploy() throws Exception {
        Files.writeString(dir.resolve("docker-compose.backoffice.yml"), "services: {}\n");
        String before = "IMAGE_VERSION=0.16.6\nCOMPOSE_FILE=docker-compose.prod.yml:docker-compose.backoffice.yml\n";
        Files.writeString(dir.resolve(".env"), before);

        Result r = deploy(0);

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("docker-compose.backoffice.yml"), r.out());
        assertTrue(r.out().contains("SimpleAgilityBackOfficeSuite"), "points at the cutover: " + r.out());
        assertEquals(before, Files.readString(dir.resolve(".env")), ".env untouched");
        assertFalse(r.calls().contains(" pull"), r.calls());
        assertFalse(r.calls().contains(" up -d"), r.calls());
    }

    /**
     * Umami's and listmonk's secrets (Pressroom's Umami account, their
     * database servers) belong to the back-office suite now: deploy.sh
     * generates none of them and probes no back-office volume.
     */
    @Test
    void deployGeneratesNoBackOfficeSecret() throws Exception {
        Path env = dir.resolve(".env");
        String before = "IMAGE_VERSION=0.16.7\nCOMPOSE_FILE=docker-compose.prod.yml\n";
        Files.writeString(env, before);

        Result r = deploy(0);

        assertEquals(0, r.exit(), r.out());
        assertEquals(before, Files.readString(env), "nothing appended");
        assertFalse(r.out().contains("Generated"), r.out());
        assertFalse(r.calls().contains("volume ls"), r.calls());
    }

    /** .env decides, not whatever COMPOSE_FILE the calling shell (or upgrade.sh) exported. */
    @Test
    void anInheritedComposeFileDoesNotOverrideEnv() throws Exception {
        Files.writeString(dir.resolve(".env"), "IMAGE_VERSION=0.8.4\n");
        inherited.put("COMPOSE_FILE", "docker-compose.prod.yml");

        Result r = deploy(0);

        assertEquals(0, r.exit(), r.out());
        assertEquals(Set.of(CORE), composeFiles(r.calls()), r.calls());
    }

    @Test
    void aComposeFileThatIsNotHereStopsTheDeploy() throws Exception {
        Files.writeString(dir.resolve(".env"), "IMAGE_VERSION=0.8.5\nCOMPOSE_FILE=docker-compose.prod.yml:gone.yml\n");

        Result r = deploy(0);

        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("gone.yml"), r.out());
        assertFalse(r.calls().contains(" up -d"), r.calls());
    }

    @Test
    void pullsBeforeStarting() throws Exception {
        Result r = deploy(0);
        assertEquals(0, r.exit(), r.out());
        assertTrue(r.calls().contains("compose pull\n"), r.calls());
        assertTrue(r.calls().indexOf(" pull") < r.calls().indexOf(" up -d"), r.calls());
    }

    /** For images built on this host (the cutover rehearsal), which no registry holds. */
    @Test
    void noPullStartsWhatIsAlreadyHere() throws Exception {
        Result r = deploy(0, "--no-pull");
        assertEquals(0, r.exit(), r.out());
        assertFalse(r.calls().contains(" pull"), r.calls());
        assertTrue(r.calls().contains(" up -d"), r.calls());
    }

    @Test
    void noAdminYetPrintsTheCreateCommandAndStillSucceeds() throws Exception {
        Result r = deploy(3);
        assertEquals(0, r.exit(), r.out());
        assertTrue(r.out().contains(
                "docker compose run --rm admin create --username NAME --email ADDRESS"),
                r.out());
        assertTrue(r.calls().contains("compose run --rm -T admin status"), r.calls());
        // The tool's own text would repeat the create command: only deploy.sh's hint shows.
        assertFalse(r.out().contains("STATUS-OUTPUT-LINE"), r.out());
    }

    @Test
    void anExistingAdminPrintsNoHint() throws Exception {
        Result r = deploy(0);
        assertEquals(0, r.exit(), r.out());
        assertFalse(r.out().contains("admin create"), r.out());
        assertTrue(r.out().contains("  STATUS-OUTPUT-LINE"), "status output, indented: " + r.out());
    }

    @Test
    void aFailedCheckWarnsButDoesNotFailTheDeploy() throws Exception {
        Result r = deploy(1);
        assertEquals(0, r.exit(), r.out());
        assertTrue(r.out().contains("warning: could not check for an admin account"), r.out());
        assertTrue(r.out().contains("STATUS-OUTPUT-LINE"), "the failure's output should be shown: " + r.out());
    }

    /**
     * env.example ships {@code changeme-...} placeholders for every secret,
     * and they satisfy compose's {@code ${VAR:?}} checks, so a .env copied
     * without editing would start a stack whose database password is in the
     * public repository. deploy.sh refuses before touching anything, names
     * each offending variable, and never prints a value.
     */
    @Test
    void aPlaceholderSecretIsRefusedBeforeAnythingRuns() throws Exception {
        Path env = dir.resolve(".env");
        String original = """
                IMAGE_VERSION=0.6.1
                # VHOST_DNS_API_TOKEN=changeme-cloudflare-api-token
                POSTGRES_PASSWORD=changeme-generate-a-real-secret
                VHOST_DNS_API_TOKEN="changeme-cloudflare-api-token"
                PRESSROOM_ANALYTICS_UMAMI_PASSWORD=a-real-one
                """;
        Files.writeString(env, original);

        Result r = deploy(0);
        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("POSTGRES_PASSWORD"), r.out());
        assertTrue(r.out().contains("    VHOST_DNS_API_TOKEN"), "a quoted placeholder too: " + r.out());
        assertEquals(1, r.out().split("VHOST_DNS_API_TOKEN", -1).length - 1,
                "the commented-out line is not a setting, so it is named once: " + r.out());
        assertFalse(r.out().contains("PRESSROOM_ANALYTICS_UMAMI_PASSWORD"), r.out());
        assertFalse(r.out().contains("generate-a-real-secret"), "values are never printed: " + r.out());
        assertEquals("", r.calls(), "nothing pulled or started");
        assertEquals(original, Files.readString(env), ".env untouched (no password generated)");
    }

    /**
     * BACKUP_HOST_DIR (the backup folder, on a disk other than the database's)
     * is never created by anything: a folder that is not there means the disk
     * is not mounted, and creating it would put the backups back on the
     * system disk. deploy.sh names the problem before anything is pulled or
     * started; compose's create_host_path false is the guard on a reboot.
     */
    @Test
    void aBackupFolderThatIsNotThereIsRefusedAndNeverCreated() throws Exception {
        Path missing = dir.resolve("data/backups/pressroom");
        Files.writeString(dir.resolve(".env"), "IMAGE_VERSION=0.21.3\nBACKUP_HOST_DIR=" + missing + "\n");
        Result r = deploy(0);
        assertEquals(1, r.exit(), r.out());
        assertTrue(r.out().contains("BACKUP_HOST_DIR"), r.out());
        assertTrue(r.out().contains(missing.toString()), r.out());
        assertEquals("", r.calls(), "nothing pulled or started");
        assertFalse(Files.exists(missing), "deploy.sh never creates the folder");
        assertFalse(Files.exists(dir.resolve("data")), "nor any parent of it");
    }

    @Test
    void aBackupFolderMustBeAnAbsoluteDirectory() throws Exception {
        Files.writeString(dir.resolve("afile"), "x");
        for (String value : List.of("backups", dir.resolve("afile").toString(), "\"\"")) {
            Files.writeString(dir.resolve(".env"), "IMAGE_VERSION=0.21.3\nBACKUP_HOST_DIR=" + value + "\n");
            Result r = deploy(0);
            assertEquals(1, r.exit(), value + ": " + r.out());
            assertTrue(r.out().contains("BACKUP_HOST_DIR"), r.out());
            assertEquals("", r.calls(), value);
            Files.deleteIfExists(dir.resolve("calls.log"));
        }
    }

    @Test
    void anExistingBackupFolderDeploys() throws Exception {
        Path folder = Files.createDirectories(dir.resolve("data/backups/pressroom"));
        Files.writeString(dir.resolve(".env"), "IMAGE_VERSION=0.21.3\nBACKUP_HOST_DIR=\"" + folder + "\"\n");
        Result r = deploy(0);
        assertEquals(0, r.exit(), r.out());
        assertTrue(r.calls().contains("compose up -d"), r.calls());
    }

    @Test
    void aValueThatMerelyContainsChangemeIsAccepted() throws Exception {
        Files.writeString(dir.resolve(".env"), "POSTGRES_PASSWORD=x-changeme-x\nIMAGE_VERSION=0.16.7\n");
        Result r = deploy(0);
        assertEquals(0, r.exit(), r.out());
    }

    private static final String APP = "ghcr.io/jakefearsd/pressroom";
    private static final String CADDY = "ghcr.io/jakefearsd/pressroom-caddy";

    /** Releases on the host, out of order, with tags no release has; 0.10.1 runs. */
    private void releasesOnTheHost() {
        String tags = "0.9.9\n0.10.1\n<none>\n0.8.0\nlatest\n0.10.0\n0.9.10\n";
        inherited.put("STUB_RUNNING", APP + ":0.10.1");
        inherited.put("STUB_APP_TAGS", tags);
        inherited.put("STUB_CADDY_TAGS", tags);
    }

    /** The {@code image rm} calls, in order. */
    private static List<String> removed(String calls) {
        return calls.lines().filter(l -> l.startsWith("image rm ")).map(l -> l.substring(9)).toList();
    }

    /**
     * Every deploy keeps the release the app runs and the two releases before
     * it (by version, not by spelling: 0.9.10 is after 0.9.9), for both
     * images, and removes the older ones, then the dangling images. Only
     * after the app is healthy, and only release tags of Pressroom's own
     * images: other stacks share the host.
     */
    @Test
    void keepsTheRunningReleaseAndTheTwoBeforeItAndRemovesTheRest() throws Exception {
        releasesOnTheHost();

        Result r = deploy(0);

        assertEquals(0, r.exit(), r.out());
        assertEquals(List.of(APP + ":0.8.0", APP + ":0.9.9", CADDY + ":0.8.0", CADDY + ":0.9.9"),
                removed(r.calls()), r.calls());
        assertTrue(r.calls().contains("image prune -f\n"), r.calls());
        assertTrue(r.calls().indexOf("actuator/health") < r.calls().indexOf("image rm "),
                "removed only once the app is healthy: " + r.calls());
        assertTrue(r.calls().indexOf("image rm ") < r.calls().indexOf("image prune -f"), r.calls());
    }

    /** After a rollback the newer release stays, as one of the two kept. */
    @Test
    void aNewerReleaseIsOneOfTheTwoKept() throws Exception {
        inherited.put("STUB_RUNNING", APP + ":0.19.1");
        inherited.put("STUB_APP_TAGS", "0.18.0\n0.19.0\n0.19.1\n0.19.2\n");

        Result r = deploy(0);

        assertEquals(0, r.exit(), r.out());
        assertEquals(List.of(APP + ":0.18.0"), removed(r.calls()), r.calls());
    }

    @Test
    void noPruneRemovesNothing() throws Exception {
        releasesOnTheHost();

        Result r = deploy(0, "--no-prune");

        assertEquals(0, r.exit(), r.out());
        assertEquals(List.of(), removed(r.calls()), r.calls());
        assertFalse(r.calls().contains("image prune"), r.calls());
    }

    /** --prune was the opt-in before pruning became the default; older callers still pass it. */
    @Test
    void theOldPruneFlagIsStillAccepted() throws Exception {
        releasesOnTheHost();

        Result r = deploy(0, "--prune");

        assertEquals(0, r.exit(), r.out());
        assertEquals(4, removed(r.calls()).size(), r.calls());
    }

    /** Cleanup is not the deploy: a release an old container still holds stays, with a warning. */
    @Test
    void aRemovalThatFailsWarnsButDoesNotFailTheDeploy() throws Exception {
        releasesOnTheHost();
        inherited.put("STUB_RM_RC", "1");

        Result r = deploy(0);

        assertEquals(0, r.exit(), r.out());
        assertEquals(4, removed(r.calls()).size(), "one failure stops no other removal: " + r.calls());
        assertTrue(r.out().contains("warning: could not remove " + APP + ":0.8.0"), r.out());
        assertTrue(r.calls().contains("image prune -f\n"), r.calls());
    }

    /**
     * Not knowing what runs means not knowing what to keep: an image built on
     * this host (--no-pull), or no answer at all, removes no release.
     */
    @Test
    void aRunningImageThatIsNotAReleaseRemovesNoRelease() throws Exception {
        for (String running : new String[] {APP + ":local", ""}) {
            releasesOnTheHost();
            inherited.put("STUB_RUNNING", running);
            Files.deleteIfExists(dir.resolve("calls.log"));

            Result r = deploy(0);

            assertEquals(0, r.exit(), r.out());
            assertEquals(List.of(), removed(r.calls()), running + ": " + r.calls());
            assertTrue(r.out().contains("warning: the app runs no release image"), r.out());
            assertTrue(r.calls().contains("image prune -f\n"), r.calls());
        }
    }
}
