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
package com.wikantik.pressroom.ui.rendering;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A blog with a custom domain is a site: every page of it, on every bundled
 * theme, signed in or out, with reader sign-in on, carries none of the
 * platform's pieces (site bar, account and sign-in links, follow and save,
 * reader rows and script, More from the site, Places you've been, the
 * colophon's account links, version and release date, the frontpage theme's
 * account block, other blogs in Nearby and search, the comment form) and
 * links nowhere outside the blog but the kept assets and endpoints
 * ({@link SiteChromeFixture#PLATFORM_LINK_ALLOW}). The same blog without a
 * custom domain keeps all of them. Sites phase 1, acceptance criterion 1.
 *
 * <p>The first test is RED until Tasks 4 (the templates) and 5 (the Java
 * models) of the phase-1 plan land; the second characterises today's
 * platform pages and passes now.
 */
class SiteChromeRenderingTest {

    private final SiteChromeFixture fixture = new SiteChromeFixture("chrome");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void everyPageTypeOfACustomDomainBlogCarriesNoPlatformPiece() throws Exception {
        List<String> failures = new ArrayList<>();
        try (var _ = SiteChromeFixture.ssoOn()) {
            for (String theme : SiteChromeFixture.THEMES) {
                Weblog blog = fixture.blog("chromesite" + theme, theme, true);
                for (PageType type : PageType.values()) {
                    for (String user : Arrays.asList(null, fixture.ownerName())) {
                        String body = fixture.renderAs(user, blog, type);
                        String label = theme + " " + type + (user == null ? " signed out" : " signed in");
                        List<String> pieces = SiteChromeFixture.platformPiecesIn(body);
                        List<String> links = SiteChromeFixture.foreignLinksIn(blog, body);
                        if (!pieces.isEmpty() || !links.isEmpty()) {
                            failures.add(label + ": pieces " + pieces + ", links off the blog " + links);
                        }
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), "a custom-domain blog showed platform pieces:\n  "
                + String.join("\n  ", failures));
    }

    @Test
    void theSameBlogWithoutACustomDomainStillRendersEveryPiece() throws Exception {
        List<String> failures = new ArrayList<>();
        try (var _ = SiteChromeFixture.ssoOn()) {
            for (String theme : SiteChromeFixture.THEMES) {
                Weblog blog = fixture.blog("chromeplat" + theme, theme, false);
                boolean frontpage = "frontpage".equals(theme);
                for (PageType type : PageType.values()) {
                    for (String user : Arrays.asList(null, fixture.ownerName())) {
                        String label = theme + " " + type + (user == null ? " signed out" : " signed in");
                        List<String> pieces = SiteChromeFixture.platformPiecesIn(fixture.renderAs(user, blog, type));
                        List<String> expected = new ArrayList<>(List.of(
                                "colophon-version", "colophon-account", "more-from-site", "places-been"));
                        // the frontpage theme's top bar is its site bar; it has no follow control
                        expected.add(frontpage ? "fd-topbar-links" : "site-bar");
                        if (!frontpage) {
                            expected.add("reader-follow");
                        }
                        expected.add(user == null ? "-sign-in" : "you-menu");
                        if (type == PageType.ENTRY && !frontpage) {
                            expected.add("comments-slot");
                            expected.add("data-msg-sign-in");
                        }
                        List<String> missing = new ArrayList<>(expected);
                        missing.removeAll(pieces);
                        if (!missing.isEmpty()) {
                            failures.add(label + ": missing " + missing + " (has " + pieces + ")");
                        }
                    }
                }
            }
        }
        assertTrue(failures.isEmpty(), "a blog without a custom domain lost platform pieces:\n  "
                + String.join("\n  ", failures));
    }
}
