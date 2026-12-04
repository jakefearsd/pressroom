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
package com.wikantik.pressroom.it.support;

import java.time.Duration;

import com.codeborne.selenide.Selenide;
import com.codeborne.selenide.SelenideElement;
import com.codeborne.selenide.WebDriverRunner;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.TimeoutException;

import static com.codeborne.selenide.Condition.attribute;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The one place the browser suite names the Markdown editor's DOM. Every
 * read and write goes through the page's own seam functions
 * (pressroomGetEntryText / pressroomSetEntryText), never the editor's internals,
 * so replacing the editor again is a change to this class only.
 *
 * <p>It exists because the previous swap was not like that: 25 IT classes
 * each declared their own copy of the old editor's root selector, so
 * retiring that editor meant editing 25 files with no business knowing what
 * the editor is made of.
 */
public final class Editor {

    /** The editor's root element; visible once the bundle has mounted. */
    public static final String ROOT = ".pressroom-editor .cm-editor";
    public static final String CONTENT = ".pressroom-editor .cm-content";
    public static final String TOOLBAR = "#editorToolbar";
    /**
     * The Preview menu: its button, and inside it the control's three places (off, side by side, full width) and the
     * device-width control. The panel is closed until the button is clicked, so a click goes through
     * {@link #choosePreview(String)}, never straight at one of these buttons.
     */
    public static final String PREVIEW_MENU_BUTTON = "#editorPreviewButton";
    public static final String PREVIEW_OFF = "#editorPreviewPlace button[data-value='off']";
    public static final String PREVIEW_SIDE = "#editorPreviewPlace button[data-value='side']";
    public static final String PREVIEW_FULL = "#editorPreviewPlace button[data-value='full']";
    public static final String WIDTH_FIT = "#editorPreviewWidth button[data-value='fit']";
    public static final String WIDTH_PHONE = "#editorPreviewWidth button[data-value='phone']";
    public static final String WIDTH_DESKTOP = "#editorPreviewWidth button[data-value='desktop']";
    /** The Rich | Source control and its two buttons (offered on a desktop browser). */
    public static final String WRITE_MODE = "#editorWriteMode";
    public static final String WRITE_RICH = "#editorWriteMode button[data-value='rich']";
    public static final String WRITE_SOURCE = "#editorWriteMode button[data-value='source']";
    /** A block shortcode drawn as a card (Rich only). */
    public static final String CARD = ".pressroom-editor .rich-card";
    /** The More tools menu: its button, and the menu that holds the lesser formatting tools. */
    public static final String MORE_MENU_BUTTON = "#editorMoreButton";
    public static final String SURFACE = "#editorSurface";
    public static final String PREVIEW_PANE = "#editorPreviewPane";
    public static final String PREVIEW_FRAME = "#editorPreviewPane iframe";

    /** The toolbar control that opens the media chooser. */
    public static final String MEDIA_INSERT = "#editorToolbar button[data-cmd='image']";

    /**
     * Runs {@code body} with a {@code width} x {@code height} <em>viewport</em> (the window also carries the
     * browser's own chrome, so it is asked for that much more) and restores the window afterwards.
     */
    public static void withViewport(int width, int height, Runnable body) {
        Dimension original = WebDriverRunner.getWebDriver().manage().window().getSize();
        try {
            long chrome = ((Number) executeJavaScript("return window.outerHeight - window.innerHeight")).longValue();
            WebDriverRunner.getWebDriver().manage().window().setSize(new Dimension(width, height + (int) chrome));
            body.run();
        } finally {
            WebDriverRunner.getWebDriver().manage().window().setSize(original);
        }
    }

