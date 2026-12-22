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
package com.wikantik.pressroom.business.shortcodes;

import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A media id in a block or an [image]: only this weblog's files outside every
 * private directory resolve, and the owner is reported to the reads before
 * the checks, so the entry cache never keeps a render that read another
 * weblog.
 */
class PublicMediaTest {

    private static final String URL = "http://example.com/blog/mediaresource/mf-1";

    private Weblogger weblogger;
    private MediaFileManager mediaFiles;
    private Weblog weblog;
    private MediaFile photo;
    private final List<Weblog> reads = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        weblog = new Weblog();
        weblog.setHandle("blog");
        photo = file("mf-1", weblog, null, "image/jpeg");

        mediaFiles = mock(MediaFileManager.class);
        when(mediaFiles.getMediaFile("mf-1")).thenReturn(photo);
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getMediaFileURL(weblog, "mf-1", true)).thenReturn(URL);
        weblogger = mock(Weblogger.class);
        when(weblogger.getMediaFileManager()).thenReturn(mediaFiles);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
    }

    private MediaFileWrapper resolve(String id, boolean imagesOnly) {
        return imagesOnly ? PublicMedia.image(weblogger, weblog, id, reads::add)
                : PublicMedia.file(weblogger, weblog, id, reads::add);
    }

    private static MediaFile file(String id, Weblog owner, MediaFileDirectory directory, String contentType) {
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setWeblog(owner);
        file.setDirectory(directory);
        file.setName(id + ".jpg");
        file.setContentType(contentType);
        return file;
    }

    @Test
    void publicImageOfThisWeblogResolves() {
        MediaFileWrapper media = resolve("mf-1", true);

        assertNotNull(media);
        assertEquals(URL, media.getPermalink());
        assertEquals(List.of(weblog), reads);
    }

    @Test
    void aPublicDirectoryOfThisWeblogResolves() throws Exception {
        when(mediaFiles.getMediaFile("trip")).thenReturn(
                file("trip", weblog, new MediaFileDirectory(weblog, "trip", null), "image/png"));
        assertNotNull(resolve("trip", true));
    }

    /** A directory that names no weblog leaves the file's own weblog as the owner. */
    @Test
    void aDirectoryWithoutAWeblogFallsBackToTheFilesOwner() throws Exception {
        MediaFileDirectory loose = new MediaFileDirectory(weblog, "loose", null);
        loose.setWeblog(null);
        when(mediaFiles.getMediaFile("loose")).thenReturn(file("loose", weblog, loose, "image/jpeg"));
        assertNotNull(resolve("loose", true));
        assertEquals(List.of(weblog), reads);
    }

    @Test
    void privateDirectoryIsRefused() throws Exception {
        MediaFileDirectory hidden = new MediaFileDirectory(weblog, "drafts", null);
        hidden.setPrivate(true);
        when(mediaFiles.getMediaFile("hidden")).thenReturn(file("hidden", weblog, hidden, "image/jpeg"));

        assertNull(resolve("hidden", true));
        assertNull(resolve("hidden", false));
        assertEquals(List.of(weblog, weblog), reads);
    }

    @Test
    void anotherWeblogsFileIsRefusedAndReportedToReads() throws Exception {
        Weblog other = new Weblog();
        other.setHandle("other");
        when(mediaFiles.getMediaFile("theirs")).thenReturn(file("theirs", other, null, "image/jpeg"));
        when(mediaFiles.getMediaFile("filed")).thenReturn(
                file("filed", weblog, new MediaFileDirectory(other, "trip", null), "image/jpeg"));

        assertNull(resolve("theirs", true));
        assertNull(resolve("filed", true));
        assertEquals(List.of(other, other), reads);
    }

    @Test
    void aFileWithNoOwnerIsRefused() throws Exception {
        when(mediaFiles.getMediaFile("orphan")).thenReturn(file("orphan", null, null, "image/jpeg"));

        assertNull(resolve("orphan", true));
        List<Weblog> expected = new ArrayList<>();
        expected.add(null);
        assertEquals(expected, reads);
    }

    @Test
    void unknownIdIsNullAndNotAnError() throws Exception {
        when(mediaFiles.getMediaFile("nope")).thenReturn(null);

        assertNull(resolve("nope", true));
        assertTrue(reads.isEmpty(), "nothing was read, so nothing is reported");
    }

    @Test
    void aBlankIdOrNoWeblogLooksNothingUp() throws Exception {
        assertNull(resolve(null, true));
        assertNull(resolve("  ", true));
        assertNull(PublicMedia.image(weblogger, null, "mf-1", reads::add));
        verify(mediaFiles, never()).getMediaFile(anyString());
        assertTrue(reads.isEmpty());
    }

    @Test
    void aLookupThatThrowsReportsNullToReads() throws Exception {
        when(mediaFiles.getMediaFile("mf-1")).thenThrow(new WebloggerException("db down"));

        assertNull(resolve("mf-1", true));
        List<Weblog> expected = new ArrayList<>();
        expected.add(null);
        assertEquals(expected, reads);
    }

    @Test
    void nonImageResolvesOnlyWhenImagesOnlyIsFalse() throws Exception {
        when(mediaFiles.getMediaFile("cv")).thenReturn(file("cv", weblog, null, "application/pdf"));

        assertNull(resolve("cv", true));
        assertNotNull(resolve("cv", false));
        assertEquals(List.of(weblog, weblog), reads);
    }
}
