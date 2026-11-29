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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.pojos.MediaFile;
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
 * Sites phase 5 across the themes (criteria 1, 3, 8 and 9 on rendered pages): a page and a post
 * holding {@code [video id= poster= captions=]} and {@code [audio id=]} over real uploaded files,
 * rendered through the real servlets (shortcodes, Markdown, the sanitizer, the theme) under journal,
 * portfolio, site, travel and frontpage. The players survive the sanitizer with their fixed
 * attributes and own-origin sources, each theme's policy admits exactly those sources, and the
 * shared block styles style every class the players carry using only {@code --pb-*} properties with
 * fallbacks.
 *
 * <p>Written after the handlers, the sanitizer change and the policy change had merged, so it passed
 * when written; it was seen failing against two deliberate breakages (a theme's {@code media-src}
 * removed, the caption rule removed) before they were put back.
 */
class ThemeVideoRenderingTest {

    private static final String HANDLE = "avthemeblog";
    private static final List<String> THEMES = List.of("journal", "portfolio", "site", "travel", "frontpage");

    private static final Pattern CSP = Pattern.compile(
            "<meta http-equiv=\"Content-Security-Policy\" content=\"([^\"]*)\">");
    /** Every URL a player element carries: its own src or poster, a source's or a track's src. */
    private static final Pattern PLAYER_URL = Pattern.compile(
            "<(?:video|audio|source|track)\\b[^>]*?\\b(?:src|poster)=\"([^\"]*)\"");
    /** The players' rules in the shared block styles: from the video and audio comment to the next blank line. */
    private static final Pattern PLAYER_RULES = Pattern.compile(
            "/\\* Video and audio:.*?\\*/(.*?)\\n\\s*\\n", Pattern.DOTALL);

