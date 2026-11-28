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
package com.wikantik.pressroom.ui.rendering.servlets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.pojos.WeblogPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Page blocks end to end on every shared theme (Phase 2 criterion 4, Phase 3 criterion 1): a page
 * and a post whose text holds all six blocks, one nested ({@code [section]} holding
 * {@code [cards]}), rendered through the real servlets under journal, portfolio, site, travel and
 * frontpage. The block markup is there and unchanged, the head carries the base block styles and
 * the icon stylesheet link once, the theme's own stylesheet sets all fifteen {@code --pb-*}
 * properties, nothing from Velocity leaks, and the Content-Security-Policy is the one the theme's
 * template has always carried (no block needs a wider one; this phase edits no CSP).
 *
 * <p>The page body has no image: block images are covered with a mocked tier in the handler tests.
 */
class BlockThemeRenderingTest {

    private static final String HANDLE = "blockthemeblog";

    private static final Path THEMES = Paths.get("src/main/webapp/themes");

    private static final String BLOCKS = String.join("\n\n",
            "[hero side=\"left\" action=\"Read more\" href=\"about\"]Welcome **home**[/hero]",
            "[features columns=\"3\"][feature icon=\"star\" title=\"Fast\"]Quick.[/feature]"
                    + "[feature title=\"Safe\"]Careful.[/feature][/features]",
            "[section tone=\"soft\"]\nInside the band.\n\n"
                    + "[cards style=\"grid\"][card title=\"One\" href=\"about\"]First.[/card][/cards]\n[/section]",
            "[timeline][event when=\"2020\" title=\"Began\" place=\"Here\"]Started.[/event][/timeline]",
            "[posts count=\"2\" title=\"Latest\"]");

    /** Every class the documented markup of the six blocks carries, at least once on the page. */
    private static final List<String> MARKUP = List.of(
            "class=\"pb-hero pb-hero-left\"", "class=\"pb-hero-body\"", "class=\"pb-button\"",
            "class=\"pb-features pb-cols-3\"", "class=\"pb-feature\"", "class=\"pb-icon pb-icon-star\"",
            "class=\"pb-feature-title\"", "class=\"pb-section pb-tone-soft\"", "class=\"pb-section-inner\"",
            "class=\"pb-cards-grid\"", "class=\"pb-card\"", "class=\"pb-card-title\"",
            "class=\"pb-timeline\"", "class=\"pb-event\"", "class=\"pb-event-when\"",
            "class=\"pb-event-title\"", "class=\"pb-posts\"", "class=\"pb-posts-list\"", "class=\"pb-post\"");

