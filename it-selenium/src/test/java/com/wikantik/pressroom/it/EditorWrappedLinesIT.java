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

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.wikantik.pressroom.it.support.AdminApp;
import com.wikantik.pressroom.it.support.Editor;
import com.wikantik.pressroom.it.support.PressroomIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.Keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.actions;
import static com.codeborne.selenide.Selenide.sleep;

/**
 * ArrowDown through a wrapped paragraph, at the CodeMirror version the editor
 * holds, and the probe that the IT browser can show Rich mode at all.
 *
 * <p>CodeMirror 6.43.15 was suspected of skipping a visual line, or jumping the
 * caret sideways, when ArrowDown crosses wrapped lines. Rich mode (spec 2.10)
 * leans on exactly that movement, so this is the check to re-run before any
 * {@code @codemirror/view} bump. See "Entry editing" in {@code docs/dev/entries.md}.
 */
class EditorWrappedLinesIT extends PressroomIT {

    @BeforeEach
    void openTheEditor() {
        loginAsAdmin();
        openPath(AdminApp.newEntry(WEBLOG_HANDLE));
        AdminApp.awaitEditor();
        $(Editor.ROOT).should(exist);
        Editor.choosePreview(Editor.PREVIEW_OFF);
        $(Editor.ROOT).shouldBe(visible);
    }

    /** Rich is offered only for a fine pointer on a wide viewport; headless Chrome must say so. */
    @Test
    void theItBrowserOffersRich() {
        Boolean fine = executeJavaScript("return window.matchMedia('(pointer: fine)').matches");
        Long width = executeJavaScript("return window.innerWidth");
        assertTrue(Boolean.TRUE.equals(fine), "the IT browser must report (pointer: fine)");
        assertTrue(width != null && width >= 760, "the IT viewport must be at least 760px wide, was " + width);
    }

    @Test
    void arrowDownFromEachVisualLineLandsOnTheNext() {
        String words = IntStream.rangeClosed(1, 120).mapToObj(i -> "word" + i).collect(Collectors.joining(" "));
        Editor.setText(words + "\n\nAfter.");

        Map<String, Object> m = executeJavaScript(
            "const lines = document.querySelectorAll('.pressroom-editor .cm-content .cm-line');"
            + "return {para: lines[0].getBoundingClientRect().height,"
            + " one: lines[lines.length - 1].getBoundingClientRect().height};");
        double lineHeight = ((Number) m.get("one")).doubleValue();
        double paragraph = ((Number) m.get("para")).doubleValue();
        int visualLines = (int) Math.round(paragraph / lineHeight);
        assertTrue(paragraph >= 3 * lineHeight,
            "the paragraph must wrap to at least three visual lines, was " + paragraph + " / " + lineHeight);

        $(Editor.ROOT + " .cm-line").click();
        actions().keyDown(Keys.CONTROL).sendKeys(Keys.HOME).keyUp(Keys.CONTROL).perform();
        actions().sendKeys(Keys.HOME).perform();

        double charWidth = ((Number) executeJavaScript(
            "return parseFloat(getComputedStyle(document.querySelector('.pressroom-editor .cm-content')).fontSize) * 0.7;"))
            .doubleValue();
        double[] start = caretAtLineStart(charWidth);
        double previous = start[0];
        for (int i = 1; i < visualLines; i++) {
            actions().sendKeys(Keys.ARROW_DOWN).perform();
            double[] now = caretAfterMoveFrom(previous);
            double step = (now[0] - previous) / lineHeight;
            assertTrue(step > 0.5 && step < 1.5,
                "ArrowDown " + i + " moved " + step + " line heights (top " + previous + " -> " + now[0] + ")");
            assertTrue(Math.abs(now[1] - start[1]) <= charWidth,
                "ArrowDown " + i + " moved the caret sideways: left " + start[1] + " -> " + now[1]);
            previous = now[0];
        }
        actions().sendKeys(Keys.ARROW_DOWN).perform();
        double[] blank = caretAfterMoveFrom(previous);
        assertTrue((blank[0] - previous) / lineHeight > 0.5 && (blank[0] - previous) / lineHeight < 1.5,
            "ArrowDown from the last visual line must land on the blank line");
        actions().sendKeys(Keys.ARROW_DOWN).perform();
        // The blank line is empty, so one more ArrowDown reaches "After.".
        String landed = "";
        for (int i = 0; i < 40 && !"After.".equals(landed); i++) {
            sleep(50);
            landed = executeJavaScript(
                "const s = window.getSelection(); return s.anchorNode ? s.anchorNode.textContent : '';");
        }
        assertEquals("After.", landed, "ArrowDown from the blank line must reach the After. line");
    }

    /**
     * The caret is drawn from a layer CodeMirror measures on the next animation
     * frame, so a read straight after the key press can still see the old
     * position. Waits up to two seconds for it to leave {@code oldTop}; a caret
     * that never leaves is returned as is, and the assertions name the fault.
     */
    private static double[] caretAfterMoveFrom(double oldTop) {
        double[] c = caret();
        for (int i = 0; i < 40 && c[0] == oldTop; i++) {
            sleep(50);
            c = caret();
        }
        return c;
    }

    /**
     * The caret after Home, once it has been drawn at the start of the first
     * line: its left within {@code charWidth} of that line's left edge. Until
     * then a read could still return the click position, mid-paragraph, and
     * make every later sideways check meaningless.
     */
    private static double[] caretAtLineStart(double charWidth) {
        double lineLeft = ((Number) executeJavaScript(
            "return document.querySelector('.pressroom-editor .cm-content .cm-line').getBoundingClientRect().left;"))
            .doubleValue();
        double[] c = caret();
        for (int i = 0; i < 40 && c[1] - lineLeft > charWidth; i++) {
            sleep(50);
            c = caret();
        }
        assertTrue(c[1] - lineLeft <= charWidth,
            "after Home the caret must sit at the start of the paragraph: left " + c[1] + ", line left " + lineLeft);
        return c;
    }

    /** The caret's top and left, in viewport pixels. */
    private static double[] caret() {
        List<Number> r = executeJavaScript(
            "const r = document.querySelector('.pressroom-editor .cm-cursor-primary').getBoundingClientRect();"
            + "return [r.top, r.left];");
        return new double[] {r.get(0).doubleValue(), r.get(1).doubleValue()};
    }
}
