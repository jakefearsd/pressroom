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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The style rules behind the reader pages' usability criteria
 * (docs/superpowers/specs/2026-12-22-usability-wave-design.md, "Reader
 * pages"), read from the stylesheets: a unit test has no layout, so each test
 * pins the declaration a browser was seen to need.
 */
class ReaderPageStylesTest {

    private static final Path WEBAPP = Path.of("src/main/webapp");
    private static final Path MACROS = WEBAPP.resolve("WEB-INF/velocity/weblog.vm");
    private static final Path SITE_STYLES = WEBAPP.resolve("WEB-INF/velocity/templates/weblog/site-styles.vm");

    private static final Pattern RULE = Pattern.compile("([^{}]+)\\{([^{}]*)}");

    /** Every place a reader meets a title, or a page's name in the nav, by theme. */
    private static final Map<String, List<String>> TITLES = Map.of(
            "journal", List.of(".page-trail", ".qj-site", ".qj-nav", ".qj-title", ".qj-h1", ".qj-step-title"),
            "travel", List.of(".page-trail", ".tg-name", ".tg-nav", ".tg-card-title", ".tg-entry-title", ".tg-step-title"),
            "portfolio", List.of(".page-trail", ".pf-name", ".pf-nav", ".pf-card-title", ".pf-entry-title", ".pf-step-title"),
            "site", List.of(".page-trail", ".st-menu", ".st-entry .st-title", ".st-h1", ".st-step-title"),
            "frontpage", List.of(".page-trail", ".fd-site", ".fd-tabs", ".fd-page-title"));

    /** R2: a word longer than the line breaks; it never widens the page. */
    @Test
    void aLongWordInATitleBreaksInEveryTheme() throws IOException {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, List<String>> theme : TITLES.entrySet()) {
            for (String selector : theme.getValue()) {
                if (!declares(theme(theme.getKey()), selector, "overflow-wrap", "anywhere")) {
                    missing.add(theme.getKey() + " " + selector);
                }
            }
        }
        assertEquals(List.of(), missing, "titles a long word can push wider than a phone");
        String shared = contentAssets();
        for (String selector : List.of(".search-hits", ".strand-bar", ".pressroom-content > h1")) {
            assertTrue(declares(shared, selector, "overflow-wrap", "anywhere"), selector);
        }
    }

    /**
     * R3: the prose's {@code overflow-wrap: anywhere} is inherited and lets a
     * cell shrink to one letter; the table scrolls only if its words hold.
     */
    @Test
    void aTableCellNeverBreaksAWordToFit() throws IOException {
        String css = contentAssets();
        Matcher cells = Pattern.compile(":where\\(\\$pressroomContentScope\\) th,\\s*"
                + ":where\\(\\$pressroomContentScope\\) td \\{([^}]*)}").matcher(css);
        assertTrue(cells.find(), "the cells' rule");
        assertTrue(cells.group(1).contains("overflow-wrap: break-word"), cells.group(1));
    }

    /** R4: what follows a portfolio post is as wide as the post's text. */
    @Test
    void portfolioLinesUpWhatFollowsAPost() throws IOException {
        String css = theme("portfolio");
        Matcher rule = Pattern.compile("body\\.pf \\.pf-main-entry > :is\\(([^)]*)\\) \\{([^}]*)}").matcher(css);
        assertTrue(rule.find(), "a rule for what the after-entry macro prints");
        for (String part : List.of(".entry-share", ".entry-more", ".entry-subscribe", ".entry-save-row",
                ".reader-follow-line")) {
            assertTrue(rule.group(1).contains(part), part);
        }
        assertTrue(rule.group(2).contains("max-width: calc(var(--pf-measure) - 2.5rem)"), rule.group(2));
        assertTrue(rule.group(2).contains("margin-left: auto"), rule.group(2));
    }

    /**
     * R7: the header's search button is hidden only while it has no focus, and
     * is out of the flow either way, so showing it moves nothing. R19: a hint
     * longer than its box ends in an ellipsis.
     */
    @ParameterizedTest
    @CsvSource({"journal,.qj-head", "travel,.tg-header", "portfolio,.pf-header", "front,.fd-mast"})
    void theSearchButtonShowsWhileItHasFocus(String theme, String header) throws IOException {
        String css = "front".equals(theme) ? read(SITE_STYLES) : theme(theme);
        assertTrue(declares(css, header + " .site-search-go:not(:focus)", "clip-path", "inset(50%)"),
                "hidden only without focus");
        assertFalse(declares(css, header + " .site-search-go", "clip-path", "inset(50%)"), "never hidden outright");
        assertTrue(declares(css, header + " .site-search-go", "position", "absolute"), "out of the flow");
        assertTrue(declares(css, header + " .site-search", "position", "relative"), "placed over the box's end");
        assertTrue(declares(css, header + " .site-search input", "text-overflow", "ellipsis"), "the hint");
    }

    /** R19 on the site theme, whose button is always visible. */
    @Test
    void theSiteThemesSearchHintEndsInAnEllipsis() throws IOException {
        assertTrue(declares(theme("site"), ".st-search input[type=search]", "text-overflow", "ellipsis"));
    }

    /** R10: the shared print rules leave the post and take the website away. */
    @Test
    void aPrintedPostIsThePost() throws IOException {
        String print = printBlock(macro("showContentAssets"));
        Matcher hidden = Pattern.compile("([^{}]+)\\{\\s*display: none !important;\\s*}").matcher(print);
        assertTrue(hidden.find(), print);
        List<String> selectors = List.of(hidden.group(1).strip().split(",\\s*"));
        for (String gone : List.of("nav", "form", "button", "footer aside", ".newsletter-prompt", ".colophon-meta",
                ".pressroom-code-bar", ".pressroom-code-lines")) {
            assertTrue(selectors.contains(gone), gone + " in " + selectors);
        }
        // the shared parts that are sections or paragraphs, each in its own macro
        assertTrue(printBlock(macro("showBlogLine")).contains(".blog-line"));
        assertTrue(printBlock(macro("showAfterEntry")).contains(".entry-more, .entry-subscribe"));
        assertTrue(printBlock(macro("showComments")).contains(".comments"));
        assertTrue(printBlock(read(WEBAPP.resolve("pressroom-ui/styles/pressroom-reader.css"))).contains(".reader-row"));
        assertTrue(print.contains("white-space: pre-wrap"), "code wraps on paper: " + print);
    }

    /** R10: a dark theme prints dark on white. */
    @Test
    void theDarkLooksPrintDarkOnWhite() throws IOException {
        String portfolio = printBlock(theme("portfolio"));
        assertTrue(portfolio.contains("color-scheme: light"), portfolio);
        assertTrue(portfolio.contains("--pf-bg: #ffffff"), portfolio);
        assertTrue(portfolio.contains("--pf-fg: #0e0e10"), portfolio);
        String site = printBlock(theme("site"));
        assertTrue(site.contains(".st-pal-slate") && site.contains(".st-pal-ember"), site);
        assertTrue(site.contains("color-scheme: light"), site);
    }

    /** R22: the front page's second blog hue as 12px text on the page. */
    @Test
    void theFrontPagesBlogHuesReachTheContrastOfText() throws IOException {
        String css = read(SITE_STYLES);
        String light = css.substring(css.indexOf(":root {"), css.indexOf("@media (prefers-color-scheme: dark)"));
        String paper = token(light, "--paper");
        for (int hue = 1; hue <= 6; hue++) {
            double ratio = contrast(token(light, "--b" + hue), paper);
            assertTrue(ratio >= 4.5, "--b" + hue + " on --paper is " + ratio);
        }
    }

    /** R22: a hint takes the theme's muted ink, not the browser's grey, on a dark surface. */
    @Test
    void theDarkThemesHintsUseTheirOwnMutedInk() throws IOException {
        String portfolio = theme("portfolio");
        assertTrue(declares(portfolio, "body.pf ::placeholder", "color", "var(--pf-muted)"), "portfolio");
        double ratio = contrast(token(portfolio, "--pf-muted"), token(portfolio, "--pf-surface"));
        assertTrue(ratio >= 4.5, "--pf-muted on --pf-surface is " + ratio);
        assertTrue(declares(theme("site"), "body.st ::placeholder", "color", "var(--s-ink-soft)"), "site");
    }

    // ------------------------------------------------------------- helpers

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
    }

    private static String theme(String name) throws IOException {
        return read(WEBAPP.resolve("themes").resolve(name).resolve(name + "-custom.css"));
    }

    /** The content-assets macro, which every bundled head calls. */
    private static String contentAssets() throws IOException {
        return macro("showContentAssets");
    }

    /** One macro of weblog.vm, to the next one's definition. */
    private static String macro(String name) throws IOException {
        String vm = read(MACROS);
        Matcher start = Pattern.compile("#macro\\(" + name + "[ )]").matcher(vm);
        assertTrue(start.find(), "no macro " + name);
        int next = vm.indexOf("\n#macro(", start.end());
        return vm.substring(start.start(), next < 0 ? vm.length() : next);
    }

    /** The body of the first print block. */
    private static String printBlock(String css) {
        int start = css.indexOf("@media print");
        assertTrue(start >= 0, "no @media print block");
        int depth = 0;
        for (int i = css.indexOf('{', start); i < css.length(); i++) {
            if (css.charAt(i) == '{') {
                depth++;
            } else if (css.charAt(i) == '}' && --depth == 0) {
                return css.substring(css.indexOf('{', start) + 1, i);
            }
        }
        throw new AssertionError("unbalanced print block");
    }

    /** Whether some rule lists exactly this selector and makes this declaration. */
    private static boolean declares(String css, String selector, String property, String value) {
        Matcher rule = RULE.matcher(css);
        while (rule.find()) {
            for (String listed : rule.group(1).split(",")) {
                if (listed.strip().equals(selector)
                        && Pattern.compile("(?:^|[;\\s])" + Pattern.quote(property) + ":\\s*" + Pattern.quote(value))
                                .matcher(rule.group(2)).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String token(String css, String name) {
        Matcher m = Pattern.compile(Pattern.quote(name) + ":\\s*(#[0-9A-Fa-f]{6})").matcher(css);
        assertTrue(m.find(), "no " + name);
        return m.group(1);
    }

    private static double contrast(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + .05) / (Math.min(la, lb) + .05);
    }

    private static double luminance(String hex) {
        double[] weight = {.2126, .7152, .0722};
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            double c = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            sum += weight[i] * (c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4));
        }
        return sum;
    }
}
