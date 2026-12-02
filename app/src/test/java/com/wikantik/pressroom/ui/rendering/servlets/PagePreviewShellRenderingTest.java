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

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.rendering.StrictReferences;
import com.wikantik.pressroom.ui.rendering.velocity.InvalidReferenceRecorder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The page editor's preview shell ({@code ?shell=true&kind=page}): a page is laid out by the theme's
 * page template, not by a post's reading column, so its preview needs a shell shaped like that page.
 * Two rungs, as for the entry shell ({@link PreviewShellRenderingTest}): the theme's own
 * {@code _previewPage} (site ships one: its {@code page.vm} with the article emptied), else the shared
 * {@code templates/weblog/previewPage.vm}, a wide column. Both carry the page title the editor sends
 * ({@code #previewTitle}) and the article it fills ({@code #previewArticle}).
 *
 * <p>The entry shell must not move: {@code ?shell=true} without {@code kind=page} is compared, byte for
 * byte, with a copy taken from each bundled theme before this shell existed
 * ({@code preview-shell-golden-<theme>.html} beside this class; see {@link #comparable} for what the
 * copy leaves out, the shell script both kinds share among it).
 */
class PagePreviewShellRenderingTest {

    private static final String PREVIEW_SERVLET = "/pressroom-ui/authoring/preview";
    private static final String HANDLE = "pagepreviewshell";

    private static final List<String> BUNDLED_THEMES = List.of("journal", "travel", "portfolio", "frontpage", "site");

    /** The themes that ship their own {@code _previewPage}; frontpage and a custom theme get the shared one. */
    private static final List<String> THEMED_PAGE_SHELLS = List.of("journal", "travel", "portfolio", "site");

    /** An opening tag: its name and its attributes. */
    private static final Pattern OPENING_TAG = Pattern.compile("<([a-z][a-z0-9]*)\\b([^>]*)>");

    private static final Pattern CLASS_ATTRIBUTE = Pattern.compile("\\bclass=\"([^\"]*)\"");

    private static final Pattern CSP = Pattern.compile(
            "<meta http-equiv=\"Content-Security-Policy\" content=\"([^\"]*)\">");

    /** A cache stamp: the server's start time on the stylesheet, the release on a script. */
    private static final Pattern STAMP = Pattern.compile("\\?v=[0-9.]+");

    /** A webjar's version, which a dependency bump moves. */
    private static final Pattern WEBJAR_VERSION = Pattern.compile("/webjars/([^/\"]+)/[^/\"]+/");

    /** The body of an inline style or script: the shared asset macros and the shell script. */
    private static final Pattern INLINE_BLOCK = Pattern.compile(
            "(<(style|script)\\b[^>]*>)(.+?)(</\\2>)", Pattern.DOTALL);

    /** What the shipped templates leave unresolved on these renders, each with its reason. */
    private static final Set<String> EXPECTED_REFERENCES = Set.of(
            "site:_header|standard: $model.getSiteLogo()", // null when the blog has no usable logo (PageModel#getSiteLogo); assigned to $stLogo, which is tested with #if
            "site:_header|standard: $stLogo", // unset when the blog has no usable logo; tested with #if($stLogo), and the wordmark shows the name alone
            "site:_header|standard: stLogo", // #set of a null logo (no usable logo)
            "templates/weblog/previewPage.vm|standard: $model.weblog.stylesheet", // null for a custom theme with no stylesheet; the link is emitted only under #if
            "weblog.vm: $colophonFacts.copyrightText", // null unless the weblog sets copyright text; tested with $utils.isNotEmpty
            "weblog.vm: $colophonFacts.privacyUrl", // null unless a privacy URL is configured; tested with $utils.isNotEmpty
            "weblog.vm: $discovery", // not loaded on a preview (rendering.previewModels); tested with #if
            "weblog.vm: $model.page", // null when the view is not a static page (a shell is none); tested with #if / negated in #set
            "weblog.vm: $model.tags", // null when the view is not a tag view; tested with #if/#elseif
            "weblog.vm: $model.weblogCategory", // null when the view is not a category view; tested with #if/#elseif
            "weblog.vm: $model.weblogDate" // null when the view is not a date archive; tested with #if / negated in #set
    );

    private User user;
    private Weblog weblog;

    @BeforeAll
    static void clearInvalidReferenceRecorder() {
        InvalidReferenceRecorder.clear();
    }

    @AfterAll
    static void onlyTheExpectedReferencesWereUnresolved() {
        StrictReferences.assertRecordedExactly("PagePreviewShellRenderingTest", EXPECTED_REFERENCES);
    }

    @BeforeEach
    void setUp() throws Exception {
        RenderingTestSupport.ensureRenderingRuntime();
        RenderingTestSupport.clearRenderCaches();
        user = TestUtils.setupUser("pagepreviewshelluser");
        RenderingTestSupport.signInAs(user.getUserName());
        weblog = TestUtils.setupWeblog(HANDLE, user);
        TestUtils.endSession(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        RenderingTestSupport.signOut();
        TestUtils.teardownWeblog(weblog.getId());
        TestUtils.teardownUser(user.getUserName());
        TestUtils.endSession(true);
    }

    @Test
    void siteThemePageShellHasTheHeaderTheTitleAndThePageArticle() throws Exception {
        switchTheme("site");

        String html = pageShell();

        assertTrue(html.contains("<header class=\"st-header\">"), "the site header:\n" + html);
        assertTrue(html.contains("<nav class=\"st-menu\""), "the site header's nav:\n" + html);
        assertTrue(html.contains("<footer class=\"st-footer\">"), "the site footer:\n" + html);
        assertTrue(html.contains("<main class=\"st-main\" id=\"main\">"), "the page's main:\n" + html);
        int open = html.indexOf("<article class=\"st-page st-wrap\">");
        assertTrue(open >= 0, "the page's article, the site column:\n" + html);
        String article = html.substring(open, html.indexOf("</article>", open));
        assertTrue(article.contains("<h1 class=\"st-h1\" id=\"previewTitle\"></h1>"),
                "the page title, empty until the editor sends one:\n" + article);
        assertTrue(article.contains(
                "<div id=\"previewArticle\" class=\"st-prose st-page-prose pressroom-content\"></div>"),
                "the page's text column, which the editor fills:\n" + article);
        assertTrue(html.contains("<body class=\"st st-pal-"), "the blog's site classes:\n" + html);
        assertTrue(html.contains("site-custom.css"), "the site stylesheet:\n" + html);
        assertTrue(html.contains("addEventListener('message'"), "the shell listens for the editor:\n" + html);
        assertFalse(html.contains("audience"), "no audience assets: a live, posting form on unsaved text:\n" + html);
        assertNoUnresolvedReferences(html);
    }

    @Test
    void everyBundledThemeReturnsAPageShell() throws Exception {
        for (String theme : BUNDLED_THEMES) {
            switchTheme(theme);

            String html = pageShell();

            assertTrue(html.contains("id=\"previewArticle\""), theme + ": the article the editor fills:\n" + html);
            assertTrue(html.contains("id=\"previewTitle\""), theme + ": the page title:\n" + html);
            assertTrue(html.contains(theme + "-custom.css"), theme + ": the theme's own stylesheet:\n" + html);
            assertTrue(html.contains("addEventListener('message'"), theme + ": the shell script:\n" + html);
            assertNoUnresolvedReferences(html);
        }
    }

    /**
     * A theme's page shell is laid out by the classes its published page uses: the opening tags from the
     * page template's {@code main} to the element holding the page's text, read from that theme's own
     * {@code page.vm}, appear in the shell in the same order with the same classes, the title element
     * empty and marked {@code #previewTitle}, the text element marked {@code #previewArticle}. Read from
     * the source, so a page template that changes its column is a shell that must change with it.
     */
    @Test
    void eachThemedPageShellCarriesItsPageTemplatesColumn() throws Exception {
        for (String theme : THEMED_PAGE_SHELLS) {
            switchTheme(theme);
            String source = Files.readString(Path.of("src/main/webapp/themes", theme, "page.vm"), StandardCharsets.UTF_8);
            int main = source.indexOf("<main");
            int text = source.indexOf("$!model.page.renderedContent");
            assertTrue(main >= 0 && text > main, theme + ": page.vm has a main and the page's text in it");
            List<String> published = classesOfOpeningTags(source.substring(main, text));

            String html = pageShell();
            int shellMain = html.indexOf("<main");
            int article = html.indexOf("id=\"previewArticle\"");
            assertTrue(shellMain >= 0 && article > shellMain, theme + ": the shell's main holds the article:\n" + html);
            List<String> shell = classesOfOpeningTags(html.substring(shellMain, html.indexOf('>', article) + 1));

            assertEquals(published, shell, theme + ": the shell's column is the page's column");
            assertTrue(html.contains("<h1 class=\"" + classOf(published, "h1") + "\" id=\"previewTitle\"></h1>"),
                    theme + ": the page's own h1, empty until the editor sends the title:\n" + html);
            assertFalse(html.contains("pressroom-preview-main"), theme + ": not the shared shell:\n" + html);
            assertNoUnresolvedReferences(html);
        }
    }

    /** Frontpage ships no {@code _previewPage} and a custom theme has none: both get the shared page shell. */
    @Test
    void frontpageAndACustomThemeFallBackToTheSharedPageShell() throws Exception {
        for (String theme : List.of("frontpage", WeblogTheme.CUSTOM)) {
            switchTheme(theme);

            String html = pageShell();

            assertTrue(html.contains("<h1 class=\"pressroom-preview-title\" id=\"previewTitle\"></h1>"), theme + ":\n" + html);
            assertTrue(html.contains("<article id=\"previewArticle\" class=\"pressroom-preview-prose pressroom-content\">"),
                    theme + ": the shared page shell's article, in the content-assets scope:\n" + html);
            // The column rule itself, not any 46rem: the content assets give a timeline event's body that measure.
            assertTrue(html.contains(".pressroom-preview-main { max-width: 72rem"),
                    theme + ": a page's wide column, not a post's measure:\n" + html);
            assertFalse(html.contains(".pressroom-preview-main { max-width: 46rem"),
                    theme + ": not the entry shell's column:\n" + html);
            assertTrue(html.contains("addEventListener('message'"), html);
            assertNoUnresolvedReferences(html);
        }
    }

    /**
     * Without {@code kind=page} (or with any other kind) the shell is today's, theme by theme: the golden
     * copies were taken before the page shell existed.
     */
    @Test
    void withoutKindTheShellIsUnchanged() throws Exception {
        for (String theme : BUNDLED_THEMES) {
            switchTheme(theme);

            String html = preview("shell", "true");

            assertEquals(golden(theme), comparable(html), theme + ": the entry shell changed");
            assertEquals(html, preview("shell", "true", "kind", "entry"), theme + ": kind=entry is the entry shell");
            assertEquals(html, preview("shell", "true", "kind", "Page"), theme + ": only kind=page selects the page shell");
        }
    }

    /**
     * The page shell previews under the policy the published page has: the theme's own {@code page.vm}
     * policy (for the shared shell, the shared {@code page.vm}'s) with the one directive a framed
     * document needs, {@code frame-ancestors 'self'} for {@code 'none'}.
     */
    @Test
    void thePageShellCspMatchesThePageTemplateExceptFrameAncestors() throws Exception {
        for (String theme : THEMED_PAGE_SHELLS) {
            switchTheme(theme);
            String themed = pageShell();
            assertTrue(themed.contains("id=\"previewTitle\""), theme + "'s page shell:\n" + themed);
            assertEquals(framed(cspOfSource("themes/" + theme + "/page.vm")), cspOf(themed), theme);
        }

        switchTheme("frontpage");
        String shared = pageShell();
        assertTrue(shared.contains("id=\"previewTitle\""), "the shared page shell:\n" + shared);
        assertEquals(framed(cspOfSource("WEB-INF/velocity/templates/weblog/page.vm")), cspOf(shared),
                "the shared page shell");
    }

    // ---------------------------------------------------------------- helpers

    /** Each opening tag in {@code markup} as {@code name.class list} ({@code name.} without a class). */
    private static List<String> classesOfOpeningTags(String markup) {
        List<String> tags = new java.util.ArrayList<>();
        Matcher tag = OPENING_TAG.matcher(markup);
        while (tag.find()) {
            Matcher cls = CLASS_ATTRIBUTE.matcher(tag.group(2));
            tags.add(tag.group(1) + "." + (cls.find() ? cls.group(1) : ""));
        }
        return tags;
    }

    private static String classOf(List<String> tags, String name) {
        return tags.stream().filter(t -> t.startsWith(name + ".")).findFirst()
                .map(t -> t.substring(name.length() + 1)).orElseThrow();
    }

    private String pageShell() throws Exception {
        return preview("shell", "true", "kind", "page");
    }

    private String preview(String... params) throws Exception {
        MockHttpServletRequest request = RenderingTestSupport.anonymousGet(PREVIEW_SERVLET, "/" + HANDLE + "/");
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.setParameter(params[i], params[i + 1]);
        }
        MockHttpServletResponse response =
                RenderingTestSupport.execute(RenderingTestSupport.previewServlet(), request);
        assertEquals(200, response.getStatus(), "the preview must render: " + String.join(" ", params));
        return response.getContentAsString();
    }

    /**
     * The shell as the golden copy holds it: the template's own markup byte for byte, with the bodies
     * of inline styles and scripts elided (the shared asset macros, which every head carries and other
     * tests pin, and the shell script, which changes with the editor) and the cache stamps and webjar
     * versions, which move with a restart, a release or a dependency bump, replaced by a word.
     */
    private static String comparable(String html) {
        String text = STAMP.matcher(html).replaceAll("?v=STAMP");
        text = WEBJAR_VERSION.matcher(text).replaceAll("/webjars/$1/VERSION/");
        return INLINE_BLOCK.matcher(text).replaceAll("$1...$4");
    }

    private static String golden(String theme) throws IOException {
        String name = "preview-shell-golden-" + theme + ".html";
        try (InputStream in = PagePreviewShellRenderingTest.class.getResourceAsStream(name)) {
            assertNotNull(in, "missing golden " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static String cspOf(String html) {
        Matcher csp = CSP.matcher(html);
        assertTrue(csp.find(), "no policy:\n" + html);
        String policy = csp.group(1);
        assertFalse(csp.find(), "one policy:\n" + html);
        return policy;
    }

    private static String cspOfSource(String webappPath) throws IOException {
        return cspOf(Files.readString(Path.of("src/main/webapp", webappPath), StandardCharsets.UTF_8));
    }

    private static String framed(String pagePolicy) {
        assertTrue(pagePolicy.endsWith("frame-ancestors 'none'"), pagePolicy);
        return pagePolicy.replace("frame-ancestors 'none'", "frame-ancestors 'self'");
    }

    /** Velocity is lenient: an unresolved reference prints as literal text (CLAUDE.md). */
    private static void assertNoUnresolvedReferences(String html) {
        assertFalse(html.contains("$model.") || html.contains("$url.") || html.contains("$utils."),
                "an unresolved reference leaked into the shell:\n" + html);
    }

    private void switchTheme(String themeId) throws Exception {
        Weblog managed = TestUtils.getManagedWebsite(weblog);
        managed.setEditorTheme(themeId);
        TestUtils.weblogger().getWeblogManager().saveWeblog(managed);
        TestUtils.endSession(true);
        RenderingTestSupport.clearRenderCaches();
    }
}
