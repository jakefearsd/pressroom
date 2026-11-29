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
package com.wikantik.pressroom.ui.rendering.model;

import java.util.HashMap;
import java.util.Map;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.MockWeblogger;
import com.wikantik.pressroom.business.MultiWeblogURLStrategy;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;
import com.wikantik.pressroom.pojos.wrapper.WeblogWrapper;
import com.wikantik.pressroom.ui.rendering.util.WeblogPageRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

/**
 * {@link PageModel#getFavicon}: the head's favicon, resolved at render (per-site
 * favicon). The stored id is checked again on every render, because the file
 * can be deleted, moved into a private folder or replaced after the setting
 * was saved; anything that is not a public image of this blog, and a lookup
 * that fails, gives null, and the head then carries the platform tag.
 */
class PageModelFaviconTest {

    private MockWeblogger mock;
    private Weblog mine;
    private Weblog theirs;

    @BeforeEach
    void setUp() {
        mock = MockWeblogger.create();
        mine = new Weblog("faviconblog", "faviconuser", "Favicon Blog", "a test blog",
                "blog@example.com", "site", "en_US", "UTC");
        mine.setId("w-mine");
        theirs = new Weblog("otherblog", "otheruser", "Other Blog", "another blog",
                "other@example.com", "site", "en_US", "UTC");
        theirs.setId("w-theirs");
    }

    @Test
    void aPublicImageOfThisBlogResolves() throws Exception {
        file(mine, "icon-1", "image/png", false);
        mine.setFaviconId("icon-1");

        MediaFileWrapper icon = icon();

        assertNotNull(icon);
        assertEquals("icon-1", icon.getId());
    }

    @Test
    void anotherBlogsPrivateDeletedOrNonImageIdGivesNull() throws Exception {
        file(theirs, "foreign", "image/png", false);
        file(mine, "private", "image/jpeg", true);
        file(mine, "document", "application/pdf", false);
        when(mock.weblogger().getMediaFileManager().getMediaFile("broken"))
                .thenThrow(new WebloggerException("store down"));

        for (String id : new String[] {"foreign", "private", "document", "deleted", "broken"}) {
            mine.setFaviconId(id);
            assertNull(icon(), id);
        }
    }

    @Test
    void getFaviconReturnsNullWhenLookupFails() throws Exception {
        when(mock.weblogger().getMediaFileManager().getMediaFile("broken"))
                .thenThrow(new WebloggerException("store down"));
        mine.setFaviconId("broken");
        assertNull(icon());
    }

    @Test
    void noFaviconGivesNull() throws Exception {
        mine.setFaviconId(null);
        assertNull(icon());
        mine.setFaviconId("  ");
        assertNull(icon());
    }

    private MediaFileWrapper icon() throws WebloggerException {
        WeblogPageRequest request = new WeblogPageRequest();
        request.setWeblog(mine);
        request.setWeblogHandle(mine.getHandle());
        Map<String, Object> initData = new HashMap<>();
        initData.put("parsedRequest", request);
        initData.put("weblogger", mock.weblogger());
        initData.put("urlStrategy", new MultiWeblogURLStrategy());
        PageModel model = new PageModel();
        model.init(initData);
        return model.getFavicon(WeblogWrapper.wrap(mine, new MultiWeblogURLStrategy(), mock.weblogger()));
    }

    /** A media file in a directory of {@code weblog}, found by {@code id}. */
    private void file(Weblog weblog, String id, String contentType, boolean privateDirectory) throws Exception {
        MediaFileDirectory directory = new MediaFileDirectory();
        directory.setWeblog(weblog);
        directory.setPrivate(privateDirectory);
        MediaFile file = new MediaFile();
        file.setId(id);
        file.setDirectory(directory);
        file.setWeblog(weblog);
        file.setContentType(contentType);
        when(mock.weblogger().getMediaFileManager().getMediaFile(id)).thenReturn(file);
    }
}
