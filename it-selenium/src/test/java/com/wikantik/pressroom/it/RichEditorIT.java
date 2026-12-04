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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.codeborne.selenide.CollectionCondition;
import com.codeborne.selenide.Condition;
import com.codeborne.selenide.Selenide;
import com.codeborne.selenide.SelenideElement;
import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PagesMediaApp;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.Keys;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.actions;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.refresh;
import static com.codeborne.selenide.Selenide.switchTo;

/**
 * The Rich | Source switch on the editing surface, in a real browser (rich editor, stage 2, task 7): the toolbar
 * stays on one row, the choice is remembered and bound to Ctrl+E, and a toggle keeps the caret and the top line.
 * Each test opens a new entry editor, chooses Rich through the control, and leaves the preview Off.
 */
class RichEditorIT extends PressroomIT {

    private static final Path SHOTS = Path.of("target", "rich-editor");

    /** Every child of the toolbar that is showing, as {@code [tag, id-or-class, vertical centre]}. */
    private static final String TOOLBAR_TOPS =
            "return Array.from(document.querySelector('#editorToolbar').children)"
                    + ".filter(function (e) { return e.getClientRects().length > 0; })"
                    + ".map(function (e) { return [e.tagName + '.' + (e.id || e.className),"
                    + " e.getBoundingClientRect().top + e.getBoundingClientRect().height / 2]; });";

    @BeforeEach
    void logIn() {
        loginAsAdmin();
    }

