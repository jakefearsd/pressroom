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
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The page-block styles and the {@code --pb-*} custom-property contract.
 *
 * <p>The base styles (the showBlockStyles macro, called by every head that ships the content
 * assets) read fifteen custom properties, each with a fallback; every shared theme sets all fifteen
 * from its own palette so the blocks follow its light/dark switch. The icons are vendored Lucide
 * files served from {@code /images/blocks/icons/}.
 */
class BlockStylesThemeContractTest {

    private static final String HANDLE = "blockstylesblog";

    private static final Path THEMES = Paths.get("src/main/webapp/themes");
    private static final Path BLOCKS = Paths.get("src/main/webapp/images/blocks");
    private static final Path ICON_LIST = Paths.get(
            "src/main/resources/com/wikantik/pressroom/business/shortcodes/block-icons.txt");

    /** The contract table, verbatim. */
    static final List<String> PROPERTIES = List.of(
            "--pb-ink", "--pb-ink-soft", "--pb-surface", "--pb-line", "--pb-accent", "--pb-accent-ink",
            "--pb-radius", "--pb-gap", "--pb-font-heading",
            "--pb-tone-soft-bg", "--pb-tone-soft-ink", "--pb-tone-strong-bg", "--pb-tone-strong-ink",
            "--pb-tone-accent-bg", "--pb-tone-accent-ink");

    private static final String SCOPE = ".qj-prose, .tg-entry-content, .pf-entry-content, "
            + ".pressroom-preview-prose, .pressroom-content";

    private static final String ICON_LINK = "images/blocks/icons.css";

    /** A class of the [video] and [audio] players: {@code .media} or {@code .media-*}. */
    private static final Pattern MEDIA_CLASS = Pattern.compile("\\.media(?![a-z0-9])|\\.media-[a-z]");

    /** One rule of the block style block, standing for the whole of it. */
    private static final String MARKER = ".pb-hero {";

    private User user;
    private Weblog weblog;

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("blockstyleuser");
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void everySharedThemeSetsEveryBlockProperty() throws IOException {
        List<Path> themes;
        try (Stream<Path> dirs = Files.list(THEMES)) {
            themes = dirs.filter(Files::isDirectory).sorted().toList();
        }
        assertEquals(5, themes.size(), "journal, portfolio, travel, frontpage, site: " + themes);
        List<String> missing = new ArrayList<>();
        for (Path theme : themes) {
            String name = theme.getFileName().toString();
            String css = Files.readString(theme.resolve(name + "-custom.css"), StandardCharsets.UTF_8);
            for (String property : PROPERTIES) {
                if (!Pattern.compile("(?m)^\\s*" + Pattern.quote(property) + "\\s*:").matcher(css).find()) {
                    missing.add(name + " lacks " + property);
                }
            }
        }
        assertTrue(missing.isEmpty(), missing.toString());
    }

    @Test
    void baseStylesReadEveryPropertyWithAFallback() throws Exception {
        String css = blockStyleBlock(render("/" + HANDLE));
        assertFalse(Pattern.compile("var\\(\\s*--pb-[a-z-]+\\s*\\)").matcher(css).find(),
                "a var(--pb-x) with no fallback leaves a surface that sets none unreadable:\n" + css);
        for (String property : PROPERTIES) {
            assertTrue(css.contains("var(" + property + ","), property + " is never read:\n" + css);
        }
    }

    @Test
    void blockStylesAreScopedToContentAndKeepThemeRulesInCharge() throws Exception {
        String css = blockStyleBlock(render("/" + HANDLE));
        Matcher rules = Pattern.compile("([^{}]+)\\{[^{}]*\\}").matcher(css.replaceAll("(?s)/\\*.*?\\*/", ""));
        int blockRules = 0;
        List<String> unscoped = new ArrayList<>();
        while (rules.find()) {
            for (String selector : rules.group(1).split(",(?![^(]*\\))")) {
                String trimmed = selector.trim();
                if (trimmed.startsWith("@media")) {
                    trimmed = trimmed.substring(trimmed.indexOf(')') + 1).trim();
                }
                if (trimmed.isEmpty() || trimmed.startsWith("body:has(")) {
                    continue; // the one page-level rule: the full-bleed band must not scroll sideways
                }
                blockRules++;
                // a block part is a pb- class, or a media class of the [video] and [audio] players
                if (!trimmed.startsWith(":where(" + SCOPE + ") ") || !trimmed.contains(".pb-") && !MEDIA_CLASS.matcher(trimmed).find()) {
                    unscoped.add(trimmed);
                }
            }
        }
        assertTrue(blockRules > 40, "expected the block rules, saw " + blockRules);
        assertTrue(unscoped.isEmpty(), "selectors outside :where(scope): " + unscoped);
        // The band paints out to the viewport edges with an outset border image (paint, not layout), so
        // it is full-bleed wherever the theme puts the content column, and needs no page-level rule.
        assertTrue(css.contains("fill 0 / 0 / 0 100vmax"), "a toned band paints full-bleed:\n" + css);
        assertFalse(css.contains("body:has("), "no page-level rule:\n" + css);
    }

