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
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 6, Task 3: every theme's stylesheet styles the nav dropdown
 * ({@code .nav-sub}), gives its summary a visible keyboard focus, hides the
 * screen-reader label's text visually and stops the browser's default
 * disclosure marker; the site theme's minimal header and its 40rem drawer
 * flow the open list inside the drawer. A contract check on the CSS text, in
 * the style of {@code BlockStylesThemeContractTest}; the markup is
 * {@code NavDropdownThemeRenderingTest}'s.
 */
class NavDropdownStylesheetTest {

    private static final Path THEMES = Paths.get("src/main/webapp/themes");

    private static String css(String theme) throws IOException {
        return Files.readString(THEMES.resolve(theme + "/" + theme + "-custom.css"), StandardCharsets.UTF_8);
    }

    @Test
    void everyThemeStylesTheDropdownItsFocusItsHiddenLabelAndItsMarker() throws IOException {
        for (String theme : List.of("journal", "portfolio", "travel", "site", "frontpage")) {
            String css = css(theme);
            assertTrue(css.contains(".nav-sub {") || css.contains(".nav-sub{")
                    || css.contains(".nav-sub,") || css.contains(".nav-sub "), theme + ": no .nav-sub rule");
            assertTrue(css.contains(".nav-sub summary:focus-visible"), theme + ": no visible focus on the summary");
            assertTrue(css.contains(".nav-sub-label"), theme + ": the label's text is not hidden");
            assertTrue(css.contains(".nav-sub summary::-webkit-details-marker"), theme + ": the default marker stays");
            assertTrue(css.contains(".nav-sub-caret"), theme + ": no caret");
            assertTrue(css.contains(".nav-sub > ul"), theme + ": no panel rule");
        }
    }

    /**
     * The visual pass of Task 7 ({@code NavDropdownScreensIT}): the caret was a 15 by 12 pixel target
     * (WCAG 2.5.8 asks for 24), so every theme's summary rule gives it a 24px box.
     */
    @Test
    void everyThemesCaretIsATwentyFourPixelTarget() throws IOException {
        for (String theme : List.of("journal", "portfolio", "travel", "site", "frontpage")) {
            String css = css(theme);
            int rule = css.indexOf(".nav-sub summary {");
            assertTrue(rule >= 0, theme + ": no summary rule");
            String body = css.substring(rule, css.indexOf('}', rule));
            assertTrue(body.contains("min-width: 24px") && body.contains("min-height: 24px"),
                    theme + ": the caret is not a 24px target: " + body);
        }
    }

    /**
     * The visual pass of Task 7: portfolio's {@code ul.rCategory li { display: inline }} outranked the
     * dropdown's item rule, so the caret wrapped under its link; the site theme's inline header puts the
     * nav at the right edge, where a panel opening rightwards ran off the page.
     */
    @Test
    void theItemRulesWinWhereAThemeHadAStrongerOne() throws IOException {
        assertTrue(css("portfolio").contains(".pf-nav ul.rCategory li.has-sub"),
                "portfolio: the dropdown item must outrank ul.rCategory li");
        assertTrue(css("site").contains("body.st-hd-inline .st-menu .nav-sub > ul { left: auto; right: 0; }"),
                "site inline header: the panel opens leftwards from the right edge");
    }

    @Test
    void theSiteThemeFlowsTheOpenListInsideTheDrawerAtEveryHeaderAndNarrowWidth() throws IOException {
        String css = css("site");
        String minimal = "body.st-hd-minimal .st-menu .nav-sub > ul";
        assertTrue(css.contains(minimal), "minimal header: the list flows inside the drawer");
        int narrow = css.indexOf("@media (max-width: 40rem)");
        assertTrue(narrow >= 0);
        assertTrue(css.indexOf(".st-menu .nav-sub > ul", narrow) > narrow, "40rem: the list flows inside the drawer");
        // the existing rule that keeps the toggle, label and nav in sibling order is untouched
        assertTrue(css.contains("body.st-hd-minimal .st-menu-toggle:checked ~ .st-menu {"));
    }
}
