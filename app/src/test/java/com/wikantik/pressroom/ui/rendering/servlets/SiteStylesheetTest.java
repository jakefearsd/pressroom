/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package com.wikantik.pressroom.ui.rendering.servlets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The site theme's stylesheet against its approved design card and its own
 * contract: the palette and type-pair values are the card's, every palette is
 * legible, the phase-3 block properties are all mapped, and the header styles
 * and the CSS-only menu drawer are styled.
 *
 * <p>The stylesheet is read from the source tree, with the one Velocity
 * reference it carries ({@code $url.site}, the font urls) replaced by the
 * empty context path; the test asserts that reference is the only one, so
 * nothing else Velocity could expand is hiding in the file.
 */
class SiteStylesheetTest {

    private static final Path CSS = Paths.get("src/main/webapp/themes/site/site-custom.css");
    private static final Path CARD = Paths.get("..", "docs", "design", "site", "site-palettes.html");

    private static final List<String> PALETTES =
            List.of("chalk", "harbor", "linen", "sage", "plum", "newsprint", "slate", "ember");
    private static final List<String> DARK = List.of("slate", "ember");
    private static final List<String> PAIRS =
            List.of("system", "studio", "editorial", "plex", "gallery", "warm");
    private static final List<String> PALETTE_TOKENS = List.of("--s-paper", "--s-surface", "--s-ink",
            "--s-ink-soft", "--s-line", "--s-accent", "--s-accent-ink", "--s-band");
    private static final List<String> PAIR_TOKENS =
            List.of("--s-font-head", "--s-font-body", "--s-head-weight", "--s-head-tracking");
    private static final List<String> BLOCK_PROPERTIES = List.of("--pb-ink", "--pb-ink-soft",
            "--pb-surface", "--pb-line", "--pb-accent", "--pb-accent-ink", "--pb-radius", "--pb-gap",
            "--pb-font-heading", "--pb-tone-soft-bg", "--pb-tone-soft-ink", "--pb-tone-strong-bg",
            "--pb-tone-strong-ink", "--pb-tone-accent-bg", "--pb-tone-accent-ink");
    /** The theme's class vocabulary (the phase 2 class contract). */
    private static final List<String> VOCABULARY = List.of("st-skip", "st-header", "st-header-in", "st-wordmark",
            "st-logo", "st-name", "st-menu", "st-menu-toggle", "st-menu-btn", "st-main", "st-wrap", "st-prose",
            "st-reading", "st-entries", "st-entry", "st-view", "st-footer", "st-search");
    private static final Set<String> BUNDLED_FAMILIES = Set.of("Inter", "Source Serif 4", "Source Sans 3",
            "IBM Plex Serif", "IBM Plex Sans", "IBM Plex Mono", "Cormorant Garamond", "Jost",
            "DM Serif Display", "DM Sans");

    /** One rule: its selector text and its declarations in order (property, value). */
    private record Rule(String selector, List<String[]> declarations) {
        String value(String property) {
            String found = null;
            for (String[] d : declarations) {
                if (d[0].equals(property)) {
                    found = d[1];
                }
            }
            return found;
        }
    }

    private static String raw;
    private static List<Rule> rules;
    /** The rules inside the 40rem-and-below media block (also part of {@code rules}). */
    private static List<Rule> narrow;
    private static String card;