    /**
     * The [video] and [audio] rules: every player class is styled, and they read only properties of the
     * contract, each with a fallback, and set none (no new --pb- property).
     */
    @Test
    void videoRulesUseOnlyPbProperties() throws Exception {
        String css = blockStyleBlock(render("/" + HANDLE)).replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher rule = Pattern.compile("([^{}]+)\\{([^{}]*)\\}").matcher(css);
        StringBuilder media = new StringBuilder();
        while (rule.find()) {
            if (MEDIA_CLASS.matcher(rule.group(1)).find()) {
                media.append(rule.group(1).trim()).append(" {").append(rule.group(2)).append("}\n");
            }
        }
        String rules = media.toString();
        for (String selector : List.of(".media {", ".media-video .media-player", ".media-audio .media-player",
                ".media-caption", ".media-fallback")) {
            assertTrue(rules.contains(selector), selector + " is not styled:\n" + rules);
        }
        for (String declaration : List.of("aspect-ratio: 16 / 9", "background: var(--pb-ink, #000)",
                "border-radius: var(--pb-radius, 6px)", "color: var(--pb-ink-soft,", "var(--pb-gap, 1.5rem)")) {
            assertTrue(rules.contains(declaration), declaration + " missing:\n" + rules);
        }
        Matcher read = Pattern.compile("var\\(\\s*(--[a-z-]+)\\s*([,)])").matcher(rules);
        int reads = 0;
        while (read.find()) {
            reads++;
            assertTrue(PROPERTIES.contains(read.group(1)), read.group(1) + " is not a contract property:\n" + rules);
            assertEquals(",", read.group(2), read.group(1) + " is read with no fallback:\n" + rules);
        }
        assertTrue(reads >= 5, rules);
        assertFalse(Pattern.compile("(?m)(^|[;{\\s])--[a-z-]+\\s*:").matcher(rules).find(),
                "the player rules set no custom property:\n" + rules);
        assertFalse(rules.contains("autoplay"), rules);
    }

    @Test
    void noLightDarkWithoutAFallbackInTheBlockStyles() throws Exception {
        String css = blockStyleBlock(render("/" + HANDLE));
        Matcher rule = Pattern.compile("\\{([^{}]*)\\}").matcher(css);
        List<String> unguarded = new ArrayList<>();
        while (rule.find()) {
            String previous = null;
            for (String declaration : rule.group(1).split(";")) {
                String trimmed = declaration.trim();
                int colon = trimmed.indexOf(':');
                if (colon < 0) {
                    continue;
                }
                String property = trimmed.substring(0, colon).trim();
                if (trimmed.contains("light-dark(") && !property.equals(previous)) {
                    unguarded.add(trimmed);
                }
                previous = property;
            }
        }
        assertTrue(unguarded.isEmpty(), "light-dark() with no fallback before it: " + unguarded);
    }

    @Test
    void iconListMatchesFilesAndStylesheet() throws IOException {
        List<String> listed = Files.readAllLines(ICON_LIST, StandardCharsets.UTF_8).stream()
                .map(String::trim).filter(line -> !line.isEmpty()).sorted().toList();
        assertTrue(listed.size() >= 40, "about 40 icons, saw " + listed.size());
        assertEquals(listed.size(), listed.stream().distinct().count(), "duplicate names");

        Path icons = BLOCKS.resolve("icons");
        List<String> files;
        try (Stream<Path> list = Files.list(icons)) {
            files = list.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".svg"))
                    .map(n -> n.substring(0, n.length() - 4)).sorted().toList();
        }
        assertEquals(listed, files, "block-icons.txt and icons/*.svg must be the same set");

        String css = Files.readString(BLOCKS.resolve("icons.css"), StandardCharsets.UTF_8);
        List<String> ruled = new ArrayList<>();
        Matcher rule = Pattern.compile("\\.pb-icon-([a-z0-9-]+)\\s*\\{").matcher(css);
        while (rule.find()) {
            ruled.add(rule.group(1));
        }
        ruled.sort(String::compareTo);
        assertEquals(listed, ruled, "icons.css needs exactly one rule per listed icon");

        for (String name : listed) {
            String svg = Files.readString(icons.resolve(name + ".svg"), StandardCharsets.UTF_8);
            assertFalse(svg.isBlank(), name + " is empty");
            assertTrue(svg.contains("<svg"), name + " is not an svg");
            assertFalse(svg.toLowerCase(java.util.Locale.ROOT).contains("<script"), name + " carries a script");
        }
        String licence = Files.readString(icons.resolve("LICENSE"), StandardCharsets.UTF_8);
        assertTrue(licence.contains("ISC"), "the ISC licence text must ship with the icons");
        assertTrue(licence.contains("MIT"), "the Feather MIT notice must ship with the icons");
    }

    @Test
    void everyHeadThatCallsTheContentAssetsLinksTheIconStylesheetOnce() throws Exception {
        for (String theme : List.of("journal", "portfolio", "travel", "frontpage", "site")) {
            switchTheme(theme);
            String head = render("/" + HANDLE);
            assertEquals(1, StringUtils.countMatches(head, ICON_LINK),
                    theme + " must link the icon stylesheet exactly once:\n" + head);
            assertEquals(1, StringUtils.countMatches(head, "/* Hero: media beside"),
                    theme + " must carry the block styles once");
            assertFalse(head.contains("#showBlockStyles") || head.contains("$url."), theme + " leaked Velocity");
        }
    }

    private static String blockStyleBlock(String body) {
        int rule = body.indexOf(MARKER);
        assertTrue(rule > 0, "no block style block:\n" + body);
        int start = body.lastIndexOf("<style>", rule);
        int end = body.indexOf("</style>", rule);
        return body.substring(start + "<style>".length(), end);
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
