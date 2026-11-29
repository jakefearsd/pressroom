/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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
package com.wikantik.pressroom.ui.controllers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.RuntimeConfigProperty;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.util.PressroomMessages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.wikantik.pressroom.pojos.MediaFile;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * DB-backed tests for {@link MediaUploads}, the per-file upload logic moved
 * out of {@code MediaApi} (Task A6) so the editor's session upload endpoint
 * ({@code MediaFileAddController#upload}) can share it.
 */
class MediaUploadsTest {

    private User testUser;
    private Weblog weblog;
    private User otherUser;
    private Weblog otherWeblog;
    private Weblogger weblogger;
    private MediaFileManager mfm;
    private MediaFileDirectory dir;
    private MediaFileDirectory otherWeblogsDirectory;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.setupWeblogger();
        weblogger = TestUtils.weblogger();
        mfm = weblogger.getMediaFileManager();

        testUser = TestUtils.setupUser("mediaUploadsTestUser");
        weblog = TestUtils.setupWeblog("mediaUploadsTestWeblog", testUser);
        otherUser = TestUtils.setupUser("mediaUploadsOtherUser");
        otherWeblog = TestUtils.setupWeblog("mediaUploadsOtherWeblog", otherUser);

        // Uploads live behind a runtime switch that defaults to off; every
        // test here needs it on, and needs the forbidden-extension list
        // empty by default (one test below overrides it).
        Map<String, RuntimeConfigProperty> config = weblogger.getPropertiesManager().getProperties();
        config.get("uploads.enabled").setValue("true");
        config.get("uploads.types.forbid").setValue("");
        weblogger.getPropertiesManager().saveProperties(config);

        dir = mfm.getDefaultMediaFileDirectory(weblog);
        if (dir == null) {
            dir = mfm.createDefaultMediaFileDirectory(weblog);
        }
        otherWeblogsDirectory = mfm.getDefaultMediaFileDirectory(otherWeblog);
        if (otherWeblogsDirectory == null) {
            otherWeblogsDirectory = mfm.createDefaultMediaFileDirectory(otherWeblog);
        }
        weblogger.flush();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(otherWeblog.getId());
        TestUtils.teardownUser(otherUser.getUserName());
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(testUser.getUserName());
        TestUtils.endSession(true);
    }

    /** A 1x1 PNG, the smallest input {@code canSave}'s image-shape checks accept. */
    private static byte[] tinyPng() {
        return Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
    }

    @Test
    void aFileLandsInTheGivenDirectoryAndIsReturnedCreated() throws Exception {
        MockMultipartFile png = new MockMultipartFile("file", "photo.png", "image/png", tinyPng());
        PressroomMessages messages = new PressroomMessages();

        MediaUploads.Result r = MediaUploads.store(png, weblog, dir, mfm, messages);

        assertEquals("created", r.status());
        assertNotNull(r.file().getId());
        assertEquals(0, messages.getErrorCount());
    }

    @Test
    void aForbiddenExtensionIsReportedNotThrown() throws Exception {
        Map<String, RuntimeConfigProperty> config = weblogger.getPropertiesManager().getProperties();
        config.get("uploads.types.forbid").setValue("exe");
        weblogger.getPropertiesManager().saveProperties(config);

        MockMultipartFile exe = new MockMultipartFile("file", "x.exe", "application/octet-stream", new byte[]{1});
        MediaUploads.Result r = MediaUploads.store(exe, weblog, dir, mfm, new PressroomMessages());

        // Not thrown, and not the generic "error" bucket either: canSave's
        // error.upload.forbiddenFile maps to the specific "forbidden_extension"
        // status (MediaUploads.refusal, moved from MediaDtos.refusal) -- the
        // same three-way split MediaUploadTest's API-level tests already pin,
        // so this per-file helper cannot regress that mapping.
        assertEquals("forbidden_extension", r.status());
        assertNotNull(r.detail());
    }

    @Test
    void aForeignDirectoryIdResolvesToNull() throws Exception {
        assertNull(MediaUploads.directoryFor(weblogger, weblog, otherWeblogsDirectory.getId()));
        assertNull(MediaUploads.directoryFor(weblogger, weblog, "   "));
    }

    @Test
    void theApiNoLongerCarriesItsOwnCopy() throws IOException {
        String api = Files.readString(
                Path.of("src/main/java/com/wikantik/pressroom/ui/restapi/v1/MediaApi.java"));
        assertFalse(api.contains("private String effectiveContentType("), "MediaApi must delegate to MediaUploads");
        assertTrue(api.contains("MediaUploads."), "MediaApi must delegate to MediaUploads");
    }

    @Test
    void aByteArraySourceReachesCreateMediaFileWithItsNameTypeLengthAndBytes() throws Exception {
        byte[] bytes = tinyPng();
        MediaFileManager manager = mock(MediaFileManager.class);

        MediaUploads.Result r = MediaUploads.store(
                MediaUploads.Source.of("a.jpg", "image/jpeg", bytes), weblog, dir, manager, new PressroomMessages());

        assertEquals("created", r.status());
        ArgumentCaptor<MediaFile> captor = ArgumentCaptor.forClass(MediaFile.class);
        verify(manager).createMediaFile(org.mockito.ArgumentMatchers.eq(weblog), captor.capture(), any());
        MediaFile stored = captor.getValue();
        assertEquals("a.jpg", stored.getName());
        assertEquals("image/jpeg", stored.getContentType());
        assertEquals(bytes.length, stored.getLength());
        assertEquals(dir, stored.getDirectory());
        assertTrue(java.util.Arrays.equals(bytes, stored.getInputStream().readAllBytes()));
    }

    /** A fetched file's temp file is streamed to the store, not read into memory first; empty is refused the same. */
    @Test
    void aFileSourceReachesCreateMediaFileAsAStreamOverTheFile() throws Exception {
        byte[] bytes = "WEBVTT\n\n00:00.000 --> 00:01.000\nHi\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Path file = Files.createTempFile("media-uploads-test-", ".tmp");
        try {
            Files.write(file, bytes);
            MediaFileManager manager = mock(MediaFileManager.class);

            MediaUploads.Result r = MediaUploads.store(MediaUploads.Source.of("subs.vtt", "text/vtt", file,
                    bytes.length), weblog, dir, manager, new PressroomMessages());

            assertEquals("created", r.status());
            ArgumentCaptor<MediaFile> captor = ArgumentCaptor.forClass(MediaFile.class);
            verify(manager).createMediaFile(org.mockito.ArgumentMatchers.eq(weblog), captor.capture(), any());
            MediaFile stored = captor.getValue();
            assertEquals("subs.vtt", stored.getName());
            assertEquals("text/vtt", stored.getContentType());
            assertEquals(bytes.length, stored.getLength());
            try (java.io.InputStream in = stored.getInputStream()) {
                assertFalse(in instanceof java.io.ByteArrayInputStream, "streamed from the file");
                assertTrue(java.util.Arrays.equals(bytes, in.readAllBytes()));
            }

            MediaUploads.Result empty = MediaUploads.store(MediaUploads.Source.of("subs.vtt", "text/vtt", file, 0),
                    weblog, dir, manager, new PressroomMessages());
            assertEquals("The file is empty.", empty.detail());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void anEmptyByteArraySourceIsRefusedBeforeTheManager() throws Exception {
        MediaFileManager manager = mock(MediaFileManager.class);

        MediaUploads.Result r = MediaUploads.store(
                MediaUploads.Source.of("a.jpg", "image/jpeg", new byte[0]), weblog, dir, manager,
                new PressroomMessages());

        assertEquals("error", r.status());
        assertEquals("The file is empty.", r.detail());
        verify(manager, never()).createMediaFile(any(), any(), any());
    }

    @Test
    void theFileLimitIsReadFromTheRuntimeConfigInBytes() throws Exception {
        Map<String, RuntimeConfigProperty> config = weblogger.getPropertiesManager().getProperties();
        config.get("uploads.file.maxsize").setValue("2.00");
        weblogger.getPropertiesManager().saveProperties(config);

        assertEquals(2L * 1024 * 1024, MediaUploads.maxFileBytes());
    }

    @Test
    void vttAndM4aGetCanonicalStoredTypes() throws Exception {
        MediaFileManager manager = mock(MediaFileManager.class);
        byte[] bytes = {1, 2, 3};

        MediaUploads.store(MediaUploads.Source.of("a.vtt", "application/octet-stream", bytes), weblog, dir, manager,
                new PressroomMessages());
        MediaUploads.store(MediaUploads.Source.of("b.m4a", null, bytes), weblog, dir, manager,
                new PressroomMessages());

        ArgumentCaptor<MediaFile> captor = ArgumentCaptor.forClass(MediaFile.class);
        verify(manager, times(2))
                .createMediaFile(eq(weblog), captor.capture(), any());
        assertEquals("text/vtt", captor.getAllValues().get(0).getContentType());
        assertEquals("audio/mp4", captor.getAllValues().get(1).getContentType());
        assertEquals("text/vtt", MediaUploads.effectiveContentType("application/octet-stream", "a.vtt"));
    }

    /** Characterisation: passes against the old code too; the old extension lookup is unchanged for non-AV files. */
    @Test
    void otherFilesClaimingOctetStreamKeepTheirOldEffectiveTypes() {
        assertEquals("image/png", MediaUploads.effectiveContentType("application/octet-stream", "a.png"));
        // the JDK type map does not know pdf, so the generic type stays
        assertEquals("application/octet-stream", MediaUploads.effectiveContentType("application/octet-stream", "a.pdf"));
    }

    /** A browser's text/plain for a captions file is stored as text/vtt; on a video or audio name it stays as claimed. */
    @Test
    void textPlainOnAVttIsStoredAsCaptions() {
        assertEquals("text/vtt", MediaUploads.effectiveContentType("text/plain", "de.vtt"));
        assertEquals("text/vtt", MediaUploads.effectiveContentType("text/plain; charset=UTF-8", "de.vtt"));
        assertEquals("text/plain", MediaUploads.effectiveContentType("text/plain", "clip.mp4"));
        assertEquals("text/plain", MediaUploads.effectiveContentType("text/plain", "song.mp3"));
        assertEquals("text/plain", MediaUploads.effectiveContentType("text/plain", "notes.txt"));
        // a captions claim is stored as its canonical type, parameters dropped
        assertEquals("text/vtt", MediaUploads.effectiveContentType("text/vtt; charset=utf-8", "de.vtt"));
    }

    @Test
    void anHtmlNamedVideoStaysVideo() {
        assertEquals("video/mp4", MediaUploads.effectiveContentType("video/mp4", "evil.html"));
    }

    /**
     * A video, audio or captions file is stored under its one canonical type, whatever alias was sent:
     * the players and Range read the stored type alone, so an application/ogg .ogg stored as sent would
     * never play.
     */
    @Test
    void videoAudioAndCaptionsAreStoredUnderTheirCanonicalType() {
        assertEquals("audio/ogg", MediaUploads.effectiveContentType("application/ogg", "song.ogg"));
        assertEquals("audio/ogg", MediaUploads.effectiveContentType("application/ogg", "voice.opus"));
        assertEquals("audio/ogg", MediaUploads.effectiveContentType("audio/x-vorbis+ogg", "song.ogg"));
        assertEquals("audio/ogg", MediaUploads.effectiveContentType("audio/opus", "voice.opus"));
        assertEquals("audio/mp4", MediaUploads.effectiveContentType("audio/x-m4a", "a.m4a"));
        assertEquals("audio/mpeg", MediaUploads.effectiveContentType("audio/mp3", "a.mp3"));
        assertEquals("video/mp4", MediaUploads.effectiveContentType("video/x-m4v", "a.m4v"));
        assertEquals("video/mp4", MediaUploads.effectiveContentType("VIDEO/MP4; codecs=avc1", "a.mp4"));
        // application/ogg on a name that is not ours stays as claimed: not video, not audio
        assertEquals("application/ogg", MediaUploads.effectiveContentType("application/ogg", "film.ogv"));
    }
}