    /**
     * The surface fills the viewport height left under the page header: its bottom edge is within a few pixels
     * of the viewport's foot less the 24px bottom margin, wherever the header ended (spec criterion 1).
     */
    public static void assertSurfaceReachesViewportFoot() {
        // After a window resize the surface measures itself again (a resize listener, a ResizeObserver), a frame
        // or more later: waited for, and the last numbers measured are the failure's.
        double[] last = new double[2];
        try {
            Selenide.Wait().withTimeout(Duration.ofSeconds(5)).until(driver -> {
                executeJavaScript("window.scrollTo(0, 0)");
                last[0] = ((Number) executeJavaScript(
                        "return document.querySelector('#editorSurface').getBoundingClientRect().bottom")).doubleValue();
                last[1] = ((Number) executeJavaScript("return window.innerHeight")).doubleValue() - 24;
                return Math.abs(last[0] - last[1]) <= 4;
            });
        } catch (TimeoutException e) {
            fail("the surface ends at " + last[0] + "px; the viewport's foot less the margin is " + last[1] + "px", e);
        }
    }

    private Editor() { }

    /**
     * Clicks one of the Preview menu's controls ({@link #PREVIEW_OFF} ... {@link #WIDTH_DESKTOP}), opening the menu
     * first when the control is not showing. Picking closes the menu, so a following pick opens it again.
     */
    public static void choosePreview(String control) {
        if (!$(control).is(visible)) {
            $(PREVIEW_MENU_BUTTON).shouldBe(visible).click();
        }
        $(control).shouldBe(visible).click();
    }

    /** The first card drawn for the block shortcode {@code block} (its name, e.g. "hero"). */
    public static SelenideElement card(String block) {
        return $(CARD + "[data-block='" + block + "']");
    }

    /** Chooses Rich on the surface (and waits for the editor to be in it). */
    public static void useRich() {
        $(WRITE_RICH).shouldBe(visible).click();
        $(SURFACE).shouldHave(attribute("data-write-mode", "rich"));
    }

    /** Chooses Source on the surface (and waits for the editor to be in it). */
    public static void useSource() {
        $(WRITE_SOURCE).shouldBe(visible).click();
        $(SURFACE).shouldHave(attribute("data-write-mode", "source"));
    }

    /**
     * Forgets the remembered Rich | Source choice (every {@code pressroom.editor.writeMode.v1:} key), so one test's
     * choice never reaches the next in a shared browser. A page with no storage (a blank tab) is ignored.
     */
    public static void forgetWriteMode() {
        if (!WebDriverRunner.hasWebDriverStarted()) {
            return;
        }
        executeJavaScript(
                "try { Object.keys(window.localStorage)"
                        + ".filter(function (k) { return k.indexOf('pressroom.editor.writeMode.v1:') === 0; })"
                        + ".forEach(function (k) { window.localStorage.removeItem(k); }); } catch (e) { /* no storage here */ }");
    }

    public static SelenideElement root() {
        return $(ROOT).shouldBe(visible);
    }

    /**
     * Replaces the whole text. The JSP editors expose {@code pressroomSetEntryText}; the React admin's editor
     * has no global, so there the contenteditable is selected and replaced as one insertion (a single
     * multi-character input, which CodeMirror takes verbatim: no bracket pairing, no auto-indent).
     */
    public static void setText(String markdown) {
        root();
        executeJavaScript(
                "if (typeof pressroomSetEntryText === 'function') { pressroomSetEntryText(arguments[1]); return; }"
                        + "var el = arguments[0]; el.focus(); document.execCommand('selectAll');"
                        + "if (arguments[1] === '') { document.execCommand('delete'); }"
                        + "else { document.execCommand('insertText', false, arguments[1]); }",
                $(CONTENT).shouldBe(visible).toWebElement(), markdown);
    }

    public static String getText() {
        root();
        return executeJavaScript(
                "if (typeof pressroomGetEntryText === 'function') { return pressroomGetEntryText(); }"
                        + "return Array.from(arguments[0].querySelectorAll('.cm-line')).map(function (l) { return l.textContent; }).join('\\n');",
                $(CONTENT).toWebElement());
    }

    /** Types through the keyboard, for tests that need real input events. */
    public static void type(String text) {
        $(CONTENT).shouldBe(visible).click();
        $(CONTENT).sendKeys(text);
    }
}
