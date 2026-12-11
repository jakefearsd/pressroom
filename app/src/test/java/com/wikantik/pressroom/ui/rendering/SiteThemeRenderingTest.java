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
package com.wikantik.pressroom.ui.rendering;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.WeblogPageManager;
import com.wikantik.pressroom.pojos.MediaFile;
import com.wikantik.pressroom.pojos.MediaFileDirectory;
import com.wikantik.pressroom.pojos.MenuKind;
import com.wikantik.pressroom.pojos.SiteSettings;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogMenuItem;
import com.wikantik.pressroom.pojos.WeblogPage;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import com.wikantik.pressroom.ui.rendering.servlets.RenderingTestSupport;
import com.wikantik.pressroom.util.PressroomMessages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code site} shared theme, rendered end to end (sites phase 2,
 * acceptance criteria 2 and 3): every page type in every header style and
 * palette, the logo or the text wordmark, the owner's menu, both chrome
 * modes, the preview shell and a cached page after a settings save.
 */
class SiteThemeRenderingTest {

    private static final Pattern BODY = Pattern.compile("<body class=\"([^\"]*)\">");
    private static final Pattern NAV = Pattern.compile("<nav class=\"st-menu\"[^>]*>.*?</nav>", Pattern.DOTALL);
    private static final Pattern ITEM = Pattern.compile("<li\\b[^>]*>\\s*<a\\b[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern LOGO = Pattern.compile("<img class=\"st-logo\"[^>]*>");
    private static final String PREVIEW_SERVLET = "/pressroom-ui/authoring/preview";

