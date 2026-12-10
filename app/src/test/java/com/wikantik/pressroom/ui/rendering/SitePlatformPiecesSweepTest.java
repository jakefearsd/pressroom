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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The inventory of platform pieces stays complete: every place a template
 * reaches outside its blog (the site's address, the discovery model, the
 * site-wide model, another blog's address, sign-in and account state, the
 * site directory, the admin) is a known (file, macro) pair below, each with
 * the one-line reason it is there and what a site (a blog with a custom
 * domain, sites phase 1) does with it. A new hit fails the build with its
 * file and line: decide whether it is a platform piece (guard it on
 * {@code siteChrome} and add its marker to
 * {@link SiteChromeFixture#PLATFORM_MARKERS}) or kept, then list it here.
 *
 * <p>Scans every {@code *.vm} under {@code webapp/themes} and
 * {@code webapp/WEB-INF/velocity}, with Velocity comments ({@code ##} and
 * block comments) blanked first. The macro of a hit is the innermost
 * {@code #macro} around it, found by matching {@code #macro}, {@code #if},
 * {@code #foreach} and {@code #define} against {@code #end}; a file whose
 * directives do not balance fails the test rather than being skipped.
 * "-" is a hit outside any macro.
 */
public class SitePlatformPiecesSweepTest {

    /** What a template uses to reach outside its blog. */
    private static final Map<String, Pattern> PROBES = probes();

    private static final String WEBLOG_VM = "WEB-INF/velocity/weblog.vm";
    private static final String SITE_SPACE_ONLY = "the site space's own pages (front page, site search), never a blog";
    private static final String ASSET = "a static asset or endpoint on the main address (PLATFORM_LINK_ALLOW), not a link";

    /**
     * Every known hit, "file#macro" to its reason. Rows refer to the plan's
     * executor-notes table (sites phase 1); Task 4 strips the template
     * pieces, Task 5 the Java models.
     */
    private static final Map<String, String> ALLOWED = allowed();

    private static Map<String, Pattern> probes() {
        Map<String, Pattern> probes = new LinkedHashMap<>();
        probes.put("absoluteSite", Pattern.compile("absoluteSite"));
        probes.put("$url.site", Pattern.compile("\\$!?\\{?url\\.site\\b"));
        probes.put("discovery.", Pattern.compile("\\$!?\\{?discovery\\."));
        probes.put("$url.login", Pattern.compile("\\$!?\\{?url\\.login\\b"));
        probes.put("$url.logout", Pattern.compile("\\$!?\\{?url\\.logout\\b"));
        probes.put("login", Pattern.compile("login", Pattern.CASE_INSENSITIVE));
        probes.put("ssoEnabled", Pattern.compile("ssoEnabled"));
        probes.put("isUserAuthenticated", Pattern.compile("isUserAuthenticated"));
        probes.put("siteDirectory", Pattern.compile("siteDirectory"));
        // beyond the plan's list, found by the Task 1 sweep:
        probes.put("$site.", Pattern.compile("\\$!?\\{?site\\."));
        probes.put("absoluteURL", Pattern.compile("absoluteURL"));
        probes.put("editEntry", Pattern.compile("editEntry"));
        probes.put("isUserAuthor", Pattern.compile("isUserAuthor\\b"));
        probes.put("isUserAuthorizedTo", Pattern.compile("isUserAuthorizedTo"));
        probes.put("$menuModel", Pattern.compile("\\$!?\\{?menuModel\\b"));
        probes.put("createEntry", Pattern.compile("createEntry"));
        probes.put("editSettings", Pattern.compile("editSettings"));
        probes.put("pressroom-ui", Pattern.compile("pressroom-ui"));
        return probes;
    }

    private static Map<String, String> allowed() {
        Map<String, String> a = new LinkedHashMap<>();
        // the favicon fallback: the showFavicon macro in weblog.vm holds the platform tag for a blog that names
        // no usable favicon; the heads call the macro and carry no literal tag. A blog's own favicon is the
        // blog's own media address (FaviconHeadRenderingTest holds that on a custom domain).
        a.put(WEBLOG_VM + "#showFavicon", "favicon fallback $url.absoluteSite/favicon.svg when the blog names no"
                + " usable favicon (per-site favicon spec); a static asset, not a link (PLATFORM_LINK_ALLOW)");
        // the frontpage theme (row 13)
        a.put("themes/frontpage/_header.vm#-", "brand link to the site, sign-in, You menu, Main menu,"
                + " Sign out and the Directory tab: row 13, guarded on siteChrome (a site's brand is the blog's home,"
                + " no account block, no Directory tab)");
        a.put("themes/frontpage/weblog.vm#-", "Latest across the site and New blogs ($site): other blogs on the"
                + " home and posts views; an amendment to row 13, guarded on siteChrome (a site lists its own posts)");
        a.put("themes/frontpage/_blogdirectory.vm#-", "the blog directory ($site, other blogs' addresses): row 13,"
                + " never reached on a site (directory.vm shows the posts view there)");
        // the owner's Edit link into the admin, on each entry of a list
        for (String theme : List.of("journal", "portfolio", "site", "travel")) {
            a.put("themes/" + theme + "/_day.vm#-", "the owner's Edit link ($url.editEntry, the admin): an amendment"
                    + " (row 16), guarded on the entry's weblog's siteChrome");
        }
        // shared templates outside the blog themes
        a.put("WEB-INF/velocity/templates/error-page.vm#-", "the error page's link home: not a blog page");
        a.put("WEB-INF/velocity/templates/feeds/site-entries-atom.vm#-", "the site-wide feed: not a blog page");
        a.put("WEB-INF/velocity/templates/weblog/site-styles.vm#-", "the site pages' fonts: " + SITE_SPACE_ONLY);
        a.put("WEB-INF/velocity/templates/weblog/site-search.vm#-", SITE_SPACE_ONLY + "; its head keeps the platform"
                + " favicon tag as literal markup, no blog being in scope");
        a.put("WEB-INF/velocity/templates/weblog/discovery.vm#-", SITE_SPACE_ONLY + "; its head keeps the platform"
                + " favicon tag as literal markup, no blog being in scope");
        a.put("WEB-INF/velocity/templates/weblog/discovery.vm#fdMedia", SITE_SPACE_ONLY);
        a.put("WEB-INF/velocity/templates/weblog/discovery.vm#fdKicker", SITE_SPACE_ONLY);
        a.put("WEB-INF/velocity/templates/weblog/discovery.vm#fdSpot", SITE_SPACE_ONLY);
        a.put("WEB-INF/velocity/templates/weblog/discovery.vm#fdSubscribe", SITE_SPACE_ONLY);
        // weblog.vm, the shared macros
        a.put(WEBLOG_VM + "#showGalleryAssets", "photoswipe from $url.site/webjars: " + ASSET);
        a.put(WEBLOG_VM + "#showMapAssets", "leaflet from $url.site/pressroom-ui/scripts: " + ASSET);
        a.put(WEBLOG_VM + "#showContentAssets", "pressroom-content.js from $url.site/pressroom-ui/scripts: " + ASSET);
        a.put(WEBLOG_VM + "#showBlockStyles", "the page blocks' icon stylesheet from $url.site/images/blocks (sites"
                + " phase 3): a static asset, not a link; /images is not control plane, so it stays on a site's"
                + " own domain");
        a.put(WEBLOG_VM + "#showPageMenu", "legacy rNavigationBar (site link, new entry, settings, sign in/out): row 15,"
                + " no bundled caller but a documented custom-theme API, so guarded on siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showAuthorMenu", "the authoring menu into the admin: a custom-theme API with no bundled"
                + " caller (amendment, row 15), guarded on siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showAdminMenu", "the admin menu: a custom-theme API with no bundled caller (amendment,"
                + " row 15), guarded on siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showSiteFooter", "row 14 (siteDirectory.rol): " + SITE_SPACE_ONLY);
        a.put(WEBLOG_VM + "#showAudienceAssets", "the contact form's endpoint check (kept: " + ASSET + ") and the"
                + " comment script's endpoint checks (row 7: the comment block of this shared script is guarded on"
                + " siteChrome; a site has no comments slot, Open Question A)");
        a.put(WEBLOG_VM + "#showSubscribeForm", "the subscribe form's $url.site/newsletter/subscribe endpoint: " + ASSET);
        a.put(WEBLOG_VM + "#srPageHit", "a site-wide page hit names its blog: row 11, no other blog in SITE (Task 5)");
        a.put(WEBLOG_VM + "#srHit", "an other-blog hit names its blog: row 11, no other blog in SITE (Task 5)");
        a.put(WEBLOG_VM + "#showSiteBar", "the site bar: row 1, guarded on siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showAccountLinks", "account and sign-in links: row 2, guarded on siteChrome: nothing in"
                + " SITE");
        a.put(WEBLOG_VM + "#showGoogleSignInAssets", "sign-in assets and the reader stylesheet: row 5, guarded on"
                + " siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showMoreFromSite", "More from the site: row 8, guarded on siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showPlacesNudge", "the Places sign-in nudge: row 8, guarded on siteChrome: nothing in"
                + " SITE");
        a.put(WEBLOG_VM + "#showPlacesYouveBeen", "Places you've been and its recorder: row 8, guarded on siteChrome:"
                + " nothing in SITE");
        a.put(WEBLOG_VM + "#showYouMenu", "the You menu: row 2, guarded on siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showReaderRows", "Continue reading / From blogs you follow: row 4, guarded on"
                + " siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showReaderEntryMark", "the reader's read mark: row 5, off on a site through"
                + " UtilitiesModel.readerStateOn (no reader state on a custom domain)");
        a.put(WEBLOG_VM + "#showPlacesSource", "the Places server source: row 8, off on a site through"
                + " UtilitiesModel.readerStateOn, and its only blog caller (the showMoreFromSite macro) renders nothing"
                + " there");
        a.put(WEBLOG_VM + "#showReaderScript", "the reader script, stub and pressroom-reader.js: row 5, guarded on"
                + " siteChrome: nothing in SITE");
        a.put(WEBLOG_VM + "#showColophon", "the colophon's account links, version and release date: row 9, guarded"
                + " on siteChrome; copyright and privacy stay");
        return a;
    }

    @Test
    void noTemplatePieceLinksOutsideTheBlogUnlessListed() throws IOException {
        Path webapp = webappRoot();
        List<Path> templates = new ArrayList<>();
        for (String root : List.of("themes", "WEB-INF/velocity")) {
            try (Stream<Path> files = Files.walk(webapp.resolve(root))) {
                files.filter(path -> path.toString().endsWith(".vm")).sorted().forEach(templates::add);
            }
        }
        assertTrue(templates.size() > 30, "found too few templates under " + webapp + ": " + templates);

        List<String> unlisted = new ArrayList<>();
        List<String> unbalanced = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Path template : templates) {
            String file = webapp.relativize(template).toString().replace('\\', '/');
            String code = blankComments(Files.readString(template, StandardCharsets.UTF_8));
            String[] macroAt = macroAtEachOffset(code, file, unbalanced);
            for (Map.Entry<String, Pattern> probe : PROBES.entrySet()) {
                Matcher hit = probe.getValue().matcher(code);
                while (hit.find()) {
                    String key = file + "#" + macroAt[hit.start()];
                    seen.add(key);
                    if (!ALLOWED.containsKey(key)) {
                        unlisted.add(key + " line " + lineOf(code, hit.start()) + ": " + probe.getKey()
                                + " in \"" + lineText(code, hit.start()) + "\"");
                    }
                }
            }
        }
        List<String> stale = new ArrayList<>(ALLOWED.keySet());
        stale.removeAll(seen);

        assertTrue(unbalanced.isEmpty(), "could not place hits in these templates (directives do not balance):\n  "
                + String.join("\n  ", unbalanced));
        assertTrue(unlisted.isEmpty(), "a template reaches outside its blog in a place the platform-piece inventory"
                + " does not list (guard it on siteChrome and add a marker, or list it with a reason):\n  "
                + String.join("\n  ", unlisted));
        assertTrue(stale.isEmpty(), "listed but no longer found (remove the entry):\n  " + String.join("\n  ", stale));
    }

    /**
     * The platform favicon tag is written in exactly three places: the
     * showFavicon macro, and the two heads with no blog in scope (the
     * discovery page and the site search). A head that carries its own copy
     * would ignore the blog's favicon.
     */
    @Test
    void onlyTheMacroAndTheTwoSiteSpaceHeadsNameTheFaviconFile() throws IOException {
        Path webapp = webappRoot();
        Set<String> expected = Set.of(WEBLOG_VM, "WEB-INF/velocity/templates/weblog/discovery.vm",
                "WEB-INF/velocity/templates/weblog/site-search.vm");
        Set<String> found = new LinkedHashSet<>();
        for (String root : List.of("themes", "WEB-INF/velocity")) {
            try (Stream<Path> files = Files.walk(webapp.resolve(root))) {
                for (Path template : files.filter(path -> path.toString().endsWith(".vm")).sorted().toList()) {
                    if (blankComments(Files.readString(template, StandardCharsets.UTF_8)).contains("favicon.svg")) {
                        found.add(webapp.relativize(template).toString().replace('\\', '/'));
                    }
                }
            }
        }
        assertEquals(expected, found);
    }

    /** The template text with every Velocity comment replaced by spaces, newlines kept, offsets unchanged. */
    public static String blankComments(String text) {
        StringBuilder code = new StringBuilder(text);
        int i = 0;
        while (i < code.length() - 1) {
            if (code.charAt(i) == '#' && code.charAt(i + 1) == '#') {
                int end = code.indexOf("\n", i);
                end = end < 0 ? code.length() : end;
                blank(code, i, end);
                i = end;
            } else if (code.charAt(i) == '#' && code.charAt(i + 1) == '*') {
                int close = code.indexOf("*#", i + 2);
                int end = close < 0 ? code.length() : close + 2;
                blank(code, i, end);
                i = end;
            } else {
                i++;
            }
        }
        return code.toString();
    }

    private static void blank(StringBuilder code, int from, int to) {
        for (int k = from; k < to; k++) {
            if (code.charAt(k) != '\n') {
                code.setCharAt(k, ' ');
            }
        }
    }

    private static final Pattern DIRECTIVE = Pattern.compile("#\\{?([a-zA-Z][a-zA-Z0-9_]*)\\}?");
    private static final Pattern MACRO_NAME = Pattern.compile("\\G\\s*\\(\\s*([a-zA-Z][a-zA-Z0-9_]*)");

    /** The innermost macro around each offset of {@code code}, "-" outside any. */
    static String[] macroAtEachOffset(String code, String file, List<String> unbalanced) {
        String[] macroAt = new String[code.length() + 1];
        Deque<String> blocks = new ArrayDeque<>();
        Deque<String> macros = new ArrayDeque<>();
        int filled = 0;
        Matcher directive = DIRECTIVE.matcher(code);
        while (directive.find()) {
            String name = directive.group(1).toLowerCase(Locale.ROOT);
            String current = macros.isEmpty() ? "-" : macros.peek();
            for (; filled < directive.start(); filled++) {
                macroAt[filled] = current;
            }
            switch (name) {
                case "macro" -> {
                    Matcher macroName = MACRO_NAME.matcher(code);
                    macroName.region(directive.end(), code.length());
                    String macro = macroName.lookingAt() ? macroName.group(1) : "?";
                    blocks.push("macro");
                    macros.push(macro);
                }
                case "if", "foreach", "define" -> blocks.push(name);
                case "end" -> {
                    if (blocks.isEmpty()) {
                        unbalanced.add(file + " line " + lineOf(code, directive.start()) + ": #end without a block");
                        return fill(macroAt, filled, "-");
                    }
                    if ("macro".equals(blocks.pop())) {
                        macros.pop();
                    }
                }
                default -> {
                    // #else, #elseif, #set, macro calls and colours like #fff open nothing
                }
            }
        }
        if (!blocks.isEmpty()) {
            unbalanced.add(file + ": " + blocks.size() + " block(s) never closed, innermost #" + blocks.peek());
        }
        return fill(macroAt, filled, macros.isEmpty() ? "-" : macros.peek());
    }

    private static String[] fill(String[] macroAt, int from, String value) {
        for (int k = from; k < macroAt.length; k++) {
            macroAt[k] = value;
        }
        return macroAt;
    }

    private static int lineOf(String code, int offset) {
        int line = 1;
        for (int k = 0; k < offset; k++) {
            if (code.charAt(k) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static String lineText(String code, int offset) {
        int start = code.lastIndexOf('\n', offset) + 1;
        int end = code.indexOf('\n', offset);
        String line = code.substring(start, end < 0 ? code.length() : end).strip();
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }

    private static Path webappRoot() {
        Path candidate = Path.of("src", "main", "webapp");
        if (!Files.isDirectory(candidate)) {
            candidate = Path.of("app", "src", "main", "webapp");
        }
        return candidate.toAbsolutePath();
    }
}
