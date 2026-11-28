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
package com.wikantik.pressroom.ui.rendering.servlets;

import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mode follows the weblog, previews included (sites phase 1, acceptance
 * criterion 9): the owner's preview of a blog with a custom domain, served by
 * the preview servlet on the main address, is a site page, without the
 * colophon's account links, version or any other platform piece; a blog
 * without one previews, and renders, in platform mode on every theme.
 */
class SiteChromePreviewTest {

    private static final String PREVIEW_SERVLET = "/pressroom-ui/authoring/preview";

    private final SiteChromeFixture fixture = new SiteChromeFixture("chromeprev");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
        RenderingTestSupport.signInAs(fixture.ownerName());
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        fixture.tearDown();
    }

    @Test
    void previewOfACustomDomainBlogRendersInSiteModeOnTheMainAddress() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog site = fixture.blog("chromeprevsite" + theme, theme, true);
            for (String path : List.of("/", "/entry/chromeprevsite" + theme + "-0")) {
                String body = preview(site, path);
                List<String> pieces = SiteChromeFixture.platformPiecesIn(body);
                if (!pieces.isEmpty()) {
                    failures.add(theme + " " + path + ": " + pieces);
                }
            }
        }
        assertTrue(failures.isEmpty(), "a custom-domain blog's preview showed platform pieces:\n  "
                + String.join("\n  ", failures));
    }

    @Test
    void previewAndRenderOfABlogWithoutCustomDomainArePlatformModeOnEveryTheme() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog platform = fixture.blog("chromeprevplat" + theme, theme, false);
            List<String> previewed = SiteChromeFixture.platformPiecesIn(preview(platform, "/"));
            List<String> rendered = SiteChromeFixture.platformPiecesIn(
                    fixture.renderAs(fixture.ownerName(), platform, PageType.POSTS));
            for (String marker : List.of("colophon-version", "colophon-account")) {
                if (!previewed.contains(marker)) {
                    failures.add(theme + " preview lacks " + marker + " (has " + previewed + ")");
                }
                if (!rendered.contains(marker)) {
                    failures.add(theme + " render lacks " + marker + " (has " + rendered + ")");
                }
            }
        }
        assertTrue(failures.isEmpty(), "a blog without a custom domain lost platform mode:\n  "
                + String.join("\n  ", failures));
    }

    /** The owner's preview of {@code path} under the blog, on the main address. */
    private static String preview(Weblog blog, String path) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(PREVIEW_SERVLET,
                "/" + blog.getHandle() + path);
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.previewServlet(),
                request);
        String body = response.getContentAsString();
        assertEquals(200, response.getStatus(), blog.getHandle() + path + ":\n" + body);
        TestUtils.endSession(true);
        return body;
    }
}
