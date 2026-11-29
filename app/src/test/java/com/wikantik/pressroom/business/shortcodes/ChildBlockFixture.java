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

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.URLStrategy;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Test support for the child-list block handlers: one weblog (the context), a public image {@code mf-1},
 * a private one {@code mf-private}, another weblog's {@code mf-foreign} and a published page
 * {@code about}, behind a mocked tier, plus the weblogs the handler reported its reads to.
 */
final class ChildBlockFixture {

    static final String PHOTO_URL = "http://example.com/blog/mediaresource/mf-1";
    static final String ABOUT_URL = "http://example.com/blog/page/about";
    /** What {@code picture} renders for {@code mf-1} (no dimensions: a plain img). */
    static final String PHOTO_HTML = "<picture>\n<img src=\"" + PHOTO_URL
            + "\" alt=\"red hawk\" loading=\"lazy\" decoding=\"async\">\n</picture>";

    final Weblogger weblogger = mock(Weblogger.class);
    final WeblogEntry context = new WeblogEntry();
    final Weblog weblog = new Weblog();
    final List<Weblog> reads = new ArrayList<>();
    /** The media manager, so a test can add its own files with {@link #addFile}. */
    final MediaFileManager media = mock(MediaFileManager.class);
    private final Weblog other = new Weblog();

    ChildBlockFixture() throws Exception {
        weblog.setHandle("blog");
        other.setHandle("other");
        context.setWebsite(weblog);
        when(media.getMediaFile("mf-1")).thenReturn(file("mf-1", weblog, null));
        MediaFileDirectory hidden = new MediaFileDirectory(weblog, "hidden", null);
        hidden.setPrivate(true);
        when(media.getMediaFile("mf-private")).thenReturn(file("mf-private", weblog, hidden));
        when(media.getMediaFile("mf-foreign")).thenReturn(file("mf-foreign", other, null));
        WeblogPage about = new WeblogPage();
        about.setWeblog(weblog);
        about.setSlug("about");
        about.setStatus(WeblogPage.PubStatus.PUBLISHED);
        WeblogPageManager pages = mock(WeblogPageManager.class);
        when(pages.getPageBySlug(weblog, "about")).thenReturn(about);
        URLStrategy urls = mock(URLStrategy.class);
        when(urls.getMediaFileURL(weblog, "mf-1", true)).thenReturn(PHOTO_URL);
        when(urls.getWeblogStaticPageURL(weblog, about, true)).thenReturn(ABOUT_URL);
        when(urls.getMediaFileURL(eq(weblog), anyString(), eq(true)))
                .thenAnswer(call -> "http://example.com/blog/mediaresource/" + call.getArgument(1));
        when(urls.getMediaFileURL(eq(weblog), anyString(), eq(false)))
                .thenAnswer(call -> "/blog/mediaresource/" + call.getArgument(1));
        when(weblogger.getMediaFileManager()).thenReturn(media);
        when(weblogger.getWeblogPageManager()).thenReturn(pages);
        when(weblogger.getUrlStrategy()).thenReturn(urls);
    }

    /** A public document of the context weblog, for {@code [file]} tests. */
    void addFile(String id, String name, String contentType, long length) throws Exception {
        MediaFile file = file(id, weblog, null);
        file.setName(name);
        file.setContentType(contentType);
        file.setLength(length);
        when(media.getMediaFile(id)).thenReturn(file);
    }

    /**
     * A media file for the {@code [video]}/{@code [audio]} tests: this weblog's and public, unless
     * {@code foreign} (another weblog's) or {@code hidden} (in a private directory).
     */
    void addFile(String id, String name, String contentType, boolean foreign, boolean hidden) throws Exception {
        MediaFileDirectory directory = null;
        if (hidden) {
            directory = new MediaFileDirectory(weblog, "hidden-" + id, null);
            directory.setPrivate(true);
        }
        MediaFile file = file(id, foreign ? other : weblog, directory);
        file.setName(name);
        file.setContentType(contentType);
        when(media.getMediaFile(id)).thenReturn(file);
    }

    private static MediaFile file(String id, Weblog owner, MediaFileDirectory directory) {
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setWeblog(owner);
        file.setDirectory(directory);
        file.setName("red_hawk.jpg");
        file.setContentType("image/gif");
        return file;
    }
}
