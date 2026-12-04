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

import java.time.Duration;

import com.codeborne.selenide.SelenideElement;
import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.switchTo;

/**
 * The editor's preview pane, driven the way an author drives it.
 *
 * <p>This exists because the preview shipped broken and nothing noticed: the
 * endpoint's {@code @RequestParam}s were unnamed, the build does not pass
 * {@code -parameters}, and so every real request threw while the unit tests --
 * which call the controller method directly, with arguments already bound --
 * carried on passing. {@code ControllerMetadataTest} now fails on an unnamed
 * parameter; this fails if the preview stops rendering for any other reason.
 *
 * <p>It also pins the thing that makes a server-rendered preview worth having:
 * shortcodes expand here exactly as they will on the published page, which no
 * in-browser Markdown library could do.
 *
 * <p>Both tests read the rendered fragment <em>inside the iframe</em>. The
 * preview is not a bare HTML dump into a div any more: it is the weblog's own
 * theme shell, framed, fed over {@code postMessage}. Reading it from the
 * parent document would find nothing at all, which is the point -- the iframe
 * is the feature.
 */
class MarkdownPreviewIT extends PressroomIT {

    /** The preview control's Full place, and the frame it reveals. */
    private static final String PREVIEW_BUTTON = Editor.PREVIEW_FULL;
    private static final String PREVIEW_FRAME = Editor.PREVIEW_FRAME;

    /**
     * The shell renders through the theme, so the article carries the theme's
     * own prose class -- the fixture weblog is on journal.
     */
    private static final String PREVIEW_ARTICLE = "#previewArticle.qj-prose";

    /** The push is debounced by 400ms and then round-trips to the server. */
    private static final Duration RENDER = Duration.ofSeconds(5);

    @BeforeEach
    void logIn() {
        loginAsAdmin();
    }

