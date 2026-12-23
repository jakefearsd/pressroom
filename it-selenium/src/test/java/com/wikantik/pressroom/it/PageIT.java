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
package com.wikantik.pressroom.it;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.CollectionCondition;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;

import static com.codeborne.selenide.Condition.checked;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.switchTo;
import static com.codeborne.selenide.Selenide.webdriver;
import static com.codeborne.selenide.WebDriverConditions.urlContaining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Static pages: draft-to-published visibility, Markdown and shortcode
 * rendering, and the "show in navigation" toggle.
 *
 * <p>This owns its own weblog on the {@code portfolio} shared theme rather
 * than using the seeded {@code it_weblog}: nav-link coverage needs a theme
 * that renders {@code #showPageLinks}, and owning the weblog keeps this
 * suite honest about the rule that the seeded weblog's theme is never
 * switched -- sidestepped here by not needing to.
 *
 * <p>The draft-is-invisible assertion is a plain anonymous HTTP status check
 * rather than a browser navigation, the same choice {@code AuthoringJourneyIT}
 * makes for a draft entry: navigating a real browser straight at a 404 would
 * record the main document itself as a broken resource and fail the
 * suite's automatic {@code BrowserHealth} check at teardown for a 404 the
 * test asked for on purpose.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class PageIT extends PressroomIT {

    private static final String CREATE_WEBLOG = "/pressroom-ui/app/weblogs/new";

    /**
     * The seeded weblog, on {@code journal} -- used by the two editor tests
     * below, which need a theme whose preview shell is known and do not need a
     * weblog of their own. The nav-link test above still owns a
     * {@code portfolio} weblog, for the reason the class comment gives.
     */
    private static final String PAGE_EDIT_ON_SHARED = PagesMediaApp.newPage(WEBLOG_HANDLE);

    /** A page previews in journal's own page shell, so its text carries journal's prose class, qj-prose. */
    private static final String PREVIEW_ARTICLE = "#previewArticle.qj-prose";

    /** The push is debounced by 400ms and then round-trips to the server. */
    private static final Duration RENDER = Duration.ofSeconds(5);

    /** The first line of the last block of the scrolling test. */
    private static final String LAST_BLOCK_START = "LastBlockStarts";

    /**
     * In the frame: the last marked block's top in the document, how far the frame is scrolled, its viewport
     * height and the document's height, all in the frame's own pixels.
     */
    private static final String LAST_BLOCK_BOX = "var blocks = document.querySelectorAll('#previewArticle [class*=\"pr-src-\"]');"
            + "var last = blocks[blocks.length - 1];"
            + "return {top: last.getBoundingClientRect().top + window.scrollY, scrolled: window.scrollY,"
            + " inner: window.innerHeight, height: document.documentElement.scrollHeight};";

    /** In the frame: {@code p}, the paragraph "A paragraph to find.". */
    private static final String FIND_PARAGRAPH = "var p = Array.from(document.querySelectorAll('#previewArticle p'))"
            + ".find(function (el) { return el.textContent === 'A paragraph to find.'; });";

    private HttpClient http;

    @BeforeEach
    void logIn() {
        loginAsAdmin();
        http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Test
    void aPageGoesFromDraftToPublishedAndCanBeHiddenFromNav() {
        String handle = createWeblog();
        String pageUrl = baseUrl() + "/" + handle + "/about";

        // --- create as a draft, with Markdown and a [cta] in the body ------
        openPath(PagesMediaApp.newPage(handle));
        PagesMediaApp.awaitPageEditor();
        $("#page_bean_slug").setValue("about");
        $("#page_bean_title").setValue("About Us");
        Editor.setText("This page has **bold** text.\n\n"
                        + "[cta href=\"https://example.com/book\" label=\"Book now\" "
                        + "note=\"Free cancellation\"]");
        saveOpenPage();

        assertEquals(404, statusOf(pageUrl),
                "a draft page must not resolve for an anonymous reader, got a page at " + pageUrl);

        // --- publish ----------------------------------------------------------
        openPageByTitle(handle, "About Us");
        $("#page_bean_status").selectOptionByValue("PUBLISHED");
        saveOpenPage();

        String publicBody = getAnonymously(pageUrl);
        assertEquals(200, statusOf(pageUrl), "a published page must resolve for an anonymous reader");
        assertTrue(publicBody.contains("About Us"),
                "the published page must carry its title, got: " + truncate(publicBody));
        assertTrue(publicBody.contains("<strong>bold</strong>"),
                "Markdown in the page body must be rendered, got: " + truncate(publicBody));
        assertTrue(publicBody.contains("class=\"cta-card\"") && publicBody.contains("Book now"),
                "the [cta] shortcode in the page body must render as a CTA card, got: "
                        + truncate(publicBody));

        // --- the Pages list links where the page actually lives -------------
        // The list used to emit "<root>/page/<slug>", the CUSTOM-template
        // route, so an author clicking the URL on their own admin screen got
        // a 404. Asserted by fetching it rather than by matching a string:
        // what makes this a bug is that the link does not resolve.
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        String listedHref = $("tr[data-page-slug='about'] td.data a").getAttribute("href");
        assertTrue(listedHref != null && listedHref.endsWith("/" + handle + "/about"),
                "the Pages list must link a published page at /<handle>/<slug>, got: " + listedHref);
        assertEquals(200, statusOf(listedHref),
                "the URL the Pages list hands an author must resolve, got a 404 from " + listedHref);

        // --- the page appears in the theme's nav, and clicking it arrives ----
        logout();
        openPath("/" + handle + "/");
        $$("li.page-nav-item a").findBy(text("About Us")).should(exist).click();
        webdriver().shouldHave(urlContaining("/" + handle + "/about"));
        $("h1.pf-entry-title").shouldHave(text("About Us"));
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();

        // --- unticking "show in navigation" hides the link, not the page -----
        loginAsAdmin();
        openPageByTitle(handle, "About Us");
        $("input[name='bean.showInNav']").shouldBe(checked).click();
        saveOpenPage();

        logout();

        openPath("/" + handle + "/");
        $$("li.page-nav-item a").findBy(text("About Us")).shouldNot(exist);
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();

        assertEquals(200, statusOf(pageUrl),
                "the page URL must keep resolving for a reader even once it is hidden from navigation");
    }

    /**
     * Page revisions, end to end (spec 2026-11-15, Part 2): a save that
     * changes the content keeps what it replaced; the editor lists it, shows
     * the difference, and puts it back, keeping what the restore replaced.
     */
    @Test
    void aChangedPageKeepsARevisionTheEditorCanCompareAndRestore() {
        String handle = createWeblog();

        openPath(PagesMediaApp.newPage(handle));
        PagesMediaApp.awaitPageEditor();
        $("#page_bean_slug").setValue("history");
        $("#page_bean_title").setValue("History");
        Editor.setText("The first version.");
        saveOpenPage();
        $$("#pageRevisionsCard").shouldHave(com.codeborne.selenide.CollectionCondition.size(0));

        Editor.setText("The second version.");
        saveOpenPage();
        $$("#pageRevisionsTable .revision-restore-button")
                .shouldHave(com.codeborne.selenide.CollectionCondition.size(1));

        $(".revision-diff-button").click();
        $("#revisionDiffBody").shouldHave(text("The first version."), RENDER);
        $("#revisionDiffBody").shouldHave(text("The second version."));
        $("#revision-diff-modal .btn-close").click();
        $("#revision-diff-modal").shouldNotBe(visible);

        $(".revision-restore-button").click();
        $("#messages").shouldHave(text("restored"));
        assertTrue(Editor.getText().contains("The first version."),
                "the editor must show the restored content, got: " + Editor.getText());
        $$("#pageRevisionsTable .revision-restore-button")
                .shouldHave(com.codeborne.selenide.CollectionCondition.size(2));
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();
    }

    /**
     * The page trash, end to end (spec 2026-11-15, Part 1): deleting a
     * published page takes it off the site but keeps it; it comes back as a
     * draft; and only deleting it forever frees its address.
     */
    @Test
    void aDeletedPageWaitsInTheTrashAndComesBackAsADraft() {
        String handle = createWeblog();
        String pageUrl = baseUrl() + "/" + handle + "/terms";
        String row = "tr.trashed-page-row[data-page-slug='terms']";

        openPath(PagesMediaApp.newPage(handle));
        PagesMediaApp.awaitPageEditor();
        $("#page_bean_slug").setValue("terms");
        $("#page_bean_title").setValue("Terms of Use");
        Editor.setText("The terms.");
        $("#page_bean_status").selectOptionByValue("PUBLISHED");
        saveOpenPage();
        assertEquals(200, statusOf(pageUrl), "the published page must resolve before it is trashed");

        // Move to the trash from the Pages screen.
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $("tr[data-page-slug='terms'] button.page-delete-btn").click();
        PagesMediaApp.confirmDialog();
        $("#messages").shouldHave(text("trash"));
        $$("tr[data-page-slug='terms']").shouldHave(com.codeborne.selenide.CollectionCondition.size(0));
        assertEquals(404, statusOf(pageUrl), "a trashed page must not be served");

        // Its address is held: a new page may not take it, and the editor says why.
        openPath(PagesMediaApp.newPage(handle));
        PagesMediaApp.awaitPageEditor();
        $("#page_bean_slug").setValue("terms");
        $("#page_bean_title").setValue("Terms again");
        Editor.setText("Other terms.");
        // The API refuses the save with a 409 (the address is held): declared, so the health check stays on.
        BrowserHealth.current().expectRefusal("/pages");
        $("#pageSaveButton").click();
        $("#page_bean_slug-error").shouldHave(text("trash"));
        BrowserHealth.current().settle();

        // Restore: back on the Pages list, as a draft, still not served.
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $("a.pages-trash-link").should(exist).click();
        $("#pages-trash-list-marker").should(exist);
        $(row + " button.page-restore-btn").should(exist).click();
        $("#messages").shouldHave(text("draft"));
        $$(row).shouldHave(com.codeborne.selenide.CollectionCondition.size(0));
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $("tr[data-page-slug='terms']").should(exist);
        assertEquals(404, statusOf(pageUrl), "a restored page is a draft, never republished");

        // Trash it again and delete it forever: the address is free.
        $("tr[data-page-slug='terms'] button.page-delete-btn").click();
        PagesMediaApp.confirmDialog();
        $$("tr[data-page-slug='terms']").shouldHave(com.codeborne.selenide.CollectionCondition.size(0));
        deletePageForeverFromTrash(handle, "terms");
        openPath(PagesMediaApp.newPage(handle));
        PagesMediaApp.awaitPageEditor();
        $("#page_bean_slug").setValue("terms");
        $("#page_bean_title").setValue("Terms, rewritten");
        Editor.setText("New terms.");
        saveOpenPage();
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $("tr[data-page-slug='terms']").should(exist);
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();
    }

    /**
     * The page editor previews the way the entry editor does: an iframe onto
     * the weblog's own theme, fed over postMessage as the author types.
     *
     * <p>Mirrors {@code MarkdownPreviewIT.theSplitPaneIsTheThemeAndFollowsTyping}
     * on purpose. A page renders through the same shortcode/Markdown/sanitize
     * pipeline an entry does, so an author writing a page has exactly the same
     * reason to see it set the way it will publish -- and the preview posts to
     * its own endpoint ({@code pageEdit!preview.rol}), which nothing else
     * exercises.
     */
    @Test
    void theSplitPreviewIsTheThemeAndFollowsTyping() {
        openPageEditorInWriteMode();
        Editor.setText("## Field notes\n\nSome *emphasis*.");

        Editor.choosePreview(Editor.PREVIEW_SIDE);
        switchTo().frame($(Editor.PREVIEW_FRAME).shouldBe(visible));
        $("link[rel='stylesheet'][href*='journal']").should(exist);
        $(PREVIEW_ARTICLE + " h2").shouldHave(text("Field notes"), RENDER);
        switchTo().defaultContent();

        Editor.type("\n\nA new paragraph.");
        switchTo().frame($(Editor.PREVIEW_FRAME));
        // Wherever the caret landed: the editor fills its pane, so a click below the text puts the caret at its end.
        $$(PREVIEW_ARTICLE + " p").findBy(text("A new paragraph.")).should(exist, RENDER);
        switchTo().defaultContent();

        // The mode is remembered in localStorage for the whole install, so a
        // test that left preview mode on would hide .editor-write from every
        // later test in this browser.
        Editor.choosePreview(Editor.PREVIEW_OFF);
    }

    /**
     * Ctrl/Cmd+S saves the open page from inside the editor.
     *
     * <p>The page editor has one Save button, so save and publish collapse to
     * the same action -- but the binding still has to be the editor-level one:
     * CodeMirror's own default keymap owns Mod-Enter, and the document-level
     * handler bails on an already-handled event. Only a real keypress through
     * a real editor can tell you which keymap won.
     */
    @Test
    void ctrlSInsideTheEditorSavesTheOpenPage() {
        String slug = "shortcut" + nonce();

        openPageEditorInWriteMode();
        $("#page_bean_slug").setValue(slug);
        $("#page_bean_title").setValue("Saved by keyboard");
        Editor.type("Saved from the keyboard.");

        $(Editor.CONTENT).sendKeys(Keys.chord(Keys.CONTROL, "s"));

        // One save landed: the add form became the edit form, carrying an id.
        $("#messages").should(exist);
        webdriver().shouldNotHave(urlContaining("/pages/new"));
    }

    /**
     * A saved draft opens whole in the theme's page template (spec criterion 8): the rail's full-preview
     * link is built on the context path the admin runs under, opens in the named preview window, and
     * shows the saved text, which a reader cannot reach at the page's own address.
     */
    @Test
    void aDraftPageOpensInFullPreview() throws Exception {
        String slug = "fullpreview" + nonce();
        String pageId;
        try (AdminToken token = AdminToken.mint("PageIT", "ADMIN", null)) {
            pageId = BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs/" + WEBLOG_HANDLE + "/pages",
                    Map.of("title", "Draft In Full", "slug", slug, "text", "Only **saved** words show.",
                            "status", "DRAFT"), 201)
                    .path("id").asString(null);
        }
        assertEquals(404, statusOf(baseUrl() + "/" + WEBLOG_HANDLE + "/" + slug),
                "the draft is not at its own address for a reader");

        openPath(PagesMediaApp.pages(WEBLOG_HANDLE) + "/" + pageId);
        PagesMediaApp.awaitPageEditor();
        $("#pageViewLink").shouldNot(exist);
        String href = $("#pageFullPreview").shouldBe(visible).getAttribute("href");
        assertEquals(baseUrl() + "/pressroom-ui/authoring/preview/" + WEBLOG_HANDLE + "/?previewPage=" + pageId, href,
                "the full preview is addressed under the context path the admin runs at");

        String admin = webdriver().driver().getWebDriver().getWindowHandle();
        $("#pageFullPreview").click();
        try {
            // Switched to by handle once the window exists: by name, the switch can land while the new window is
            // still loading and its name is not yet set. The name is then checked from inside it.
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER)
                    .until(driver -> driver.getWindowHandles().size() > 1);
            String preview = webdriver().driver().getWebDriver().getWindowHandles().stream()
                    .filter(handle -> !handle.equals(admin)).findFirst().orElseThrow();
            switchTo().window(preview);
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER)
                    .until(driver -> "pressroom-preview".equals(executeJavaScript("return window.name;")));
            $("article.qj-reading h1.qj-h1").shouldHave(exactText("Draft In Full"));
            $("article.qj-reading .qj-prose strong").shouldHave(exactText("saved"));
        } finally {
            if (!admin.equals(webdriver().driver().getWebDriver().getWindowHandle())) {
                webdriver().driver().getWebDriver().close();
            }
            switchTo().window(admin);
        }
    }

    // ------------------------------------------- the page preview on the site theme

    /**
     * The page title is text: the shell sets it as text, so markup in a title shows as typed and
     * makes no element (Review Focus 5).
     */
    @Test
    void aTitleWithMarkupShowsAsText() throws Exception {
        openSitePageEditor("Some words.", false);
        try {
            $("#page_bean_title").setValue("<b>A & B</b>");
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            inPreview(() -> {
                $("#previewTitle").shouldHave(exactText("<b>A & B</b>"), RENDER);
                $$("#previewTitle b").shouldHave(CollectionCondition.size(0));
            });
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /**
     * A link in the preview does nothing: one click would replace the shell with a live page, and the
     * preview would stop following the editor (spec criterion 5). Clicked by script, so the frame's
     * scale does not matter; the follow-up edit is the barrier that shows the shell is still there.
     */
    @Test
    void aLinkClickDoesNotNavigateTheFrame() throws Exception {
        openSitePageEditor("[Elsewhere](" + baseUrl() + "/" + WEBLOG_HANDLE + "/)", false);
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            String before = fromPreview(() -> {
                $("#previewArticle a").should(exist, RENDER);
                executeJavaScript("window.pressroomStayed = true;");
                String href = executeJavaScript("return window.location.href;");
                executeJavaScript("document.querySelector('#previewArticle a').click();");
                return href;
            });
            assertTheShellStayed(before, "after a link click");
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /**
     * A form in the preview does not submit, whether its button is clicked or it is submitted another
     * way (Enter in a field, a script): the site footer's search box is a real form in the page shell.
     * The editor's frame is sandboxed without {@code allow-forms}, which already stops a submission
     * there; the shell cancels both itself as well, so it holds wherever the shell is framed.
     */
    @Test
    void aFormSubmitInThePreviewIsPrevented() throws Exception {
        openSitePageEditor("Some words.", false);
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            String before = fromPreview(() -> {
                $(".st-footer form.site-search").should(exist, RENDER);
                executeJavaScript("window.pressroomStayed = true;"
                        + "document.querySelector('.st-footer form.site-search input[name=q]').value = 'harbour';");
                String href = executeJavaScript("return window.location.href;");
                executeJavaScript("document.querySelector('.st-footer form.site-search button[type=submit]').click();");
                return href;
            });
            assertTheShellStayed(before, "after the search button was clicked");
            inPreview(() -> executeJavaScript(
                    "document.querySelector('.st-footer form.site-search').requestSubmit();"));
            assertTheShellStayed(before, "after the search form was submitted");
            inPreview(() -> {
                assertEquals(Boolean.TRUE, executeJavaScript("var form = document.querySelector('.st-footer form.site-search');"
                        + "var e = new MouseEvent('click', {bubbles: true, cancelable: true});"
                        + "form.querySelector('button[type=submit]').dispatchEvent(e); return e.defaultPrevented;"),
                        "the shell cancels a click on a submit button");
                assertEquals(Boolean.TRUE, executeJavaScript("var form = document.querySelector('.st-footer form.site-search');"
                        + "var e = new SubmitEvent('submit', {bubbles: true, cancelable: true});"
                        + "form.dispatchEvent(e); return e.defaultPrevented;"),
                        "the shell cancels a submission");
                // A button that submits nothing (no form) is not a submit control: its click goes through.
                assertEquals(Boolean.FALSE, executeJavaScript("var b = document.createElement('button');"
                        + "b.textContent = 'Not a submit'; document.body.appendChild(b);"
                        + "var e = new MouseEvent('click', {bubbles: true, cancelable: true});"
                        + "b.dispatchEvent(e); b.remove(); return e.defaultPrevented;"),
                        "the shell leaves a button outside a form alone");
            });
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /** The page shell's h1 follows the title field as the author types, without a reload (spec criterion 4). */
    @Test
    void thePreviewTitleFollowsTheTitleField() throws Exception {
        openSitePageEditor("Some words.", false);
        try {
            $("#page_bean_title").setValue("First title");
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            inPreview(() -> {
                $("article.st-page.st-wrap h1#previewTitle").shouldHave(exactText("First title"), RENDER);
                executeJavaScript("window.pressroomStayed = true;");
            });
            replaceText($("#page_bean_title"), "A second title");
            inPreview(() -> {
                $("#previewTitle").shouldHave(exactText("A second title"), RENDER);
                assertEquals(Boolean.TRUE, executeJavaScript("return window.pressroomStayed === true;"),
                        "the title changed without reloading the shell");
            });
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /**
     * A page previews in the page's own layout (spec criterion 3): a hero with its picture on the left,
     * in the site theme's page column, sits beside its text at Desktop and stacks at Phone.
     */
    @Test
    void aHeroPreviewsSideBySideAtDesktopAndStackedAtPhone() throws Exception {
        openSitePageEditor("[hero side=\"left\" image=\"{IMG}\"]\n## Side by side\n"
                + "The picture is on the left and these words are beside it.\n[/hero]", true);
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            Editor.choosePreview(Editor.WIDTH_DESKTOP);
            inPreview(() -> {
                $("article.st-page.st-wrap #previewArticle .pb-hero-left .pb-hero-media img").should(exist, RENDER);
                awaitImages();
                Map<String, Object> desk = heroBoxes();
                double mediaLeft = number(desk, "mediaLeft");
                double bodyLeft = number(desk, "bodyLeft");
                assertTrue(mediaLeft < bodyLeft, "at Desktop the picture is left of the text: " + desk);
                assertTrue(number(desk, "mediaTop") < number(desk, "bodyBottom")
                        && number(desk, "bodyTop") < number(desk, "mediaBottom"),
                        "at Desktop the picture and the text are side by side: " + desk);
            });
            Editor.choosePreview(Editor.WIDTH_PHONE);
            inPreview(() -> {
                assertEquals(390L, ((Number) executeJavaScript("return window.innerWidth;")).longValue());
                Map<String, Object> phone = heroBoxes();
                assertTrue(number(phone, "bodyBottom") <= number(phone, "mediaTop")
                        || number(phone, "mediaBottom") <= number(phone, "bodyTop"),
                        "at Phone the picture and the text are stacked: " + phone);
            });
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /**
     * A click in the preview puts the editor's caret on the opening line of the block it landed in (spec
     * criterion 7). The click is on the third block's prose, which has no mark of its own, so it finds the
     * section around it. Clicked by script, so the frame's scale does not matter.
     */
    @Test
    void clickingAPreviewBlockPutsTheCaretOnItsOpeningLine() throws Exception {
        openSitePageEditor("[hero side=\"right\"]\nThe first block.\n[/hero]\n\n"
                + "[cta href=\"https://example.com/book\" label=\"The second block\"]\n\n"
                + "[section tone=\"soft\"]\nThe third block.\n[/section]", false);
        // About the caret on a line of Source text; in Rich the blocks are cards and the caret steps past them.
        Editor.useSource();
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            inPreview(() -> {
                $("#previewArticle").shouldHave(text("The third block."), RENDER);
                executeJavaScript("Array.from(document.querySelectorAll('#previewArticle p'))"
                        + ".find(function (p) { return p.textContent.indexOf('The third block.') >= 0; }).click();");
            });
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER)
                    .until(driver -> "[section tone=\"soft\"]".equals(caretLine()));
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /**
     * Scrolling the editor until the last block's first line is at its top brings that block into the frame:
     * the panes follow each other by block. The text is laid out so that the editor's scroll fraction would
     * leave the block below the frame (checked, so the test cannot pass by fraction): twenty headed parts
     * that are short in the editor and tall in the preview, then a paragraph of one word per line, long in
     * the editor and a few lines in the preview.
     */
    @Test
    void scrollingTheEditorToTheLastBlockBringsItIntoTheFrame() throws Exception {
        StringBuilder body = new StringBuilder();
        for (int part = 1; part <= 20; part++) {
            body.append("## Part ").append(part).append("\n\nWords about part ").append(part).append(".\n\n");
        }
        body.append(LAST_BLOCK_START);
        for (int word = 0; word < 80; word++) {
            body.append("\nword").append(word);
        }
        openSitePageEditor(body.toString(), false);
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            inPreview(() -> $("#previewArticle").shouldHave(text("word79"), RENDER));
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER).until(driver -> Boolean.TRUE.equals(executeJavaScript(
                    "var want = arguments[0]; var s = document.querySelector('.pressroom-editor .cm-scroller');"
                            + "var line = Array.from(s.querySelectorAll('.cm-line'))"
                            + ".find(function (l) { return l.textContent === want; });"
                            + "if (!line) { s.scrollTop += s.clientHeight / 2; return false; }"
                            + "var gap = line.getBoundingClientRect().top - s.getBoundingClientRect().top;"
                            + "if (Math.abs(gap) > 2) { s.scrollTop += gap; return false; }"
                            + "return true;", LAST_BLOCK_START)));
            double fraction = ((Number) executeJavaScript("var s = document.querySelector('.pressroom-editor .cm-scroller');"
                    + "return s.scrollTop / (s.scrollHeight - s.clientHeight);")).doubleValue();
            assertTrue(fraction < 0.95, "the editor is not simply at its end: " + fraction);
            inPreview(() -> {
                Map<String, Object> frame = executeJavaScript(LAST_BLOCK_BOX);
                double byFraction = fraction * (number(frame, "height") - number(frame, "inner"));
                assertTrue(number(frame, "top") >= byFraction + number(frame, "inner"),
                        "the fraction would leave the last block below the frame: " + frame + ", fraction " + fraction);
                com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER).until(driver -> {
                    Map<String, Object> now = executeJavaScript(LAST_BLOCK_BOX);
                    double top = number(now, "top") - number(now, "scrolled");
                    return top >= 0 && top < number(now, "inner");
                });
            });
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    /**
     * A short page, whose text fits the editor without scrolling, keeps the preview where the author scrolled it:
     * a re-render after typing does not pin it back to the top. The editor's top is always 0 there, and following
     * it sent the frame to the top on every render. At Phone the blocks stack, so the frame has room to scroll.
     */
    @Test
    void typingInAShortPageLeavesThePreviewWhereItWasScrolled() {
        Editor.withViewport(1400, 900, () -> {
            try {
                openSitePageEditor("[hero side=\"right\"]\n## A short page\n[/hero]\n\n"
                        + "[features columns=\"2\"]\n[feature icon=\"star\" title=\"One\"]One.[/feature]\n"
                        + "[feature icon=\"heart\" title=\"Two\"]Two.[/feature]\n[/features]\n\nThe end.", false);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            try {
                Editor.choosePreview(Editor.PREVIEW_SIDE);
                Editor.choosePreview(Editor.WIDTH_PHONE);
                inPreview(() -> $("#previewArticle").shouldHave(text("The end."), RENDER));
                Map<String, Object> editor = executeJavaScript("var s = document.querySelector('.pressroom-editor .cm-scroller');"
                        + "return {height: s.scrollHeight, client: s.clientHeight};");
                assertTrue(number(editor, "height") <= number(editor, "client"),
                        "the page's text fits the editor without scrolling: " + editor);
                double before = fromPreview(() -> {
                    double room = ((Number) executeJavaScript(
                            "return document.documentElement.scrollHeight - window.innerHeight;")).doubleValue();
                    assertTrue(room > 200, "the preview has room to scroll: " + room);
                    executeJavaScript("window.scrollTo(0, arguments[0]);", room / 2);
                    return ((Number) executeJavaScript("return window.scrollY;")).doubleValue();
                });
                assertTrue(before > 100, "the preview is scrolled down: " + before);
                $(Editor.CONTENT).click();
                $(Editor.CONTENT).sendKeys(Keys.chord(Keys.CONTROL, Keys.END), "Qz");
                inPreview(() -> {
                    $("#previewArticle").shouldHave(text("The end.Qz"), RENDER);
                    // The fill, the shell's measure and anything the editor answers it with are a few frames apart.
                    com.codeborne.selenide.Selenide.sleep(1000);
                    double after = ((Number) executeJavaScript("return window.scrollY;")).doubleValue();
                    assertTrue(Math.abs(after - before) <= 24,
                            "the preview stayed where it was scrolled: " + before + "px before typing, " + after + "px after");
                });
            } finally {
                Editor.choosePreview(Editor.WIDTH_DESKTOP);
                Editor.choosePreview(Editor.PREVIEW_OFF);
            }
        });
    }

    /**
     * A click that operates something in the preview, or ends a text selection there, is not a request to find
     * the source: the caret stays where it was. A click on a paragraph still finds its line. The player is the
     * author's own, inside a section; the summary is dropped into the frame here, as no block renders one today.
     */
    @Test
    void aClickOnAControlOrOnSelectedTextLeavesTheCaretWhereItWas() throws Exception {
        openSitePageEditor("A paragraph to find.\n\n[section tone=\"soft\"]\n<audio controls></audio>\n[/section]\n\n"
                + "Last line.", false);
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            inPreview(() -> $("#previewArticle audio").should(exist, RENDER));
            $(Editor.CONTENT).click();
            $(Editor.CONTENT).sendKeys(Keys.chord(Keys.CONTROL, Keys.END));
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER).until(driver -> "Last line.".equals(caretLine()));
            List<String> moved = new ArrayList<>();
            caretAfter(moved, "a click on the player", "document.querySelector('#previewArticle audio').click();");
            caretAfter(moved, "a click on a summary",
                    "var block = document.querySelector('#previewArticle audio').closest('[class*=\"pr-src-\"]');"
                            + "block.insertAdjacentHTML('beforeend', '<details><summary>More</summary>Hidden.</details>');"
                            + "block.querySelector('summary').click();");
            caretAfter(moved, "a click that ends a text selection",
                    FIND_PARAGRAPH + "var range = document.createRange(); range.selectNodeContents(p);"
                            + "var selection = window.getSelection(); selection.removeAllRanges(); selection.addRange(range);"
                            + "p.click(); selection.removeAllRanges();");
            assertEquals(List.of(), moved, "none of these is a request to find the source");
            inPreview(() -> executeJavaScript(FIND_PARAGRAPH + "p.click();"));
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER)
                    .until(driver -> "A paragraph to find.".equals(caretLine()));
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Runs {@code script} in the frame and gives the shell and the editor time to act; when the caret has left the
     * last line, says so in {@code moved} and puts it back, so each click is judged alone.
     */
    private static void caretAfter(List<String> moved, String what, String script) {
        inPreview(() -> executeJavaScript(script));
        com.codeborne.selenide.Selenide.sleep(400);
        String line = caretLine();
        if (!"Last line.".equals(line)) {
            moved.add(what + " moved the caret to \"" + line + "\"");
            $(Editor.CONTENT).sendKeys(Keys.chord(Keys.CONTROL, Keys.END));
            com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER).until(driver -> "Last line.".equals(caretLine()));
        }
    }

    /** The text of the editor line holding the caret, from the DOM selection CodeMirror keeps in step with it. */
    private static String caretLine() {
        return executeJavaScript("var n = window.getSelection().anchorNode;"
                + "var el = n && (n.nodeType === 1 ? n : n.parentElement);"
                + "var line = el && el.closest('.pressroom-editor .cm-line');"
                + "return line ? line.textContent : null;");
    }


    /**
     * A weblog of its own on the {@code site} theme with one page holding {@code text}, opened in the
     * page editor with the write pane showing. With {@code withImage}, a picture is uploaded first and
     * its id replaces {@code {IMG}}; that needs uploads on, which this class reads under its
     * {@code GLOBAL_CONFIG} READ lock, as the media classes do.
     */
    private void openSitePageEditor(String text, boolean withImage) throws Exception {
        String handle = "pagesite" + nonce();
        String pageId;
        if (withImage) {
            enableUploads();
        }
        try (AdminToken token = AdminToken.mint("PageIT", "ADMIN", null)) {
            BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs",
                    Map.of("handle", handle, "name", "Site " + handle, "theme", "site"), 201);
            String body = withImage ? text.replace("{IMG}", BlockScreensIT.upload(token.raw(), handle)) : text;
            pageId = BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs/" + handle + "/pages",
                    Map.of("title", "Preview page", "slug", "preview-page", "text", body), 201)
                    .path("id").asString(null);
        }
        openPath(PagesMediaApp.pages(handle) + "/" + pageId);
        PagesMediaApp.awaitPageEditor();
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.ROOT).shouldBe(visible);
    }

    /** Uploads must be on for the picture; the media classes switch them on the same way. */
    private void enableUploads() {
        openGlobalConfig();
        WebElement checkbox = $("input[name='uploads.enabled']").should(exist).toWebElement();
        if (!checkbox.isSelected()) {
            checkbox.click();
            clickAndAwaitSavedMessage($("#saveButton"));
        }
    }

    /** Runs {@code body} inside the preview frame and switches back, whatever happens. */
    private static void inPreview(Runnable body) {
        fromPreview(() -> {
            body.run();
            return null;
        });
    }

    /** Answers {@code body}, run inside the preview frame; switches back whatever happens. */
    private static <T> T fromPreview(java.util.function.Supplier<T> body) {
        switchTo().frame($(Editor.PREVIEW_FRAME).shouldBe(visible));
        try {
            return body.get();
        } finally {
            switchTo().defaultContent();
        }
    }

    /**
     * The shell is the same document it was before: an edit typed now reaches it (the barrier), and
     * its location and the marker set before the action are both still there.
     */
    private static void assertTheShellStayed(String before, String when) {
        String word = "Still" + nonce();
        Editor.type("\n\n" + word);
        inPreview(() -> {
            $("#previewArticle").shouldHave(text(word), RENDER);
            assertEquals(before, executeJavaScript("return window.location.href;"), "the frame's location " + when);
            assertEquals(Boolean.TRUE, executeJavaScript("return window.pressroomStayed === true;"),
                    "the same document " + when);
        });
    }

    /** Waits until every picture in the frame has loaded, so the boxes have their real heights. */
    private static void awaitImages() {
        com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER).until(driver -> Boolean.TRUE.equals(executeJavaScript(
                "return Array.from(document.images).every(function (i) { return i.complete && i.naturalWidth > 0; });")));
    }

    /** The hero's picture and text boxes in the frame's own pixels. */
    private static Map<String, Object> heroBoxes() {
        return executeJavaScript("var m = document.querySelector('#previewArticle .pb-hero-media').getBoundingClientRect();"
                + "var b = document.querySelector('#previewArticle .pb-hero-body').getBoundingClientRect();"
                + "return {mediaLeft: m.left, mediaTop: m.top, mediaBottom: m.bottom,"
                + " bodyLeft: b.left, bodyTop: b.top, bodyBottom: b.bottom};");
    }

    private static double number(Map<String, Object> boxes, String key) {
        return ((Number) boxes.get(key)).doubleValue();
    }

    /**
     * Opens the shared weblog's page editor with the write pane showing.
     *
     * <p>The mode control persists in {@code localStorage} and the browser
     * outlives a single test, so a previous Preview click is still in force
     * when the next test opens the page -- and in preview mode
     * {@code .editor-write} is {@code display:none}, where
     * {@code Editor.setText} would wait forever for a pane never shown. Same
     * guard {@code MarkdownPreviewIT} uses, for the same reason.
     */
    private void openPageEditorInWriteMode() {
        openPath(PAGE_EDIT_ON_SHARED);
        PagesMediaApp.awaitPageEditor();
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.ROOT).shouldBe(visible);
    }

    /** The page editor's surface also ends at the viewport's foot, wherever its header ended. */
    @Test
    void thePageEditorSurfaceReachesTheViewportFoot() {
        Editor.withViewport(1400, 840, () -> {
            openPageEditorInWriteMode();
            Editor.assertSurfaceReachesViewportFoot();
        });
    }

    /**
     * Reordering on the Pages screen reorders the blog's navigation: three
     * published pages in the nav (title order to begin with), the last moved
     * up twice with the buttons, the order saved, and the public nav lists
     * them the new way round. Buttons only; the drag shortcut is the same
     * shared script and is not driven here.
     */
    @Test
    void movingAPageUpOnThePagesScreenReordersTheNav() {
        String handle = createWeblog();
        for (String title : new String[] {"Alpha", "Bravo", "Charlie"}) {
            openPath(PagesMediaApp.newPage(handle));
            PagesMediaApp.awaitPageEditor();
            $("#page_bean_slug").setValue(title.toLowerCase(java.util.Locale.ROOT));
            $("#page_bean_title").setValue(title);
            $("#page_bean_status").selectOptionByValue("PUBLISHED");
            saveOpenPage();
        }

        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $("#pagesOrderSave").shouldNotBe(visible);
        $$("tr.page-row").shouldHave(com.codeborne.selenide.CollectionCondition.size(3));

        // Charlie is last: up twice puts it first.
        $("tr[data-page-slug='charlie'] .page-order-up").click();
        $("tr[data-page-slug='charlie'] .page-order-up").click();
        $("#pagesOrderSave").shouldBe(visible).click();
        $("#messages").should(exist);
        BrowserHealth.current().settle();

        // The saved order is what the screen lists now ...
        $$("tr.page-row").first().shouldHave(com.codeborne.selenide.Condition.attribute(
                "data-page-slug", "charlie"));

        // ... and what a reader's navigation shows.
        logout();
        openPath("/" + handle + "/");
        $$("li.page-nav-item a").shouldHave(com.codeborne.selenide.CollectionCondition.texts(
                "Charlie", "Alpha", "Bravo"));
        BrowserHealth.current().assertNoBrokenResources();
        BrowserHealth.current().assertNoFailedRequests();
    }

    /**
     * Creates a weblog owned by the seeded admin on the {@code portfolio}
     * theme -- see the class comment for why it owns a weblog at all.
     */
    private String createWeblog() {
        String handle = "pageit" + nonce();

        createWeblogOnTheReactScreen(handle, "Pages " + handle, "portfolio");
        return handle;
    }

    /** Opens a page for editing from the list, found by its title link text. */
    private void openPageByTitle(String handle, String title) {
        openPath(PagesMediaApp.pages(handle));
        PagesMediaApp.awaitPagesList();
        $$("tr.page-row td a").findBy(text(title)).should(exist).click();
        PagesMediaApp.awaitPageEditor();
    }

    /** Submits the page edit form and waits for the save to land. */
    private void saveOpenPage() {
        PagesMediaApp.savePage();
        BrowserHealth.current().settle();
    }

    /** Status of an anonymous GET -- the public visibility of a URL, not the author's view. */
    private int statusOf(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode();
        } catch (Exception e) {
            throw new IllegalStateException("Could not GET " + url, e);
        }
    }

    private static String truncate(String text) {
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= 600 ? flat : flat.substring(0, 600) + "...";
    }

    private static String nonce() {
        return Long.toString(System.nanoTime(), 36);
    }
}
