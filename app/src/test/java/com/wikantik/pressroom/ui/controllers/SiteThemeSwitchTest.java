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
package com.wikantik.pressroom.ui.controllers;

import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.themes.SharedTheme;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The site theme's settings across a theme switch (sites phase 2): they are
 * kept when the blog moves to another theme and back, ignored by every other
 * theme, and the theme is offered to ordinary blogs only, never the default.
 */
class SiteThemeSwitchTest {

    private static final Pattern BODY = Pattern.compile("<body class=\"([^\"]*)\">");

    /** A class token of the site theme: {@code st} or {@code st-...} inside a class attribute. */
    private static final Pattern ST_CLASS = Pattern.compile("class=\"(?:[^\"]*\\s)?st(?:-[a-z-]*)?(?:\\s[^\"]*)?\"");

    private final SiteChromeFixture fixture = new SiteChromeFixture("siteswitch");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        fixture.tearDown();
    }

    /** A blog on the site theme with every setting off its default. */
    private Weblog styledSiteBlog(String handle) throws Exception {
        Weblog blog = fixture.blog(handle, "site", false);
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setSitePalette("SLATE");
        managed.setSiteTypePair("EDITORIAL");
        managed.setSiteHeader("CENTRED");
        managed.setSiteDensity("COMPACT");
        managed.setSiteImages("SQUARE");
        managed.setSiteLogoId("a-media-id");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
        return TestUtils.getManagedWebsite(blog);
    }

    /** What the settings screen and the API do: switch, save, flush. */
    private void switchTo(Weblog blog, String themeId) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        SharedThemeRules.switchTo(TestUtils.weblogger().getWeblogManager(), managed, themeId,
                SharedThemeRules.currentTheme(TestUtils.weblogger().getThemeManager(), managed));
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    private static List<String> columns(Weblog blog) {
        return List.of(blog.getSitePalette(), blog.getSiteTypePair(), blog.getSiteHeader(),
                blog.getSiteDensity(), blog.getSiteImages(), blog.getSiteLogoId());
    }

    private static String bodyClass(String page) {
        Matcher body = BODY.matcher(page);
        assertTrue(body.find(), "no body tag in:\n" + page);
        return body.group(1);
    }

    @Test
    void settingsSurviveASwitchAwayAndBack() throws Exception {
        Weblog blog = styledSiteBlog("keeps");
        List<String> before = columns(blog);
        assertEquals(List.of("SLATE", "EDITORIAL", "CENTRED", "COMPACT", "SQUARE", "a-media-id"), before);
        String original = bodyClass(fixture.render(blog, PageType.POSTS));
        assertTrue(original.contains("st-pal-slate") && original.contains("st-hd-centred"), original);

        switchTo(blog, "journal");
        assertEquals(before, columns(TestUtils.getManagedWebsite(blog)));

        switchTo(blog, "site");
        assertEquals(before, columns(TestUtils.getManagedWebsite(blog)));
        for (PageType type : List.of(PageType.POSTS, PageType.ENTRY)) {
            assertEquals(original, bodyClass(fixture.render(blog, type)), type.name());
        }
    }

    @Test
    void otherThemesIgnoreSiteSettings() throws Exception {
        Weblog blog = styledSiteBlog("ignores");
        switchTo(blog, "journal");
        for (PageType type : PageType.values()) {
            String page = fixture.render(blog, type);
            assertFalse(ST_CLASS.matcher(page).find(), type + " carries a site-theme class:\n" + page);
            assertFalse(page.contains("themes/site"), type + " links the site theme:\n" + page);
            assertTrue(bodyClass(page).startsWith("qj"), bodyClass(page));
        }
    }

    @Test
    void switchingBumpsLastModified() throws Exception {
        Weblog blog = styledSiteBlog("bumps");
        Date before = TestUtils.getManagedWebsite(blog).getLastModified();
        Thread.sleep(5);
        switchTo(blog, "journal");
        Date away = TestUtils.getManagedWebsite(blog).getLastModified();
        assertTrue(away.after(before), "away: " + before + " -> " + away);
        Thread.sleep(5);
        switchTo(blog, "site");
        assertTrue(TestUtils.getManagedWebsite(blog).getLastModified().after(away));
    }

    @Test
    void siteIsOfferedToOrdinaryBlogsButNotTheSiteSpace() throws Exception {
        Weblog ordinary = new Weblog();
        Weblog space = new Weblog();
        space.setSiteSpace(true);
        assertTrue(SharedThemeRules.offered(ordinary, "site", "journal"));
        assertFalse(SharedThemeRules.offered(space, "site", "journal"));

        List<String> offered = SharedThemeRules.offeredThemes(TestUtils.weblogger().getThemeManager(),
                ordinary, "journal").stream().map(SharedTheme::getId).toList();
        assertTrue(offered.contains("site"), offered.toString());
    }

    @Test
    void theSiteThemeIsNotTheDefaultForNewBlogs() throws Exception {
        assertEquals("journal", WeblogCreationRules.DEFAULT_THEME_ID);
        List<String> startable = WeblogCreationRules.offeredThemes(TestUtils.weblogger().getThemeManager())
                .stream().map(SharedTheme::getId).toList();
        assertTrue(startable.contains("site") && startable.contains("journal"), startable.toString());
    }
}