    private final SiteChromeFixture fixture = new SiteChromeFixture("sitetheme");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        fixture.tearDown();
    }

    /** AC 2: three header styles by eight palettes (the six type pairs ride along), six page types each. */
    @Test
    void everyPageTypeRendersInEveryHeaderStyleAndPalette() throws Exception {
        Weblog blog = fixture.blog("stmatrix", "site", false);
        SiteSettings.TypePair[] pairs = SiteSettings.TypePair.values();
        List<String> failures = new ArrayList<>();
        int combination = 0;
        for (SiteSettings.HeaderStyle header : SiteSettings.HeaderStyle.values()) {
            for (SiteSettings.Palette palette : SiteSettings.Palette.values()) {
                SiteSettings.TypePair pair = pairs[combination % pairs.length];
                boolean odd = combination % 2 == 1;
                combination++;
                look(blog, palette.name(), pair.name(), header.name(), odd ? "COMPACT" : "COMFORTABLE",
                        odd ? "SQUARE" : "ROUNDED");
                for (PageType type : PageType.values()) {
                    String label = header + " " + palette + " " + type;
                    String body = fixture.render(blog, type);
                    List<String> classes = bodyClasses(body, label);
                    for (String expected : List.of("st", "st-hd-" + lower(header), "st-pal-" + lower(palette),
                            "st-tp-" + lower(pair))) {
                        if (!classes.contains(expected)) {
                            failures.add(label + ": body lacks " + expected + " " + classes);
                        }
                    }
                    if (classes.contains("st-compact") != odd || classes.contains("st-square") != odd) {
                        failures.add(label + ": density or image class wrong " + classes);
                    }
                    if (StringUtils.countMatches(body, "<nav class=\"st-menu\"") != 1
                            || StringUtils.countMatches(body, "class=\"st-menu-toggle\"") != 1) {
                        failures.add(label + ": the menu is not there exactly once");
                    }
                    ThemeReferenceLeakTest.scan(failures, label, body);
                }
            }
        }
        assertEquals(24, combination);
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /** AC 3: another blog's image, a private one, a deleted one and a PDF each fall back to the wordmark. */
    @Test
    void aLogoThatIsNotUsableRendersTheWordmark() throws Exception {
        Weblog blog = fixture.blog("stlogo", "site", false);
        Weblog other = fixture.blog("stlogoother", "journal", false);
        MediaFileManager media = TestUtils.weblogger().getMediaFileManager();

        String foreign = TestUtils.setupImageMediaFile(other, "foreign-logo.jpg").getId();
        TestUtils.endSession(true);
        MediaFileDirectory secret = media.createMediaFileDirectory(TestUtils.getManagedWebsite(blog), "secret");
        secret.setPrivate(true);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        String hidden = TestUtils.setupImageMediaFile(blog, "private-logo.jpg", "secret").getId();
        TestUtils.endSession(true);
        MediaFile doomed = TestUtils.setupImageMediaFile(blog, "deleted-logo.jpg");
        String deleted = doomed.getId();
        media.removeMediaFile(TestUtils.getManagedWebsite(blog), media.getMediaFile(deleted));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        String pdf = pdf(blog);
        String good = TestUtils.setupImageMediaFile(blog, "good-logo.jpg").getId();
        TestUtils.endSession(true);

        for (String id : List.of(foreign, hidden, deleted, pdf)) {
            setLogo(blog, id);
            for (PageType type : List.of(PageType.FRONT_DOOR, PageType.ENTRY)) {
                String body = fixture.render(blog, type);
                assertFalse(LOGO.matcher(body).find(), id + " " + type + ": no logo image:\n" + header(body));
                assertTrue(body.contains("<span class=\"st-name\">" + "Chrome Blog stlogo</span>"),
                        id + " " + type + ": the wordmark:\n" + header(body));
            }
        }

        setLogo(blog, good);
        for (PageType type : PageType.values()) {
            String body = fixture.render(blog, type);
            Matcher logo = LOGO.matcher(body);
            assertTrue(logo.find(), type + ":\n" + header(body));
            assertTrue(logo.group().contains(good), "the image is the logo file: " + logo.group());
            assertFalse(logo.find(), type + ": one logo");
        }
    }

    /**
     * A usable logo is the wordmark (the spec's "the logo or wordmark"): the image replaces the
     * text name, and its alt text is the blog's name, escaped once (the wrapper's name is
     * already escaped), so the link still says where it goes.
     */
    @Test
    void aUsableLogoReplacesTheTextNameAndCarriesItAsItsAlt() throws Exception {
        Weblog blog = fixture.blog("stlogoalt", "site", false);
        String good = TestUtils.setupImageMediaFile(blog, "logo-alt.jpg").getId();
        TestUtils.endSession(true);
        setLogo(blog, good);
        for (PageType type : PageType.values()) {
            String body = fixture.render(blog, type);
            Matcher logo = LOGO.matcher(body);
            assertTrue(logo.find(), type + ":\n" + header(body));
            assertTrue(logo.group().contains("alt=\"Chrome Blog stlogoalt\""), logo.group());
            assertFalse(header(body).contains("class=\"st-name\""), type + ": no text name beside the logo:\n"
                    + header(body));
        }

        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setName("A & B's \"Studio\"");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
        String escaped = StringEscapeUtils.escapeHtml4(TestUtils.getManagedWebsite(blog).getName());
        String body = fixture.render(blog, PageType.FRONT_DOOR);
        Matcher logo = LOGO.matcher(body);
        assertTrue(logo.find(), header(body));
        assertTrue(logo.group().contains("alt=\"" + escaped + "\""), "escaped once: " + logo.group());
        assertFalse(logo.group().contains("&amp;amp;"), "escaped twice: " + logo.group());
    }

    /**
     * Both home cards open with the header and then the hero. A page whose text starts with a
     * hero keeps its own title in the outline (the stylesheet hides it from sight only; see
     * SiteStylesheetTest), the article is the site column, and the hero is the first thing in
     * the page's text, which is what the stylesheet's :has() selectors look for.
     */
    @Test
    void aPageThatOpensWithAHeroKeepsItsTitleAndPutsTheHeroFirst() throws Exception {
        Weblog blog = fixture.blog("sthero", "site", false);
        WeblogPageManager pages = TestUtils.weblogger().getWeblogPageManager();
        WeblogPage front = pages.getPageBySlug(TestUtils.getManagedWebsite(blog), SiteChromeFixture.FRONT_SLUG);
        front.setContent("[hero side=\"behind\" action=\"See the portfolio\" href=\"/portfolio\"]\n"
                + "## Hi, I'm Maiia.\nI photograph weddings, families and quiet places.\n[/hero]\n\n"
                + "[section tone=\"soft\"]\n## Sessions\nFour ways to work together.\n[/section]");
        pages.savePage(front);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();

        String body = fixture.render(blog, PageType.FRONT_DOOR);
        assertTrue(body.contains("<article class=\"st-page st-wrap\">"), "the article is the site column:\n" + body);
        assertTrue(body.contains("<h1 class=\"st-h1\">Welcome aboard</h1>"), "the title stays in the outline");
        assertTrue(Pattern.compile("<div class=\"st-prose st-page-prose pressroom-content\">\\s*"
                + "<div class=\"pb-hero pb-hero-behind\">").matcher(body).find(),
                "the hero opens the page's text:\n" + body.substring(body.indexOf("<main")));
        assertEquals(1, StringUtils.countMatches(body, "<h1"), "the page title is the one h1");
    }

    /** AC 1, render side: a value outside the lists (a hand edit, a removed choice) renders the defaults. */
    @Test
    void aStoredUnknownValueRendersTheDefaultLook() throws Exception {
        Weblog blog = fixture.blog("stunknown", "site", false);
        for (String stored : List.of("neon", "")) {
            look(blog, stored, stored, stored, stored, stored);
            for (PageType type : List.of(PageType.FRONT_DOOR, PageType.POSTS, PageType.ENTRY)) {
                List<String> classes = bodyClasses(fixture.render(blog, type), "'" + stored + "' " + type);
                assertEquals(List.of("st", "st-pal-chalk", "st-tp-system", "st-hd-inline"),
                        classes.subList(0, 4), "'" + stored + "' " + type);
                assertFalse(classes.contains("st-compact") || classes.contains("st-square"), classes.toString());
            }
        }
    }

    /**
     * A hostile name: {@code Weblog.setName} strips the tags, and what is left
     * ({@code &}, quotes, an apostrophe) is raw in the store and escaped once
     * on the way out, in the wordmark, the title and the colophon alike.
     */
    @Test
    void theWordmarkAndTitleEscapeTheBlogNameOnce() throws Exception {
        Weblog blog = fixture.blog("stescape", "site", false);
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setName("A & B's \"<b>x</b>\"<script>alert(1)</script>");
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
        String stored = TestUtils.getManagedWebsite(blog).getName();
        assertTrue(stored.contains("&") && stored.contains("\"") && !stored.contains("<"), stored);
        String escaped = StringEscapeUtils.escapeHtml4(stored);
        assertTrue(escaped.contains("&amp;") && escaped.contains("&quot;"), escaped);
        for (PageType type : List.of(PageType.FRONT_DOOR, PageType.POSTS, PageType.ENTRY, PageType.SEARCH)) {
            String body = fixture.render(blog, type);
            assertTrue(body.contains("<span class=\"st-name\">" + escaped + "</span>"), type + ":\n" + header(body));
            Matcher title = Pattern.compile("<title>(.*?)</title>").matcher(body);
            assertTrue(title.find() && title.group(1).contains(escaped), type + ": " + title);
            String colophon = body.substring(body.indexOf("class=\"colophon\""));
            assertTrue(colophon.contains(escaped), type + ": the colophon names the blog once escaped:\n" + colophon);
            assertFalse(body.contains("&amp;amp;") || body.contains("&amp;quot;"), type + ": escaped twice");
            assertFalse(body.contains("<script>alert"), type + ": not escaped");
        }
    }

    @Test
    void withNoMenuTheNavIsCategoriesAndPages() throws Exception {
        Weblog blog = fixture.blog("stnomenu", "site", false);
        String nav = nav(fixture.render(blog, PageType.POSTS));
        assertTrue(nav.contains("class=\"rCategory\""), nav);
        // the category list (its leading Posts item, the default General and the fixture's two), then the pages
        assertEquals(List.of("Posts", "General", SiteChromeFixture.CATEGORY, SiteChromeFixture.SECOND_CATEGORY,
                "About us", "Visit &amp; stay"), labels(nav));
    }

    @Test
    void withMenuRowsTheHeaderShowsExactlyTheMenu() throws Exception {
        Weblog blog = fixture.blog("stmenu", "site", false);
        WeblogMenuItem about = new WeblogMenuItem();
        about.setKind(MenuKind.PAGE);
        about.setLabel("Who we are");
        about.setPageId(TestUtils.weblogger().getWeblogPageManager()
                .getPageBySlug(TestUtils.getManagedWebsite(blog), SiteChromeFixture.PAGE_SLUG).getId());
        WeblogMenuItem elsewhere = new WeblogMenuItem();
        elsewhere.setKind(MenuKind.URL);
        elsewhere.setLabel("Elsewhere");
        elsewhere.setOutsideUrl("https://example.org/");
        TestUtils.weblogger().getWeblogMenuManager().replaceMenu(TestUtils.getManagedWebsite(blog),
                List.of(about, elsewhere));
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();

        for (PageType type : List.of(PageType.FRONT_DOOR, PageType.PAGE, PageType.POSTS, PageType.ENTRY,
                PageType.SEARCH)) {
            String body = fixture.render(blog, type);
            String nav = nav(body);
            assertEquals(List.of("Who we are", "Elsewhere"), labels(nav), type.toString());
            assertFalse(nav.contains("rCategory"), type + ": no category list beside a menu");
            assertEquals(1, StringUtils.countMatches(body, "<nav class=\"st-menu\""), type.toString());
        }
    }

    /**
     * The menu button is CSS only: the stylesheet reaches the label with
     * {@code .st-menu-toggle:focus-visible + .st-menu-btn} and the nav with
     * {@code .st-menu-toggle:checked ~ .st-menu}, so the checkbox comes first,
     * the label right after it and the nav after both, as siblings.
     */
    @Test
    void theMenuToggleComesBeforeItsButtonAndTheNav() throws Exception {
        Weblog blog = fixture.blog("sttoggle", "site", false);
        look(blog, "CHALK", "SYSTEM", "MINIMAL", "COMFORTABLE", "ROUNDED");
        for (PageType type : PageType.values()) {
            String header = header(fixture.render(blog, type));
            Matcher order = Pattern.compile("<input class=\"st-menu-toggle\" id=\"st-menu-toggle\" type=\"checkbox\">\\s*"
                    + "<label class=\"st-menu-btn\" for=\"st-menu-toggle\">.*?</label>\\s*<nav class=\"st-menu\"",
                    Pattern.DOTALL).matcher(header);
            assertTrue(order.find(), type + ":\n" + header);
        }
    }

    @Test
    void bodyCarriesWideClassOnlyForAWideBlog() throws Exception {
        Weblog blog = fixture.blog("stwide", "site", false);
        for (String width : List.of("WIDE", "STANDARD")) {
            Weblog managed = TestUtils.getManagedWebsite(blog);
            managed.setPageWidth(width);
            TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
            TestUtils.endSession(true);
            RenderingTestSupport.clearRenderCaches();
            for (PageType type : PageType.values()) {
                List<String> classes = bodyClasses(fixture.render(blog, type), width + " " + type);
                assertEquals("WIDE".equals(width), classes.contains("st-wide"), width + " " + type + " " + classes);
            }
        }
    }

    @Test
    void siteModeRendersNoPlatformPiecesAndTheMainAddressStillDoes() throws Exception {
        try (var _ = SiteChromeFixture.ssoOn()) {
            Weblog site = fixture.blog("stsitemode", "site", true);
            Weblog platform = fixture.blog("stplatform", "site", false);
            for (PageType type : PageType.values()) {
                for (String user : Arrays.asList(null, fixture.ownerName())) {
                    String label = type + (user == null ? " signed out" : " signed in");
                    String body = fixture.renderAs(user, site, type);
                    assertEquals(List.of(), SiteChromeFixture.platformPiecesIn(body), "site " + label);
                    assertEquals(List.of(), SiteChromeFixture.foreignLinksIn(site, body), "site " + label);

                    List<String> pieces = SiteChromeFixture.platformPiecesIn(fixture.renderAs(user, platform, type));
                    for (String expected : List.of("site-bar", "reader-follow", "colophon-version",
                            user == null ? "-sign-in" : "you-menu")) {
                        assertTrue(pieces.contains(expected), "platform " + label + " lacks " + expected + ": " + pieces);
                    }
                }
            }
        }
    }

    @Test
    void previewShellCarriesTheSiteClasses() throws Exception {
        Weblog blog = fixture.blog("stpreview", "site", false);
        look(blog, "EMBER", "GALLERY", "MINIMAL", "COMPACT", "SQUARE");
        RenderingTestSupport.signInAs(fixture.ownerName());
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(PREVIEW_SERVLET, "/" + blog.getHandle() + "/");
        request.setParameter("shell", "true");
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.previewServlet(), request);
        String html = response.getContentAsString();

        assertEquals(200, response.getStatus(), html);
        assertTrue(html.contains("<body class=\"st st-pal-ember st-tp-gallery st-hd-minimal st-compact st-square"), html);
        assertTrue(html.contains("site-custom.css"), "the shell links the site stylesheet:\n" + html);
        assertTrue(html.contains("<article id=\"previewArticle\" class=\"st-prose pressroom-content\""), html);
        assertFalse(html.contains("frame-ancestors"), "a meta policy cannot carry it:\n" + html);
        assertFalse(html.contains("st-header"), "a shell, not a page:\n" + html);
        assertFalse(html.contains("$model.") || html.contains("$url."), html);
    }

    @Test
    void savingASiteSettingChangesTheNextRenderOfACachedPage() throws Exception {
        Weblog blog = fixture.blog("stcached", "site", false);
        String before = cachedHome(blog);
        assertTrue(before.contains("st-pal-chalk"), header(before));
        assertEquals(before, cachedHome(blog), "the second render is the cached one");

        look(blog, "SLATE", "SYSTEM", "INLINE", "COMFORTABLE", "ROUNDED", false);

        String after = cachedHome(blog);
        assertNotEquals(before, after);
        assertTrue(after.contains("st-pal-slate"), header(after));
        assertFalse(after.contains("st-pal-chalk"), header(after));
    }

    // ---------------------------------------------------------------- helpers

    private void look(Weblog blog, String palette, String pair, String header, String density, String images)
            throws Exception {
        look(blog, palette, pair, header, density, images, true);
    }

    /** Stores the five settings as given (unchecked, as a hand edit would) through the save that bumps the stamp. */
    private void look(Weblog blog, String palette, String pair, String header, String density, String images,
            boolean clearCaches) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setSitePalette(palette);
        managed.setSiteTypePair(pair);
        managed.setSiteHeader(header);
        managed.setSiteDensity(density);
        managed.setSiteImages(images);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        if (clearCaches) {
            RenderingTestSupport.clearRenderCaches();
        }
    }

    private void setLogo(Weblog blog, String id) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(blog);
        managed.setSiteLogoId(id);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }

    /** A PDF in the blog's default folder: a file of this blog, but not an image. */
    private static String pdf(Weblog blog) throws Exception {
        MediaFileManager media = TestUtils.weblogger().getMediaFileManager();
        Weblog managed = TestUtils.getManagedWebsite(blog);
        MediaFile file = new MediaFile();
        file.setName("menu.pdf");
        file.setDirectory(media.getDefaultMediaFileDirectory(managed));
        file.setWeblog(managed);
        file.setContentType("application/pdf");
        file.setInputStream(new ByteArrayInputStream("%PDF-1.4 a menu".getBytes(StandardCharsets.US_ASCII)));
        PressroomMessages messages = new PressroomMessages();
        media.createMediaFile(managed, file, messages);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
        assertTrue(file.getId() != null && media.getMediaFile(file.getId()) != null, "the PDF was stored");
        return file.getId();
    }

    /** The blog's home, signed out, through the page cache (no skipCache). */
    private static String cachedHome(Weblog blog) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(
                "/pressroom-ui/rendering/page", "/" + blog.getHandle() + "/");
        request.removeAttribute("skipCache");
        MockHttpServletResponse response = RenderingTestSupport.execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(200, response.getStatus());
        TestUtils.endSession(true);
        return response.getContentAsString();
    }

    private static List<String> bodyClasses(String body, String label) {
        Matcher open = BODY.matcher(body);
        assertTrue(open.find(), label + ": no body tag");
        return List.of(open.group(1).split(" "));
    }

    private static String nav(String body) {
        Matcher nav = NAV.matcher(body);
        assertTrue(nav.find(), "no st-menu nav:\n" + body);
        return nav.group();
    }

    private static List<String> labels(String nav) {
        List<String> labels = new ArrayList<>();
        Matcher item = ITEM.matcher(nav);
        while (item.find()) {
            labels.add(item.group(1).trim());
        }
        return labels;
    }

    /** The header, for a failure message. */
    private static String header(String body) {
        int start = body.indexOf("<header");
        int end = body.indexOf("</header>");
        return start < 0 || end < 0 ? body : body.substring(start, end);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