    private User user;
    private Weblog weblog;
    private String video;
    private String poster;
    private String captions;
    private String audio;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("avthemeuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
        video = stored("sunset.mp4", "video/mp4", new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p'});
        poster = TestUtils.setupImageMediaFile(weblog, "poster.jpg").getId();
        TestUtils.endSession(true);
        captions = stored("de.vtt", "text/vtt",
                "WEBVTT\n\n00:00.000 --> 00:01.000\nHallo\n".getBytes(StandardCharsets.UTF_8));
        audio = stored("song.mp3", "audio/mpeg", new byte[] {'I', 'D', '3', 4, 0, 0, 0, 0, 0, 0});
        String text = "[video id=\"" + video + "\" poster=\"" + poster + "\" captions=\"" + captions
                + "\" lang=\"de\" label=\"Deutsch\"]Filmed **at dawn**[/video]\n\n"
                + "[audio id=\"" + audio + "\"]The harbour at night[/audio]";
        savePage("players", "Players", text);
        entryWithText("media-post", text);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void playerSurvivesSanitizerInEveryTheme() throws Exception {
        for (String theme : THEMES) {
            switchTheme(theme);
            for (String route : routes(theme)) {
                String body = render(route);
                String where = theme + " " + route;
                assertTrue(body.contains("<figure class=\"media media-video\"><video class=\"media-player\""
                        + " controls=\"controls\" preload=\"metadata\" playsinline=\"playsinline\""), where + ":\n" + body);
                assertTrue(body.contains(" poster=\"" + url(poster) + "?w&#61;960\""), where + " poster:\n" + body);
                assertTrue(body.contains("<source src=\"" + url(video) + "\" type=\"video/mp4\""), where);
                assertTrue(body.contains("<track kind=\"captions\" src=\"" + url(captions)
                        + "\" srclang=\"de\" label=\"Deutsch\""), where + " track:\n" + body);
                assertTrue(body.contains("<figure class=\"media media-audio\"><audio class=\"media-player\""
                        + " controls=\"controls\" preload=\"metadata\""), where + ":\n" + body);
                assertTrue(body.contains("<source src=\"" + url(audio) + "\" type=\"audio/mpeg\""), where);
                assertTrue(body.contains("<figcaption class=\"media-caption\"><p>Filmed <strong>at dawn</strong></p>"),
                        where + " caption");
                Matcher player = Pattern.compile("<(?:video|audio)\\b[^>]*>").matcher(body);
                int players = 0;
                while (player.find()) {
                    players++;
                    for (String never : List.of("autoplay", "loop", "muted")) {
                        assertFalse(player.group().contains(never), where + ": " + player.group());
                    }
                }
                assertEquals(2, players, where);
                for (String leftover : List.of("[video", "[audio", "[/video]", "[/audio]")) {
                    assertFalse(body.contains(leftover), where + " left " + leftover + " behind:\n" + body);
                }
            }
        }
    }

    /**
     * Criterion 8's rendered-page clause: each theme's policy names {@code media-src 'self'} and no
     * other media source, and every URL the players carry is a root-relative path on the blog's own
     * origin, which {@code 'self'} admits; no player needs a wider policy.
     */
    @Test
    void policyPermitsOwnOriginMediaInEveryTheme() throws Exception {
        for (String theme : THEMES) {
            switchTheme(theme);
            for (String route : routes(theme)) {
                String body = render(route);
                String where = theme + " " + route;
                String policy = cspOf(body, where);
                assertTrue(policy.contains("; media-src 'self'; "), where + ": " + policy);
                assertEquals(1, StringUtils.countMatches(policy, "media-src"), where + ": " + policy);
                Set<String> urls = new LinkedHashSet<>();
                Matcher m = PLAYER_URL.matcher(body);
                while (m.find()) {
                    urls.add(m.group(1));
                }
                assertEquals(Set.of(url(video), url(poster) + "?w&#61;960", url(captions), url(audio)), urls, where);
                for (String url : urls) {
                    assertTrue(url.startsWith("/") && !url.startsWith("//"), where + ": not own-origin: " + url);
                }
            }
        }
    }

    @Test
    void theStylesheetStylesTheFigureInEveryTheme() throws Exception {
        for (String theme : THEMES) {
            switchTheme(theme);
            String body = render(routes(theme).get(0));
            String rules = playerRules(body, theme);
            for (String selector : List.of(".media {", ".media-video .media-player {", ".media-audio .media-player {",
                    ".media-caption {", ".media-fallback {")) {
                // each rule is written ":where(<content scope>) <selector>"
                assertEquals(1, StringUtils.countMatches(rules, ") " + selector), theme + " styles " + selector + ":\n" + rules);
                assertEquals(1, StringUtils.countMatches(body, ") " + selector), theme + " carries " + selector + " once");
            }
            assertTrue(rules.contains("width: 100%;"), theme + ": the player spans its column");
        }
    }

    /** The players' rules take every colour, gap and radius from a {@code --pb-*} property, always with a fallback. */
    @Test
    void usesOnlyPbProperties() throws Exception {
        for (String theme : THEMES) {
            switchTheme(theme);
            String rules = playerRules(render(routes(theme).get(0)), theme);
            Matcher var = Pattern.compile("var\\(([^,)]*)(,?)").matcher(rules);
            int seen = 0;
            while (var.find()) {
                seen++;
                assertTrue(var.group(1).trim().startsWith("--pb-"), theme + ": " + var.group());
                assertEquals(",", var.group(2), theme + ": no fallback in " + var.group());
            }
            assertTrue(seen >= 5, theme + ": the rules read the block properties");
            assertFalse(Pattern.compile("(?m)^\\s*--").matcher(rules).find(), theme + ": the rules define no property");
            assertFalse(Pattern.compile("#[0-9a-fA-F]{3,6}\\s*;").matcher(rules.replaceAll("var\\([^)]*\\)", ""))
                    .find(), theme + ": a colour outside var():\n" + rules);
        }
    }

    // ---------------------------------------------------------------- fixture

    private static List<String> routes(String theme) {
        // frontpage is a site theme with no post permalink page
        return "frontpage".equals(theme) ? List.of("/" + HANDLE + "/players")
                : List.of("/" + HANDLE + "/players", "/" + HANDLE + "/entry/media-post");
    }

    /** The player's URL for a file, as the handlers build it: root-relative, under the context path. */
    private String url(String id) {
        String url = TestUtils.weblogger().getUrlStrategy().getMediaFileURL(weblog, id, false);
        assertTrue(url.endsWith("/" + HANDLE + "/mediaresource/" + id), url);
        return url;
    }

    private static String playerRules(String body, String where) {
        Matcher rules = PLAYER_RULES.matcher(body);
        assertTrue(rules.find(), where + " carries the player styles:\n" + body);
        return rules.group(1);
    }

    private static String cspOf(String body, String where) {
        Matcher matcher = CSP.matcher(body);
        assertTrue(matcher.find(), where + " carries a CSP meta:\n" + body);
        String csp = matcher.group(1);
        assertFalse(matcher.find(), where + " carries one CSP only");
        return csp;
    }

    /** A file of {@code type} holding {@code bytes} in the default directory; its id. */
    private String stored(String name, String type, byte[] bytes) throws Exception {
        MediaFile file = TestUtils.setupImageMediaFile(weblog, name);
        MediaFileManager media = TestUtils.weblogger().getMediaFileManager();
        MediaFile managed = media.getMediaFile(file.getId());
        managed.setContentType(type);
        media.updateMediaFile(TestUtils.getManagedWebsite(weblog), managed, new ByteArrayInputStream(bytes));
        TestUtils.endSession(true);
        return file.getId();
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