    @BeforeAll
    static void load() throws IOException {
        raw = Files.readString(CSS, StandardCharsets.UTF_8);
        card = Files.readString(CARD, StandardCharsets.UTF_8);
        String stripped = raw.replaceAll("(?s)/\\*.*?\\*/", "");
        rules = new ArrayList<>();
        narrow = new ArrayList<>();
        int mediaAt = stripped.indexOf("@media (max-width: 40rem) {");
        int mediaEnd = -1;
        if (mediaAt >= 0) {
            int depth = 0;
            for (int i = stripped.indexOf('{', mediaAt); i < stripped.length(); i++) {
                depth += stripped.charAt(i) == '{' ? 1 : stripped.charAt(i) == '}' ? -1 : 0;
                if (depth == 0) {
                    mediaEnd = i;
                    break;
                }
            }
        }
        Matcher m = Pattern.compile("([^{}]+)\\{([^{}]*)\\}").matcher(stripped);
        while (m.find()) {
            boolean inMedia = mediaAt >= 0 && m.start() > mediaAt && m.end() <= mediaEnd + 1;
            List<String[]> declarations = new ArrayList<>();
            for (String declaration : m.group(2).split(";(?![^(]*\\))")) {
                int colon = declaration.indexOf(':');
                if (colon > 0) {
                    declarations.add(new String[] {declaration.substring(0, colon).trim(),
                            declaration.substring(colon + 1).trim().replaceAll("\\s+", " ")});
                }
            }
            Rule parsed = new Rule(m.group(1).trim().replaceAll("\\s+", " "), declarations);
            rules.add(parsed);
            if (inMedia) {
                narrow.add(parsed);
            }
        }
    }

    private static Rule rule(String selector) {
        return rules.stream().filter(r -> r.selector().equals(selector)).findFirst()
                .orElseThrow(() -> new AssertionError("no rule " + selector));
    }

    private static Rule palette(String name) {
        return rule("body.st.st-pal-" + name);
    }

    private static Rule pair(String name) {
        return rule("body.st.st-tp-" + name);
    }

    // ----------------------------------------------------- the approved card

    /** name to (token to value), parsed from the card's tokens comment. */
    private static Map<String, Map<String, String>> cardBlock(String startMarker, String endMarker,
            List<String> names) {
        int open = card.indexOf("<!-- tokens");
        String comment = card.substring(open, card.indexOf("-->", open));
        String section = comment.substring(comment.indexOf(startMarker), comment.indexOf(endMarker));
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        Map<String, String> current = null;
        for (String line : section.split("\n")) {
            String t = line.trim();
            Matcher named = Pattern.compile("^(" + String.join("|", names) + ")(\\s+--.*)?$").matcher(t);
            if (named.matches()) {
                current = new LinkedHashMap<>();
                out.put(named.group(1), current);
                t = named.group(2) == null ? "" : named.group(2).trim();
            }
            if (current == null) {
                continue;
            }
            Matcher token = Pattern.compile("(--s-[a-z-]+):(.+?)(?=\\s+--s-[a-z-]+:|$)").matcher(t);
            while (token.find()) {
                current.put(token.group(1), token.group(2).trim().replaceAll("\\s+", " "));
            }
        }
        return out;
    }

    private static Map<String, Map<String, String>> cardPalettes() {
        return cardBlock("PALETTE TOKENS", "TYPEFACE-PAIR TOKENS", PALETTES);
    }

    private static Map<String, Map<String, String>> cardPairs() {
        return cardBlock("TYPEFACE-PAIR TOKENS", "GLOBAL TOKENS", PAIRS);
    }

    @Test
    void theCardParsesToEveryPaletteAndPair() {
        assertEquals(PALETTES, List.copyOf(cardPalettes().keySet()));
        cardPalettes().values().forEach(v -> assertEquals(PALETTE_TOKENS.size(), v.size(), v.toString()));
        assertEquals(PAIRS, List.copyOf(cardPairs().keySet()));
        cardPairs().values().forEach(v -> assertEquals(PAIR_TOKENS.size(), v.size(), v.toString()));
    }

    @Test
    void paletteTokensMatchTheApprovedCard() {
        cardPalettes().forEach((name, tokens) -> tokens.forEach((token, value) ->
                assertEquals(value, palette(name).value(token), name + " " + token)));
        cardPairs().forEach((name, tokens) -> tokens.forEach((token, value) ->
                assertEquals(value, pair(name).value(token), name + " " + token)));
    }