    private void openEntryEditor() {
        openPath(AdminApp.newEntry(WEBLOG_HANDLE));
        AdminApp.awaitEditor();
        $(Editor.ROOT).should(exist);
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "rich")); // the default
        $(Editor.ROOT).shouldBe(visible);
    }

    private void openPageEditor() {
        openPath(PagesMediaApp.newPage(WEBLOG_HANDLE));
        PagesMediaApp.awaitPageEditor();
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "rich")); // the default
        $(Editor.ROOT).shouldBe(visible);
    }

    /**
     * Fails when one of the toolbar's visible children is not on the first row. The children differ in height (a
     * divider, a button, the Rich | Source control) and are centred on the row, so their centres, not their tops, agree:
     * within 2px on one row, a whole control's height apart on a wrapped one.
     */
    private static void assertOneRow(String where) {
        List<List<Object>> tops = executeJavaScript(TOOLBAR_TOPS);
        assertTrue(tops != null && tops.size() > 8, where + ": the toolbar shows " + tops);
        double first = ((Number) tops.get(0).get(1)).doubleValue();
        for (List<Object> child : tops) {
            double centre = ((Number) child.get(1)).doubleValue();
            assertTrue(Math.abs(centre - first) <= 2, where + ": " + child.get(0) + " is centred at " + centre
                    + "px, the first control at " + first + "px; all: " + tops);
        }
        // One row is also one row's height, and nothing sticks out sideways (a clipped control has the same centre).
        List<Number> box = executeJavaScript(TOOLBAR_BOX);
        double scrollWidth = box.get(0).doubleValue();
        double clientWidth = box.get(1).doubleValue();
        double height = box.get(2).doubleValue();
        double tallest = box.get(3).doubleValue();
        assertTrue(scrollWidth <= clientWidth, where + ": the toolbar overflows sideways, " + scrollWidth + "px in " + clientWidth + "px");
        assertTrue(height < 2 * tallest, where + ": the toolbar is " + height + "px tall, its tallest control " + tallest + "px");
    }

    /** The toolbar's scroll width, client width and height, and the height of its tallest visible child. */
    private static final String TOOLBAR_BOX =
            "var tb = document.querySelector('#editorToolbar');"
                    + "var tallest = Array.from(tb.children).filter(function (e) { return e.getClientRects().length > 0; })"
                    + ".reduce(function (m, e) { return Math.max(m, e.getBoundingClientRect().height); }, 0);"
                    + "return [tb.scrollWidth, tb.clientWidth, tb.getBoundingClientRect().height, tallest];";

    /** Spec 2.2: with the preview Side-by-side at 1400px the whole toolbar, Rich | Source included, is one row. */
    @Test
    void theToolbarIsOneRowAt1400() {
        Editor.withViewport(1400, 840, () -> {
            openEntryEditor();
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            try {
                assertOneRow("entry editor");
            } finally {
                Editor.choosePreview(Editor.PREVIEW_OFF);
            }
            openPageEditor();
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            try {
                assertOneRow("page editor");
            } finally {
                Editor.choosePreview(Editor.PREVIEW_OFF);
            }
        });
    }

    private static final String PARAGRAPH_30 = "Paragraph 30";

    /** The first line the author can see: the first {@code .cm-line} of which more than half is below the scroller's top. */
    private static String firstVisibleLine() {
        return executeJavaScript(
                "var top = document.querySelector('.pressroom-editor .cm-scroller').getBoundingClientRect().top;"
                        + "var lines = document.querySelectorAll('.pressroom-editor .cm-content .cm-line');"
                        + "for (var i = 0; i < lines.length; i++) {"
                        + "  var r = lines[i].getBoundingClientRect();"
                        + "  if (r.bottom - top > r.height / 2) { return lines[i].textContent; } }"
                        + "return '';");
    }

    /**
     * Paragraph 30 is the top line and holds the caret. The editor measures and scrolls a frame after the switch, so
     * this waits (up to 5s) for it; the last values seen are the failure's.
     */
    private static void awaitParagraph30(String mode) {
        String[] last = new String[2];
        try {
            Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> {
                last[0] = firstVisibleLine();
                last[1] = caretLine();
                return last[0].startsWith(PARAGRAPH_30 + " of") && last[1].startsWith(PARAGRAPH_30 + " of");
            });
        } catch (TimeoutException e) {
            fail("in " + mode + " the top line is '" + last[0] + "' and the caret is in '" + last[1] + "'; lines " + linesNearTop(), e);
        }
    }

    /** The first few lines' text, top relative to the scroller's, and height: what a failure message shows. */
    private static String linesNearTop() {
        String lines = executeJavaScript(
                "var sc = document.querySelector('.pressroom-editor .cm-scroller'); var top = sc.getBoundingClientRect().top;"
                        + "var cs = getComputedStyle(document.querySelector('.pressroom-editor .cm-content'));"
                        + "var gut = document.querySelector('.pressroom-editor .cm-gutters');"
                        + "return 'scrollTop=' + sc.scrollTop + ' sh=' + sc.scrollHeight + ' ch=' + sc.clientHeight + ' pad=' + cs.paddingTop + ' gutters=' + (gut ? gut.getBoundingClientRect().top - top + '/' + gut.getBoundingClientRect().height + '/' + getComputedStyle(gut).display : 'none') + ' ' + Array.from(document.querySelectorAll('.pressroom-editor .cm-content .cm-line'))"
                        + ".map(function (l) { var r = l.getBoundingClientRect();"
                        + " return [l.textContent.slice(0, 12), Math.round(r.top - top), Math.round(r.height)]; })"
                        + ".filter(function (x) { return x[1] > -60 && x[1] < 120; })"
                        + ".map(function (x) { return x[0] + '@' + x[1] + '+' + x[2]; }).join(' | ');");
        return lines;
    }

    private static String caretLine() {
        return executeJavaScript("var n = window.getSelection().anchorNode;"
                + "var el = n && (n.nodeType === 3 ? n.parentElement : n);"
                + "var line = el && el.closest('.cm-line');"
                + "return line ? line.textContent : '';");
    }

    /**
     * A switch keeps the text exactly, the caret in its paragraph and the same line at the top, in Chrome, with a text
     * long enough to scroll (jsdom proves the offsets; only a browser lays lines out).
     */
    @Test
    void aToggleKeepsTheCaretAndTheTopLine() {
        Editor.withViewport(1400, 840, () -> {
            openEntryEditor();
            String text = IntStream.rangeClosed(1, 60)
                    .mapToObj(i -> "Paragraph " + i + " of sixty, a line to scroll past.")
                    .collect(Collectors.joining("\n\n"));
            Editor.setText(text);
            $(".pressroom-editor .cm-content .cm-line").should(exist);
            // CodeMirror draws only the lines near the viewport: scroll to where paragraph 30 is (58 lines down), click it
            // for the caret, then put it exactly at the top of the editor.
            executeJavaScript(
                    "var scroller = document.querySelector('.pressroom-editor .cm-scroller');"
                            + "var line = document.querySelector('.pressroom-editor .cm-content .cm-line');"
                            + "scroller.scrollTop = 58 * line.getBoundingClientRect().height;");
            $$(".pressroom-editor .cm-content .cm-line").findBy(com.codeborne.selenide.Condition.text(PARAGRAPH_30 + " of")).click();
            executeJavaScript(
                    "var needle = arguments[0];"
                            + "var scroller = document.querySelector('.pressroom-editor .cm-scroller');"
                            + "var line = Array.from(document.querySelectorAll('.pressroom-editor .cm-content .cm-line'))"
                            + ".find(function (l) { return l.textContent.indexOf(needle) === 0; });"
                            + "scroller.scrollTop += line.getBoundingClientRect().top - scroller.getBoundingClientRect().top;",
                    PARAGRAPH_30 + " of");
            long scrolled = ((Number) executeJavaScript(
                    "return document.querySelector('.pressroom-editor .cm-scroller').scrollTop")).longValue();
            assertTrue(scrolled > 500, "the text must scroll, scrollTop is " + scrolled);
            assertTrue(firstVisibleLine().startsWith(PARAGRAPH_30 + " of"), "before: " + firstVisibleLine());
            assertTrue(caretLine().startsWith(PARAGRAPH_30 + " of"), "caret before: " + caretLine());

            Editor.useSource();
            assertEquals(text, Editor.getText());
            awaitParagraph30("Source");

            Editor.useRich();
            assertEquals(text, Editor.getText());
            awaitParagraph30("Rich");
        });
    }

    private static final String WITH_BLOCKS = "## Rome in a weekend\n\nIntro to the trip.\n\n"
            + "[cta href=\"https://example.com/book\" label=\"Book this stay\" note=\"Free cancellation\"]\n\n"
            + "[faq]\n[q]How do I get there?[/q]\n[a]By train.[/a]\n[q]When should I visit?[/q]\n[a]Spring.[/a]\n[/faq]\n\n"
            + "[map zoom=\"12\"]\n[pin lat=\"48.8584\" lng=\"2.2945\" label=\"Eiffel Tower\"]\n[/map]\n\n"
            + "[contact]\n\nThe end.";

    /** The choice sticks across a reload, Ctrl+E flips it from the keyboard, and Rich draws the blocks as cards. */
    @Test
    void theChoiceIsRememberedAndCtrlEToggles() {
        Editor.withViewport(1400, 840, () -> {
            openEntryEditor();
            Editor.setText(WITH_BLOCKS);
            $$(Editor.CARD).shouldHave(com.codeborne.selenide.CollectionCondition.size(4));
            Editor.card("faq").shouldBe(visible);
            screenshot("rich-cards-1400.png");

            refresh();
            AdminApp.awaitEditor();
            $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "rich"));
            Editor.choosePreview(Editor.PREVIEW_OFF);

            $(Editor.CONTENT).click();
            actions().keyDown(Keys.CONTROL).sendKeys("e").keyUp(Keys.CONTROL).perform();
            $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "source"));
            $$(Editor.CARD).shouldHave(com.codeborne.selenide.CollectionCondition.size(0));
            refresh();
            AdminApp.awaitEditor();
            $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "source"));
            actions().keyDown(Keys.CONTROL).sendKeys("e").keyUp(Keys.CONTROL).perform();
            $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "rich"));
        });
    }

    /** What a card's buttons do in Chrome, with the overflow of one card open at the width the screenshot is taken. */
    @Test
    void theCardButtonsMoveDeleteAndUndo() {
        Editor.withViewport(1400, 840, () -> {
            openEntryEditor();
            // Cards only, so the first cannot move up and the last cannot move down.
            Editor.setText(WITH_BLOCKS.substring(WITH_BLOCKS.indexOf("[cta"), WITH_BLOCKS.indexOf("[contact]") + "[contact]".length()));
            $$(Editor.CARD).shouldHave(CollectionCondition.size(4));
            // The first card cannot move up, the last cannot move down.
            Editor.card("cta").$("button[data-action='up']").shouldBe(Condition.disabled);
            Editor.card("cta").$("button[data-action='down']").shouldBe(Condition.enabled);
            Editor.card("contact").$("button[data-action='down']").shouldBe(Condition.disabled);

            Editor.card("cta").$("button[data-action='down']").click();
            String moved = Editor.getText();
            assertTrue(moved.indexOf("[faq]") < moved.indexOf("[cta "), "the cta moved below the faq: " + moved);
            assertEquals("cta", focusedCard(), "the moved card has focus");

            Editor.card("faq").$("button[data-action='delete']").click();
            $("#editorUndoNotice").shouldHave(Condition.text("Deleted"));
            assertTrue(!Editor.getText().contains("[faq]"), "the faq is gone");
            Editor.card("faq").shouldNot(exist);
            assertEquals("cta", focusedCard(), "the neighbour has focus after a delete");
            // One card is focused and another's overflow is open: the approved look, saved for a reviewer.
            Editor.card("map").$("button[data-action='more']").click();
            Editor.card("map").$("[role='menu']").shouldBe(visible);
            screenshot("rich-cards-actions-1400.png");
            Editor.card("map").$("button[data-action='more']").click();

            $("#editorUndoNotice button").click();
            Editor.card("faq").shouldBe(visible);
            assertEquals(moved, Editor.getText());
            assertEquals("faq", focusedCard(), "the restored card has focus");
        });
    }

    /**
     * Spec criterion 8, with no mouse in the editor: from the title, Tab reaches the editor; ArrowDown steps onto the
     * hero card; Enter opens its form and Escape returns to the card; Alt+Up moves it above the cta; Delete removes it
     * and the cta card has focus; Ctrl+Z puts the moved text back exactly.
     */
    @Test
    void keyboardOnlyReachOpenMoveDeleteUndo() {
        openEntryEditor();
        String text = "Intro.\n\n[cta href=\"https://example.com\" label=\"Go\"]\n\n[hero side=\"right\"]\nHello.\n[/hero]\n\nOutro.";
        Editor.setText(text);
        $$(Editor.CARD).shouldHave(CollectionCondition.size(2));
        AdminApp.titleField().click();
        // From the title, Tab goes on through the toolbar to the editor; nothing in the editor is clicked.
        for (int i = 0; i < 60 && !editorHasFocus(); i++) {
            actions().sendKeys(Keys.TAB).perform();
        }
        assertTrue(editorHasFocus(), "Tab reached the editor from the title");
        actions().keyDown(Keys.CONTROL).sendKeys(Keys.HOME).keyUp(Keys.CONTROL).perform();
        int presses = 0;
        StringBuilder trail = new StringBuilder();
        while (!"hero".equals(focusedCard()) && presses < 6) {
            actions().sendKeys(Keys.ARROW_DOWN).perform();
            presses++;
            trail.append((String) executeJavaScript("var a = document.activeElement; var s = window.getSelection();"
                    + "return (a.className || a.tagName) + '/' + (a.getAttribute('data-block') || '') + ' sel=' + s.anchorNode.nodeName + ':'"
                    + " + (s.anchorNode.textContent || '').slice(0, 12) + '@' + s.anchorOffset;")).append(" | ");
        }
        assertEquals("hero", focusedCard(), "ArrowDown reached the hero card within six presses (took " + presses + "): " + trail);

        actions().sendKeys(Keys.ENTER).perform();
        $("[role='dialog']").shouldBe(visible, Duration.ofSeconds(5)).shouldHave(Condition.text("Edit Hero banner"));
        actions().sendKeys(Keys.ESCAPE).perform();
        $("[role='dialog']").shouldNot(exist, Duration.ofSeconds(5));
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "hero".equals(focusedCard()));

        actions().keyDown(Keys.ALT).sendKeys(Keys.ARROW_UP).keyUp(Keys.ALT).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> {
            String now = Editor.getText();
            return now.indexOf("[hero") >= 0 && now.indexOf("[hero") < now.indexOf("[cta");
        });
        String moved = Editor.getText();
        assertEquals("hero", focusedCard(), "the moved card keeps focus");

        actions().sendKeys(Keys.DELETE).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> !Editor.getText().contains("[hero"));
        assertTrue(!Editor.getText().contains("Hello."), "the hero's text is gone: " + Editor.getText());
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "cta".equals(focusedCard()));

        actions().keyDown(Keys.CONTROL).sendKeys("z").keyUp(Keys.CONTROL).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> moved.equals(Editor.getText()));
        assertEquals(moved, Editor.getText(), "Ctrl+Z restored the moved text exactly");
    }

    /**
     * A page whose first block is a card has no text above it; "Add text above" in the card's overflow menu makes a
     * line there. Typing a word on it saves the word, a blank line, then the card.
     */
    @Test
    void addTextAboveAFirstCard() {
        openEntryEditor();
        String card = "[cta href=\"https://example.com\" label=\"Go\"]";
        Editor.setText(card + "\n\nOutro.");
        Editor.card("cta").shouldBe(visible);
        Editor.card("cta").$("button[data-action='more']").click();
        Editor.card("cta").$("[data-action='above']").shouldBe(visible).click();
        actions().sendKeys("Word").perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> Editor.getText().startsWith("Word"));
        assertEquals("Word\n\n" + card + "\n\nOutro.", Editor.getText());
        Editor.card("cta").shouldBe(visible);
    }

    /**
     * Review I-1, in Chrome: on a page that starts with a card the editor's caret is at the card's first position, so
     * Tab from the title into the editor puts it on the card. Typing there starts a paragraph after the card; the tag
     * is never glued to the typed word (it was: {@code Word[cta ...]}, and the card dissolved into text).
     */
    @Test
    void typingOnACardFirstPageReachedByTab() {
        openEntryEditor();
        String card = "[cta href=\"https://example.com\" label=\"Go\"]";
        Editor.setText(card + "\n\nOutro.");
        Editor.card("cta").shouldBe(visible);
        AdminApp.titleField().click();
        for (int i = 0; i < 60 && !focusInEditor(); i++) {
            actions().sendKeys(Keys.TAB).perform();
        }
        assertTrue(focusInEditor(), "Tab reached the editor from the title");
        actions().sendKeys("Word").perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> Editor.getText().contains("Word"));
        assertEquals(card + "\n\nWord\n\nOutro.", Editor.getText());
        Editor.card("cta").shouldBe(visible);
    }

    /**
     * Review I-1 and I-4, in Chrome, at the start of a section's first body line: Ctrl+Backspace and Backspace each
     * focus the top bar and change nothing (Ctrl+Backspace glued the body line onto the opener); a held Backspace's
     * repeats on the focused bar do nothing (the next repeat deleted the whole section); a fresh press deletes it, and
     * Ctrl+Z brings it back. The key repeat is dispatched to the bar as Chrome sends it ({@code repeat: true}): WebDriver
     * cannot hold a key down long enough for the operating system to repeat it.
     */
    @Test
    void backspaceAtTheTopOfASectionBodyTakesAFreshPress() {
        openEntryEditor();
        String text = "Intro.\n\n[section tone=\"soft\"]\nBody line.\n[/section]\n\nEnd.";
        Editor.setText(text);
        $(".pressroom-editor .rich-band[data-block='section']").shouldBe(visible);
        $$(".pressroom-editor .cm-line.rich-section-line").findBy(Condition.text("Body line.")).click();
        actions().sendKeys(Keys.HOME).perform();

        actions().keyDown(Keys.CONTROL).sendKeys(Keys.BACK_SPACE).keyUp(Keys.CONTROL).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "rich-band".equals(focusedClass()));
        assertEquals(text, Editor.getText(), "Ctrl+Backspace at the body's start changed nothing");

        // Back to the start of the body line, then one Backspace: the bar again, nothing changed.
        actions().sendKeys(Keys.ARROW_DOWN).perform();
        assertTrue(editorHasFocus(), "ArrowDown from the top bar goes into the body");
        actions().sendKeys(Keys.BACK_SPACE).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "rich-band".equals(focusedClass()));
        assertEquals(text, Editor.getText(), "the first Backspace only focuses the bar");

        for (int i = 0; i < 3; i++) {
            executeJavaScript("document.activeElement.dispatchEvent(new KeyboardEvent('keydown',"
                    + " { key: 'Backspace', code: 'Backspace', repeat: true, bubbles: true, cancelable: true }));");
        }
        assertEquals(text, Editor.getText(), "a held Backspace's repeats on the bar delete nothing");
        assertEquals("rich-band", focusedClass(), "the bar keeps focus");

        actions().sendKeys(Keys.BACK_SPACE).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "Intro.\n\nEnd.".equals(Editor.getText()));
        actions().keyDown(Keys.CONTROL).sendKeys("z").keyUp(Keys.CONTROL).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> text.equals(Editor.getText()));
    }

    /**
     * Ctrl+C and Ctrl+X on a focused card, in Chrome. Characterisation test: copy and cut on a card shipped with the
     * keys task (unit tests dispatch the events), and the review settled on a minimal page that Chrome aims both at the
     * focused card; this holds it in the real editor. A listener on the document, after the card's own, records what
     * each event carried.
     */
    @Test
    void copyAndCutOnAFocusedCard() {
        openEntryEditor();
        String card = "[cta href=\"https://example.com\" label=\"Go\"]";
        String text = "Intro.\n\n" + card + "\n\nOutro.";
        Editor.setText(text);
        executeJavaScript("window.richClipboard = [];"
                + "['copy', 'cut'].forEach(function (kind) { document.addEventListener(kind, function (e) {"
                + " window.richClipboard.push([kind, e.defaultPrevented, e.clipboardData.getData('text/plain')]); }); });");
        Editor.card("cta").$(".rich-card-label").click();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "cta".equals(focusedCard()));

        actions().keyDown(Keys.CONTROL).sendKeys("c").keyUp(Keys.CONTROL).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> clipboardEvents().size() == 1);
        assertEquals(List.of("copy", true, card), clipboardEvents().get(0), "copy carried the card's text");
        assertEquals(text, Editor.getText(), "copy changed nothing");
        assertEquals("cta", focusedCard(), "the card keeps focus after a copy");

        actions().keyDown(Keys.CONTROL).sendKeys("x").keyUp(Keys.CONTROL).perform();
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> clipboardEvents().size() == 2);
        assertEquals(List.of("cut", true, card), clipboardEvents().get(1), "cut carried the card's text");
        Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "Intro.\n\nOutro.".equals(Editor.getText()));
        $("#editorUndoNotice").shouldHave(Condition.text("Deleted"));
    }

    private static List<List<Object>> clipboardEvents() {
        return executeJavaScript("return window.richClipboard;");
    }

    /** True when focus is anywhere in the editor's content: its own contenteditable, or a card or bar inside it. */
    private static boolean focusInEditor() {
        Boolean focused = executeJavaScript("var c = document.querySelector('.pressroom-editor .cm-content');"
                + "return c !== null && c.contains(document.activeElement);");
        return Boolean.TRUE.equals(focused);
    }

    /**
     * ArrowUp, in Chrome. Characterisation test: the behaviour was written with the keys task and is covered here for the
     * first time. From a paragraph below a card ArrowUp lands on the card; from the card it goes to the text above; and in
     * a paragraph wrapped to several visual lines, ArrowUp from the last visual line moves one visual line, not onto the card.
     */
    @Test
    void arrowUpStepsOntoTheCardAndOneVisualLineAtATime() {
        openEntryEditor();
        String words = "wrapping words fill the line ".repeat(40).trim();
        String text = "Top.\n\n[cta href=\"https://example.com\" label=\"Go\"]\n\n" + words + "\n\nEnd.";
        Editor.setText(text);
        $$(Editor.CARD).shouldHave(CollectionCondition.size(1));
        AdminApp.titleField().click();
        for (int i = 0; i < 60 && !editorHasFocus(); i++) {
            actions().sendKeys(Keys.TAB).perform();
        }
        assertTrue(editorHasFocus(), "Tab reached the editor from the title");
        actions().keyDown(Keys.CONTROL).sendKeys(Keys.END).keyUp(Keys.CONTROL).perform();
        // End. -> blank line -> the paragraph's last visual line.
        actions().sendKeys(Keys.ARROW_UP, Keys.ARROW_UP).perform();
        assertEquals(null, focusedCard(), "the paragraph's last visual line is text");
        long last = caretOffset();
        actions().sendKeys(Keys.ARROW_UP).perform();
        assertEquals(null, focusedCard(), "one ArrowUp from the last visual line stays in the paragraph");
        long above = caretOffset();
        assertTrue(above > 0 && above < last, "the caret moved up one visual line: " + above + " from " + last);
        int presses = 0;
        while (focusedCard() == null && presses < 12) {
            actions().sendKeys(Keys.ARROW_UP).perform();
            presses++;
        }
        assertEquals("cta", focusedCard(), "ArrowUp from the paragraph's first visual line reaches the card (via the blank line)");
        assertTrue(presses >= 2, "more than the one press that would be needed from a single line: " + presses);
        actions().sendKeys(Keys.ARROW_UP).perform();
        assertEquals(null, focusedCard(), "ArrowUp from the card goes to the text above it");
        assertTrue(editorHasFocus(), "the editor has focus again");
        assertEquals(text, Editor.getText(), "no key wrote anything");
    }

    private static final String SECTIONED = "Intro.\n\n[section tone=\"soft\"]\n## Selected work\n\n"
            + "A few projects I can talk about in detail.\n\n[cta href=\"https://example.com\" label=\"Get in touch\"]\n[/section]\n\nOutro.";

    /**
     * Spec 2.7 in Chrome: a section is two bars with its lines editable between them, ruled down the side at the height
     * of any other line, and the block inside it is a card. Typing in the body changes only that line; ArrowDown from
     * the body steps onto the card, onto the closing bar and past it; the top bar's Delete removes the whole section in
     * one step and the notice's Undo brings it back.
     */
    @Test
    void aSectionIsABandWithEditableLinesAndACardInside() {
        Editor.withViewport(1400, 840, () -> {
            openEntryEditor();
            Editor.setText(SECTIONED);
            SelenideElement band = $(".pressroom-editor .rich-band[data-block='section']").shouldBe(visible);
            band.shouldHave(Condition.text("Section"), Condition.text("Soft"));
            $(".pressroom-editor .rich-band-end").shouldBe(visible);
            Editor.card("cta").shouldBe(visible);
            $$(".pressroom-editor .cm-line.rich-section-line").shouldHave(CollectionCondition.sizeGreaterThanOrEqual(3));
            screenshot("rich-section-1400.png");
            List<Number> heights = executeJavaScript("var lines = Array.from(document.querySelectorAll('.pressroom-editor .cm-line'));"
                    + "var h = function (t) { return lines.find(function (l) { return l.textContent.indexOf(t) === 0; }).getBoundingClientRect().height; };"
                    + "return [h('A few projects'), h('Outro.')];");
            assertEquals(heights.get(1).doubleValue(), heights.get(0).doubleValue(), 0.5, "a ruled body line is as tall as any other line");

            $$(".pressroom-editor .cm-line.rich-section-line").findBy(Condition.text("A few projects")).click();
            actions().sendKeys(Keys.END, " Yes.").perform();
            String typed = SECTIONED.replace("in detail.", "in detail. Yes.");
            Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> typed.equals(Editor.getText()));

            int presses = 0;
            while (!"cta".equals(focusedCard()) && presses < 3) {
                actions().sendKeys(Keys.ARROW_DOWN).perform();
                presses++;
            }
            assertEquals("cta", focusedCard(), "ArrowDown from the body reaches the card inside the section");
            actions().sendKeys(Keys.ARROW_DOWN).perform();
            assertEquals("rich-band-end", focusedClass(), "ArrowDown from the last block of the body lands on the closing bar");
            actions().sendKeys(Keys.ARROW_DOWN).perform();
            assertTrue(editorHasFocus(), "ArrowDown from the closing bar goes past it, into the text");
            assertEquals(typed, Editor.getText(), "no key wrote anything");

            band.$("button[data-action='delete']").click();
            $("#editorUndoNotice").shouldHave(Condition.text("Deleted"));
            assertEquals("Intro.\n\nOutro.", Editor.getText(), "the whole section went, its body and card with it");
            $("#editorUndoNotice button").click();
            Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> typed.equals(Editor.getText()));
            $(".pressroom-editor .rich-band[data-block='section']").shouldBe(visible);
        });
    }

    /** The class of the focused element, or null when nothing in the page has focus. */
    private static String focusedClass() {
        return executeJavaScript("var el = document.activeElement; return el ? el.className : null;");
    }

    /** How much text lies before the caret in the editor (line breaks not counted): grows downwards, whatever nodes hold the text. */
    private static long caretOffset() {
        Number offset = executeJavaScript("var s = window.getSelection(); var r = document.createRange();"
                + "r.setStart(document.querySelector('.pressroom-editor .cm-content'), 0); r.setEnd(s.anchorNode, s.anchorOffset);"
                + "return r.toString().length;");
        return offset.longValue();
    }

    /** True when the editor's own contenteditable has focus. */
    private static boolean editorHasFocus() {
        Boolean focused = executeJavaScript("return document.activeElement === document.querySelector('.pressroom-editor .cm-content');");
        return Boolean.TRUE.equals(focused);
    }

    /** The block name of the focused card, or null when focus is not on one. */
    private static String focusedCard() {
        return executeJavaScript("var el = document.activeElement;"
                + "return el && el.classList.contains('rich-card') ? el.getAttribute('data-block') : null;");
    }

    /** A site page of hero, cta and section, opened in Rich (as PageIT's preview tests build theirs). */
    private void openSitePageInRich(String text) throws Exception {
        String handle = "richsite" + Long.toString(System.nanoTime(), 36);
        String pageId;
        try (AdminToken token = AdminToken.mint("RichEditorIT", "ADMIN", null)) {
            BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs",
                    Map.of("handle", handle, "name", "Site " + handle, "theme", "site"), 201);
            pageId = BlockScreensIT.send(token.raw(), "POST", "/api/v1/weblogs/" + handle + "/pages",
                    Map.of("title", "Preview page", "slug", "preview-page", "text", text), 201)
                    .path("id").asString(null);
        }
        openPath(PagesMediaApp.pages(handle) + "/" + pageId);
        PagesMediaApp.awaitPageEditor();
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.SURFACE).shouldHave(attribute("data-write-mode", "rich")); // the default
        $(Editor.ROOT).shouldBe(visible);
    }

    /** Spec 2.9: in Rich a click on a block in the preview focuses its card (and does not show it as text). */
    @Test
    void aPreviewClickFocusesTheCard() throws Exception {
        openSitePageInRich("[hero side=\"right\"]\nThe first block.\n[/hero]\n\n"
                + "[cta href=\"https://example.com/book\" label=\"The second block\"]\n\n"
                + "[section tone=\"soft\"]\nThe third block.\n[/section]");
        try {
            Editor.choosePreview(Editor.PREVIEW_SIDE);
            switchTo().frame($(Editor.PREVIEW_FRAME).shouldBe(visible));
            try {
                $("#previewArticle").shouldHave(Condition.text("The first block."), Duration.ofSeconds(5));
                executeJavaScript("Array.from(document.querySelectorAll('#previewArticle p'))"
                        + ".find(function (p) { return p.textContent.indexOf('The first block.') >= 0; }).click();");
            } finally {
                switchTo().defaultContent();
            }
            Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> "hero".equals(focusedCard()));
            Editor.card("hero").shouldBe(visible);
        } finally {
            Editor.choosePreview(Editor.PREVIEW_OFF);
        }
    }

    private static void screenshot(String name) {
        try {
            Files.createDirectories(SHOTS);
            Files.write(SHOTS.resolve(name), ((TakesScreenshot) WebDriverRunner.getWebDriver()).getScreenshotAs(OutputType.BYTES));
        } catch (IOException e) {
            throw new IllegalStateException("cannot save " + name, e);
        }
    }
}