    private static final Pattern CSP = Pattern.compile(
            "<meta http-equiv=\"Content-Security-Policy\" content=\"[^\"]*\">");

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("blockthemeuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
        savePage("about", "About", "Plain page.");
        savePage("blocks", "Blocks", BLOCKS);
        entryWithText("block-post", BLOCKS);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void everySharedThemeRendersEveryBlockInAPageAndAPost() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage")) {
            switchTheme(theme);
            String plain = render("/" + HANDLE + "/about");
            // frontpage is a site theme: its home lists posts but it has no post permalink page
            List<String> routes = "frontpage".equals(theme)
                    ? List.of("/" + HANDLE + "/blocks")
                    : List.of("/" + HANDLE + "/blocks", "/" + HANDLE + "/entry/block-post");
            for (String route : routes) {
                String body = render(route);
                String where = theme + " " + route;
                for (String markup : MARKUP) {
                    assertTrue(body.contains(markup), where + " lacks " + markup + ":\n" + body);
                }
                assertTrue(body.contains("Welcome <strong>home</strong>"), where + ": block Markdown\n" + body);
                assertTrue(body.contains("Inside the band."), where);
                assertFalse(body.matches("(?s).*\\[/?(hero|features|feature|section|cards|card|timeline|event|posts)[ \\]].*"),
                        where + " left shortcode text behind:\n" + body);
                assertEquals(1, StringUtils.countMatches(body, "/* Hero: media beside"),
                        where + " must carry the base block styles once");
                assertEquals(1, StringUtils.countMatches(body, "images/blocks/icons.css"),
                        where + " must link the icon stylesheet once");
                assertNoVelocityLeak(body, where);
                assertEquals(cspOf(plain, theme + " plain page"), cspOf(body, where),
                        where + ": blocks must not change the CSP");
            }
        }
    }

    /**
     * The players load their file from the blog's own origin (a root-relative media URL), and the
     * policy starts from {@code default-src 'none'}, so every shared theme must name exactly
     * {@code media-src 'self'} or the browser blocks every [video] and [audio] player silently.
     * The page carries no uploaded file here, so the source is the policy's side of the check.
     */
    @Test
    void renderedPagePolicyPermitsThePlayerSourceOnEverySharedTheme() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage")) {
            switchTheme(theme);
            String csp = cspOf(render("/" + HANDLE + "/blocks"), theme);
            assertTrue(csp.contains("img-src * data:; media-src 'self'; "), theme + ": media-src follows img-src");
            assertEquals(1, StringUtils.countMatches(csp, "media-src"), theme + ": one media-src");
        }
    }

    /**
     * The [video] and [audio] players' rules ride in the same shared block styles on every shared
     * theme, once (their markup is covered with a mocked tier in the handler tests: this page has no
     * uploaded file).
     */
    @Test
    void everySharedThemeCarriesThePlayerStylesOnce() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage")) {
            switchTheme(theme);
            String body = render("/" + HANDLE + "/blocks");
            for (String rule : List.of(".media-video .media-player {", ".media-audio .media-player {",
                    ".media-caption {")) {
                assertEquals(1, StringUtils.countMatches(body, rule), theme + " must carry " + rule + " once:\n" + body);
            }
            assertNoVelocityLeak(body, theme);
        }
    }

    @Test
    void theCspIsTheOneEachThemeTemplateAlwaysCarried() throws Exception {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage")) {
            switchTheme(theme);
            String csp = cspOf(render("/" + HANDLE + "/blocks"), theme);
            String source = Files.readString(THEMES.resolve(theme).resolve(
                    "frontpage".equals(theme) ? "_header.vm" : "page.vm"), StandardCharsets.UTF_8);
            Matcher pinned = CSP.matcher(source);
            assertTrue(pinned.find(), theme + " template carries its CSP");
            assertEquals(pinned.group(), csp, theme + " page CSP is the template's, byte for byte");
            assertTrue(csp.contains("img-src * data:;"), theme + ": block images need nothing wider");
        }
    }

    @Test
    void everySharedThemeStylesheetDeclaresAllFifteenProperties() throws IOException {
        for (String theme : List.of("journal", "portfolio", "site", "travel", "frontpage")) {
            String css = Files.readString(THEMES.resolve(theme).resolve(theme + "-custom.css"), StandardCharsets.UTF_8);
            assertEquals(15, BlockStylesThemeContractTest.PROPERTIES.size());
            for (String property : BlockStylesThemeContractTest.PROPERTIES) {
                assertTrue(Pattern.compile("(?m)^\\s*" + Pattern.quote(property) + "\\s*:").matcher(css).find(),
                        theme + " lacks " + property);
            }
        }
    }

    private static void assertNoVelocityLeak(String body, String where) {
        assertFalse(body.contains("#show") || body.contains("#set(") || body.contains("$url.")
                || body.contains("$utils.") || body.contains("$pressroom") || body.contains("$entry."), where);
    }

    private static String cspOf(String body, String where) {
        Matcher matcher = CSP.matcher(body);
        assertTrue(matcher.find(), where + " carries a CSP meta:\n" + body);
        String csp = matcher.group();
        assertFalse(matcher.find(), where + " carries one CSP only");
        return csp;
    }

    private void savePage(String slug, String title, String content) throws Exception {
        WeblogPage page = new WeblogPage();
        page.setWeblog(TestUtils.getManagedWebsite(weblog));
        page.setSlug(slug);
        page.setTitle(title);
        page.setContent(content);
        page.setStatus(WeblogPage.PubStatus.PUBLISHED);
        TestUtils.weblogger().getWeblogPageManager().savePage(page);
        TestUtils.weblogger().flush();
        TestUtils.endSession(true);
    }

    private void entryWithText(String anchor, String text) throws Exception {
        WeblogEntry entry = TestUtils.setupWeblogEntry(anchor, weblog, user);
        WeblogEntryManager mgr = TestUtils.weblogger().getWeblogEntryManager();
        WeblogEntry managed = mgr.getWeblogEntry(entry.getId());
        managed.setText(text);
        mgr.saveWeblogEntry(managed);
        TestUtils.endSession(true);
    }

    private String render(String pathInfo) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport
                .anonymousGet("/pressroom-ui/rendering/page", pathInfo);
        MockHttpServletResponse response = RenderingTestSupport
                .execute(RenderingTestSupport.pageServlet(), request);
        assertEquals(200, response.getStatus(), "page must render for " + pathInfo);
        return response.getContentAsString();
    }

    private void switchTheme(String themeName) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme(themeName);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }
}