    /**
     * Opens the add-entry screen with the editor mounted and the write pane
     * showing.
     *
     * <p>The preview control persists in {@code localStorage} and the browser
     * lives for the whole class, so the previous test's Preview click is
     * still in force when the next one opens the page -- and with the preview full
     * {@code .editor-write} is {@code display:none}, where
     * {@code Editor.setText} would wait forever for a pane that is never
     * shown. Waiting for the editor to exist first is what makes the reset
     * click land on a page whose handlers are bound.
     */
    private void openEditorInWriteMode() {
        openPath(AdminApp.newEntry(WEBLOG_HANDLE));
        AdminApp.awaitEditor();
        $(Editor.ROOT).should(exist);
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.ROOT).shouldBe(visible);
    }

    @Test
    void thePreviewRendersMarkdownThroughTheServer() {
        String suffix = Long.toString(System.nanoTime(), 36);

        openEditorInWriteMode();
        AdminApp.titleField().setValue("IT Preview " + suffix);
        Editor.setText("## Heading " + suffix + "\n\nA **bold** word.\n");

        Editor.choosePreview(PREVIEW_BUTTON);

        switchTo().frame($(PREVIEW_FRAME).shouldBe(visible));
        // Markdown became HTML, which only the server does.
        $(PREVIEW_ARTICLE).shouldHave(text("Heading " + suffix), RENDER);
        $(PREVIEW_ARTICLE + " h2").should(exist);
        $(PREVIEW_ARTICLE + " strong").shouldHave(text("bold"));
        switchTo().defaultContent();
    }

    /**
     * Split mode is the theme, live: the frame carries the weblog's own
     * stylesheet, and typing in the left pane reaches the right one without
     * anybody clicking anything.
     */
    @Test
    void theSplitPaneIsTheThemeAndFollowsTyping() {
        openEditorInWriteMode();
        Editor.setText("## Field notes\n\nSome *emphasis*.");

        Editor.choosePreview(Editor.PREVIEW_SIDE);
        SelenideElement frame = $(PREVIEW_FRAME).shouldBe(visible);
        switchTo().frame(frame);
        $("link[rel='stylesheet'][href*='journal']").should(exist);
        $(PREVIEW_ARTICLE + " h2").shouldHave(text("Field notes"), RENDER);
        switchTo().defaultContent();

        Editor.type("\n\nA new paragraph.");
        switchTo().frame($(PREVIEW_FRAME));
        // Wherever the caret landed: the editor fills its pane, so a click below the text puts the caret at its end.
        $$(PREVIEW_ARTICLE + " p").findBy(text("A new paragraph.")).should(exist, RENDER);
        switchTo().defaultContent();
    }

    /**
     * The surface has a height of its own, so the full-width preview is the editing surface's size and not a
     * short strip (spec criterion 1): with a 1400x840 viewport the surface ends at the viewport's foot (less its
     * margin) and the pane is at least 420px and fills what is left under the toolbar and the status line.
     */
    @Test
    void previewFullIsAsTallAsTheSurface() {
        Editor.withViewport(1400, 840, () -> {
            try {
                openEditorInWriteMode();
                Editor.choosePreview(Editor.PREVIEW_FULL);
                $(PREVIEW_FRAME).shouldBe(visible);
                Editor.assertSurfaceReachesViewportFoot();
                double pane = rect("#editorPreviewPane", "height");
                double surface = rect(Editor.SURFACE, "height");
                double toolbar = rect(Editor.TOOLBAR, "height");
                double status = rect("#editorStatus", "height");
                assertTrue(pane >= 420, "the preview pane is " + pane + "px tall");
                assertTrue(pane >= surface - toolbar - status - 4,
                        "the pane (" + pane + ") fills the surface (" + surface + ") less toolbar (" + toolbar
                                + ") and status (" + status + ")");
            } finally {
                Editor.choosePreview(Editor.PREVIEW_OFF);
            }
        });
    }

    /**
     * The frame is a real device: in Side, Desktop lays the page out 1280px wide and Phone 390px, whatever the
     * window (spec criterion 2). The frame's own viewport is read from inside it.
     */
    @Test
    void theFrameViewportIsTheDeviceWidth() {
        for (int window : new int[] {1400, 1000}) {
            Editor.withViewport(window, 840, () -> {
                try {
                    openEditorInWriteMode();
                    Editor.choosePreview(Editor.PREVIEW_SIDE);
                    $(PREVIEW_FRAME).shouldBe(visible);
                    Editor.choosePreview(Editor.WIDTH_DESKTOP);
                    assertEquals(1280L, frameInnerWidth(), "Desktop at window " + window);
                    Editor.choosePreview(Editor.WIDTH_PHONE);
                    assertEquals(390L, frameInnerWidth(), "Phone at window " + window);
                } finally {
                    Editor.choosePreview(Editor.PREVIEW_OFF);
                }
            });
        }
    }

    /**
     * With nothing chosen the width is Fit: the page is laid out at the pane's own width and drawn 1:1, so the
     * frame's viewport is the pane's width and the frame's box is as wide as the pane.
     */
    @Test
    void theDefaultWidthIsFitAtTheWidthOfThePane() {
        Editor.withViewport(1400, 840, () -> {
            try {
                openEditorInWriteMode();
                Editor.choosePreview(Editor.PREVIEW_SIDE);
                $(PREVIEW_FRAME).shouldBe(visible);
                $(Editor.WIDTH_FIT).shouldHave(com.codeborne.selenide.Condition.attribute("aria-checked", "true"));
                com.codeborne.selenide.Selenide.Wait().withTimeout(RENDER).until(driver -> Math.abs(
                        frameInnerWidth() - rect("#editorPreviewPane", "width")) <= 2);
                double pane = rect("#editorPreviewPane", "width");
                assertTrue(Math.abs(frameInnerWidth() - pane) <= 2, "the frame's viewport is the pane's width " + pane);
                assertTrue(Math.abs(rect(PREVIEW_FRAME, "width") - pane) <= 2,
                        "the frame is drawn as wide as the pane (scale 1): " + rect(PREVIEW_FRAME, "width") + " vs " + pane);
            } finally {
                Editor.choosePreview(Editor.PREVIEW_OFF);
            }
        });
    }

    private static long frameInnerWidth() {
        switchTo().frame($(PREVIEW_FRAME));
        try {
            return ((Number) executeJavaScript("return window.innerWidth")).longValue();
        } finally {
            switchTo().defaultContent();
        }
    }

    private static double rect(String selector, String property) {
        Object value = executeJavaScript(
                "return document.querySelector(arguments[0]).getBoundingClientRect()[arguments[1]]", selector, property);
        return ((Number) value).doubleValue();
    }
}