    @Test
    void everyPaletteDeclaresAllEightTokensAndEveryPairAllFour() {
        for (String name : PALETTES) {
            for (String token : PALETTE_TOKENS) {
                assertTrue(palette(name).value(token) != null, name + " lacks " + token);
            }
        }
        for (String name : PAIRS) {
            for (String token : PAIR_TOKENS) {
                assertTrue(pair(name).value(token) != null, name + " lacks " + token);
            }
        }
    }

    @Test
    void darkPalettesDeclareColorSchemeDark() {
        for (String name : PALETTES) {
            assertEquals(DARK.contains(name) ? "dark" : "light", palette(name).value("color-scheme"), name);
        }
    }

    // ------------------------------------------------------------ legibility

    private static double luminance(String hex) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c[i] = v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    private static double ratio(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    @Test
    void everyPaletteIsLegible() {
        String[][] pairs = {{"--s-ink", "--s-paper"}, {"--s-ink", "--s-surface"}, {"--s-ink", "--s-band"},
            {"--s-ink-soft", "--s-paper"}, {"--s-ink-soft", "--s-band"}, {"--s-ink-soft", "--s-surface"},
            {"--s-accent", "--s-paper"}, {"--s-accent-ink", "--s-accent"}};
        List<String> failures = new ArrayList<>();
        for (String name : PALETTES) {
            for (String[] p : pairs) {
                double r = ratio(palette(name).value(p[0]), palette(name).value(p[1]));
                if (r < 4.5) {
                    failures.add(name + " " + p[0] + " on " + p[1] + " = " + String.format("%.2f", r));
                }
            }
        }
        assertTrue(failures.isEmpty(), "approved palettes below WCAG 4.5:1 (report, do not edit): " + failures);
    }

    // -------------------------------------------------------- block contract

    @Test
    void bodyStSetsEveryBlockProperty() {
        Rule body = rule("body.st");
        Set<String> available = new TreeSet<>(body.declarations().stream().map(d -> d[0]).toList());
        for (String name : PALETTES) {
            available.addAll(palette(name).declarations().stream().map(d -> d[0]).toList());
        }
        // a token is usable only when the body defines it or every palette (or pair) does
        for (String token : PALETTE_TOKENS) {
            assertTrue(PALETTES.stream().allMatch(n -> palette(n).value(token) != null), token);
        }
        for (String token : PAIR_TOKENS) {
            assertTrue(PAIRS.stream().allMatch(n -> pair(n).value(token) != null), token);
        }
        Set<String> defined = new TreeSet<>(PALETTE_TOKENS);
        defined.addAll(PAIR_TOKENS);
        body.declarations().stream().map(d -> d[0]).filter(p -> p.startsWith("--s-")).forEach(defined::add);
        for (String property : BLOCK_PROPERTIES) {
            String value = body.value(property);
            assertTrue(value != null, "body.st does not set " + property);
            Matcher refs = Pattern.compile("var\\((--[a-z0-9-]+)").matcher(value);
            assertTrue(refs.find(), property + " references no token: " + value);
            do {
                assertTrue(refs.group(1).startsWith("--s-") && defined.contains(refs.group(1)),
                        property + " reads " + refs.group(1));
            } while (refs.find());
            assertFalse(value.matches(".*#[0-9A-Fa-f]{3,8}.*"), property + " holds a literal colour: " + value);
        }
    }

    // ------------------------------------------------------------ guard rails

    @Test
    void lightDarkAlwaysFollowsAFallback() {
        for (Rule r : rules) {
            String previous = null;
            for (String[] d : r.declarations()) {
                if (d[1].contains("light-dark(")) {
                    assertEquals(d[0], previous, "light-dark() with no fallback before it: " + r.selector());
                }
                previous = d[0];
            }
        }
    }

    @Test
    void noFreeFontOrColourFromTheMarkup() {
        Set<String> seen = new TreeSet<>();
        for (Rule r : rules) {
            if (r.selector().contains("@font-face")) {
                continue;
            }
            for (String[] d : r.declarations()) {
                if (!d[0].equals("font-family") && !d[0].equals("--s-font-head") && !d[0].equals("--s-font-body")
                        && !d[0].equals("font")) {
                    continue;
                }
                if (d[1].startsWith("var(")) {
                    continue;
                }
                Matcher quoted = Pattern.compile("\"([^\"]+)\"").matcher(d[1]);
                while (quoted.find()) {
                    seen.add(quoted.group(1));
                }
            }
        }
        List<String> unknown = new ArrayList<>();
        for (String family : seen) {
            if (!BUNDLED_FAMILIES.contains(family) && !family.equals("Segoe UI") && !family.equals("Times New Roman")) {
                unknown.add(family);
            }
        }
        assertTrue(unknown.isEmpty(), "font families outside the bundled list: " + unknown);
        assertFalse(rules.stream().filter(r -> !r.selector().contains("@font-face"))
                .flatMap(r -> r.declarations().stream())
                .anyMatch(d -> d[0].equals("font-family") && !d[1].startsWith("var(") && !d[1].startsWith("inherit")
                        && !d[1].startsWith("ui-monospace")),
                "every font-family reads a type token");
    }

    @Test
    void onlyTheFontUrlsAreVelocity() {
        String withoutUrls = raw.replace("$url.site/themes/site/fonts/", "")
                .replace("$url.site/webjars/", "");
        assertFalse(withoutUrls.contains("$"), "an unexpected Velocity reference");
        assertFalse(Pattern.compile("#[a-z]+\\(|#\\{|#\\[\\[|##").matcher(withoutUrls).find(),
                "a Velocity directive");
    }

    @Test
    void compactAndSquareOverrideOnlyTheirTokens() {
        assertEquals(List.of("--s-pad-section", "--s-gap", "--s-lh"),
                rule("body.st.st-compact").declarations().stream().map(d -> d[0]).toList());
        assertEquals(List.of("--s-radius", "--s-img-radius"),
                rule("body.st.st-square").declarations().stream().map(d -> d[0]).toList());
        assertEquals("0", rule("body.st.st-square").value("--s-radius"));
        assertEquals("0", rule("body.st.st-square").value("--s-img-radius"));
        assertEquals("var(--s-space-7)", rule("body.st.st-compact").value("--s-pad-section"));
        assertEquals("var(--s-space-4)", rule("body.st.st-compact").value("--s-gap"));
        assertEquals("1.5", rule("body.st.st-compact").value("--s-lh"));
    }

    @Test
    void wideRuleExists() {
        assertTrue(raw.contains("\nbody.st.st-wide {"), "the wide rule");
        Rule wide = rule("body.st.st-wide");
        assertEquals(List.of("--s-wrap", "--s-measure"), wide.declarations().stream().map(d -> d[0]).toList());
    }

    @Test
    void headerStylesAreAllStyled() {
        for (String selector : List.of("st-hd-inline", "st-hd-centred", "st-hd-minimal")) {
            assertTrue(rules.stream().anyMatch(r -> r.selector().contains("body.st." + selector + " ")
                    || r.selector().contains("body." + selector + " ")
                    || r.selector().contains("." + selector + " .st-header-in")), selector);
        }
        assertTrue(rules.stream().anyMatch(r -> r.selector().contains(".st-menu-toggle:checked")),
                "the drawer rule");
        assertTrue(rules.stream().anyMatch(r -> r.selector().contains(".st-menu-toggle:focus-visible + .st-menu-btn")),
                "the toggle shows focus");
        assertTrue(raw.contains("@media (max-width: 40rem)"), "the narrow collapse");
        assertTrue(rules.stream().anyMatch(r -> r.selector().equals(".st-skip")), "the skip link");
    }

    private static String display(List<Rule> in, String selector) {
        return in.stream().filter(r -> List.of(r.selector().split("\\s*,\\s*")).contains(selector)).map(r -> r.value("display"))
                .filter(v -> v != null).reduce((a, b) -> b).orElse(null);
    }

    private static List<Rule> wide() {
        return rules.stream().filter(r -> !narrow.contains(r)).toList();
    }

    /**
     * The menu toggle is a control only where its button is shown: at wide
     * widths the inline and centred headers hide the button and the checkbox
     * together (a hidden checkbox in the tab order is an invisible focus
     * stop); the minimal header shows both at every width; at 40rem and below
     * every header shows both and hides the nav until the box is checked.
     */
    @Test
    void theToggleAndItsButtonAreShownOrHiddenTogether() {
        List<Rule> wide = wide();
        assertEquals("none", display(wide, ".st-menu-btn"));
        assertEquals("none", display(wide, ".st-menu-toggle"));
        assertEquals("inline-flex", display(wide, "body.st-hd-minimal .st-menu-btn"));
        assertEquals("block", display(wide, "body.st-hd-minimal .st-menu-toggle"));
        assertEquals("none", display(wide, "body.st-hd-minimal .st-menu"));
        assertEquals("block", display(wide, "body.st-hd-minimal .st-menu-toggle:checked ~ .st-menu"));
        // no wide drawer rule reaches the inline or centred headers
        for (Rule r : wide) {
            if (r.selector().contains(".st-menu-toggle:checked")) {
                assertTrue(r.selector().contains("body.st-hd-minimal"), r.selector());
            }
        }
        assertEquals("inline-flex", display(narrow, ".st-menu-btn"));
        assertEquals("block", display(narrow, ".st-menu-toggle"));
        assertEquals("none", display(narrow, ".st-menu"));
        assertEquals("block", display(narrow, ".st-menu-toggle:checked ~ .st-menu"));
    }

    // ------------------------------------------------- the front door (cards)

    /** The rule whose selector list holds exactly {@code selector}; fails when there is none. */
    private static Rule ruleListing(List<Rule> in, String selector) {
        return in.stream().filter(r -> List.of(r.selector().split("\\s*,\\s*(?![^(]*\\))")).contains(selector))
                .reduce((a, b) -> b).orElseThrow(() -> new AssertionError("no rule for " + selector));
    }

    /**
     * Both home cards open with the header and then the hero: a page whose text starts with a
     * hero hides its own title from sight (it stays in the outline, so not display none) and
     * gives up the main column's top padding, so the hero meets the header.
     */
    @Test
    void aPageThatOpensWithAHeroHidesItsTitleFromSightOnly() {
        String opensWithHero = ":has(> .st-page-prose > .pb-hero:first-child)";
        Rule title = ruleListing(rules, ".st-page" + opensWithHero + " > .st-h1");
        assertEquals("absolute", title.value("position"), "visually hidden, not removed");
        assertEquals("1px", title.value("width"));
        assertEquals("1px", title.value("height"));
        assertEquals("hidden", title.value("overflow"));
        assertTrue(title.value("clip") != null || title.value("clip-path") != null, "clipped");
        for (Rule r : rules) {
            if (r.selector().contains(".st-h1")) {
                assertFalse("none".equals(r.value("display")) || "hidden".equals(r.value("visibility")),
                        "a page title must stay in the outline: " + r.selector());
            }
        }
        Rule main = ruleListing(rules, "body.st .st-main:has(> .st-page > .st-page-prose > .pb-hero:first-child)");
        assertEquals("0", main.value("padding-top"));
        assertEquals("0", ruleListing(rules, "body.st .st-page-prose > .pb-hero-behind:first-child").value("margin-top"));
    }

    /**
     * Maiia's card: the hero behind its text runs edge to edge, at least the hero height, under
     * the site's scrim and in the hero ink. The page's main runs the full width and clips
     * sideways (clip, not hidden: no scroll box), so the bleed never scrolls the page; the
     * article is the site column.
     */
    @Test
    void aHeroBehindItsTextBleedsToTheEdgesInTheSiteTokens() {
        Rule bleed = ruleListing(rules, "body.st .st-page-prose > .pb-hero-behind");
        assertEquals("calc(50% - 50vw)", bleed.value("margin-left"));
        assertEquals("calc(50% - 50vw)", bleed.value("margin-right"));
        assertEquals("0", bleed.value("border-radius"));
        assertEquals("var(--s-hero-min)", ruleListing(rules, "body.st .pb-hero-behind").value("min-height"));
        assertEquals("var(--s-scrim)", ruleListing(rules, "body.st .pb-hero-behind::before").value("background"));
        assertEquals("var(--s-hero-ink)", ruleListing(rules,
                "body.st .pb-hero.pb-hero-behind .pb-hero-body :is(h1, h2, h3, h4, p, li)").value("color"));
        Rule pageMain = ruleListing(rules, "body.st .st-main:has(> .st-wrap)");
        assertEquals("clip", pageMain.value("overflow-x"));
        assertEquals("none", pageMain.value("max-width"));
        Rule wrap = ruleListing(rules, ".st-wrap");
        assertEquals("var(--s-wrap)", wrap.value("max-width"));
        assertEquals("0 var(--s-pad-x)", wrap.value("padding"));
    }

    /**
     * Seen in the visual pass (SiteHomeScreensIT, 390px): phase 3 stacks a hero's parts in a
     * column at phone widths, which put a hero-behind's text at the top of the picture. On a
     * site the text stays at the foot, as on the card, at every width.
     */
    @Test
    void aHeroBehindKeepsItsTextAtTheFootAtEveryWidth() {
        Rule behind = ruleListing(rules, "body.st .pb-hero-behind");
        assertEquals("row", behind.value("flex-direction"));
        assertEquals("flex-end", behind.value("align-items"));
        assertTrue(narrow.stream().noneMatch(r -> r.selector().contains("pb-hero-behind")
                && r.value("flex-direction") != null), "no narrow rule turns it back");
    }

    /** Seen in the visual pass: a page whose text ends with a band left an empty strip above the footer; the cards' last band meets it. */
    @Test
    void aPageEndingWithABandMeetsTheFooter() {
        String endsWithBand = "body.st .st-main:has(> .st-wrap > .st-page-prose > "
                + ".pb-section:is(.pb-tone-soft, .pb-tone-strong, .pb-tone-accent):last-child)";
        assertEquals("0", ruleListing(rules, endsWithBand).value("padding-bottom"));
        assertEquals("0", ruleListing(rules, endsWithBand + " + .st-footer").value("margin-top"));
    }

    /**
     * Seen in the visual pass: phase 3's auto-fill tracks left three posts (and three grid cards)
     * in the left half of the site's column; the cards show them across it.
     */
    @Test
    void postsAndGridCardsSpreadAcrossTheColumn() {
        assertEquals("repeat(auto-fit, minmax(14rem, 1fr))",
                ruleListing(rules, "body.st .pb-posts-list").value("grid-template-columns"));
        assertEquals("repeat(auto-fit, minmax(15rem, 1fr))",
                ruleListing(rules, "body.st .pb-cards-grid").value("grid-template-columns"));
    }

    /**
     * Seen in the visual pass at 1280px: the footer's padding sat outside its centred column,
     * so its content started 32px left of the header's and the main's. Like the header, the
     * footer's inner column carries the side padding.
     */
    @Test
    void theFooterLinesUpWithTheHeaderAndTheMain() {
        assertEquals("var(--s-space-6) 0", ruleListing(rules, ".st-footer").value("padding"));
        Rule in = ruleListing(rules, ".st-footer-in");
        assertEquals("var(--s-wrap)", in.value("max-width"));
        assertEquals("0 var(--s-pad-x)", in.value("padding"));
        assertEquals("var(--s-wrap)", ruleListing(wide(), ".st-header-in").value("max-width"));
    }

    /** Seen in the visual pass: the card gives a hero's text the wider share (1.15 to .85); an even split wrapped the intro onto three lines. */
    @Test
    void aHeroBesideItsPictureGivesTheTextTheWiderShare() {
        assertEquals("1.15", ruleListing(rules, "body.st .pb-hero .pb-hero-body").value("flex-grow"));
        assertEquals(".85", ruleListing(rules, "body.st .pb-hero .pb-hero-media").value("flex-grow"));
    }

    /** Seen in the visual pass: a 44px heading crowds a 390px screen; phones take a smaller h1 (heroes and posts alike). */
    @Test
    void phonesTakeASmallerHeading() {
        assertEquals("2.25rem", ruleListing(narrow, "body.st").value("--s-fs-h1"));
    }

    /** Every --s- token the stylesheet declares is read somewhere: a token nothing reads is a setting that does nothing. */
    @Test
    void everyDeclaredTokenIsRead() {
        Set<String> declared = new TreeSet<>();
        for (Rule r : rules) {
            r.declarations().stream().map(d -> d[0]).filter(p -> p.startsWith("--s-")).forEach(declared::add);
        }
        String stripped = raw.replaceAll("(?s)/\\*.*?\\*/", "");
        List<String> unread = declared.stream().filter(t -> !stripped.contains("var(" + t + ")")
                && !stripped.contains("var(" + t + ",")).toList();
        assertTrue(declared.contains("--s-pad-section") && declared.contains("--s-fs-lede"), declared.toString());
        assertEquals(List.of(), unread, "declared and never read");
    }

    /** Compact density changes the space around sections and heroes, through --s-pad-section. */
    @Test
    void densityReachesTheBlocks() {
        assertEquals("var(--s-pad-section) 0", ruleListing(rules, "body.st .pb-hero").value("margin"));
        assertEquals("var(--s-pad-section) 0", ruleListing(rules, "body.st .st-prose > .pb-section").value("margin"));
        Rule band = ruleListing(rules,
                "body.st .st-prose > .pb-section:is(.pb-tone-soft, .pb-tone-strong, .pb-tone-accent)");
        assertEquals("0", band.value("margin"));
        assertEquals("var(--s-pad-section) 0", band.value("padding"));
        assertEquals("var(--s-fs-lede)", ruleListing(rules, "body.st .pb-hero .pb-hero-body > p").value("font-size"));
    }

    /** At 40rem and below the header, the main column and the footer share one narrower side padding. */
    @Test
    void theNarrowBlockNarrowsEverySidePaddingTogether() {
        assertEquals("var(--s-space-4)", ruleListing(narrow, "body.st").value("--s-pad-x"));
        for (Rule r : narrow) {
            String padding = r.value("padding");
            assertFalse(padding != null && padding.contains("var(--s-space-4)") && r.selector().contains("st-header-in"),
                    "the narrow header reads --s-pad-x: " + r.selector() + " " + padding);
        }
    }

    /** Every vocabulary class the stylesheet styles is one a template emits (a styled class no page carries is dead). */
    @Test
    void everyVocabularyClassIsEmitted() throws IOException {
        StringBuilder templates = new StringBuilder();
        try (var files = Files.list(CSS.getParent())) {
            for (Path vm : files.filter(f -> f.toString().endsWith(".vm")).toList()) {
                for (String line : Files.readAllLines(vm, StandardCharsets.UTF_8)) {
                    if (!line.trim().startsWith("##")) {
                        templates.append(line).append('\n');
                    }
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (String name : VOCABULARY) {
            if (!Pattern.compile("(?<![a-z-])" + name + "(?![a-z-])").matcher(templates).find()) {
                missing.add(name);
            }
        }
        assertEquals(List.of(), missing, "styled but never emitted");
    }

    @Test
    void everyVocabularyClassIsStyled() {
        String text = rules.stream().map(Rule::selector).reduce("", (a, b) -> a + "\n" + b);
        for (String name : VOCABULARY) {
            assertTrue(Pattern.compile("\\." + name + "(?![a-z-])").matcher(text).find(), name);
        }
    }
}
