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
package com.wikantik.pressroom.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Layout rules of pressroom.css whose loss no component test can see: jsdom applies no stylesheet, and the browser
 * suite looks for elements, not for what covers them.
 */
class AdminLayoutCssTest {

    private static String css;

    @BeforeAll
    static void read() throws IOException {
        css = Files.readString(Paths.get("src/main/webapp/pressroom-ui/styles/pressroom.css"), StandardCharsets.UTF_8)
                .replaceAll("(?s)/\\*.*?\\*/", "");
    }

    /** Bootstrap paints the active tab in a fixed near-black, 1.21:1 on the dark surface. */
    @Test
    void theActiveTabTakesTheInkOfTheTheme() {
        assertTrue(rule(".nav-tabs").contains("--bs-nav-tabs-link-active-color: var(--ink)"));
    }

    /** An absolute footer over a fixed body margin covered the last 25px of a page once it was two lines tall. */
    @Test
    void theFooterIsInTheFlowOnBothTheReactShellAndTheJsps() {
        String footer = rule(".footer");
        assertFalse(footer.contains("absolute") || footer.contains("fixed"), "the footer must take its own space");
        assertTrue(footer.contains("margin-top: auto"), "on a short page the footer still sits at the bottom");
        assertTrue(rule("body").contains("min-height: 100vh"));
        // The React screens draw banner, content and footer one level down, in the shell's root element.
        assertTrue(rule("#pressroom-root").contains("flex-direction: column"));
    }

    /** Bootstrap's own {@code :focus} rules on these set {@code outline: 0}, which outranks the global ring. */
    @Test
    void theControlsOfAFormShowTheFocusRing() {
        for (String control : new String[] {".form-control", ".form-select", ".form-check-input"}) {
            assertTrue(rule(control + ":focus-visible").contains("outline: 2px solid var(--focus)"), control);
        }
    }

    /** A fixed tile height let a long name run under the tile below. */
    @Test
    void aMediaTileGrowsWithItsContent() {
        String tile = rule(".align-images");
        assertTrue(tile.contains("min-height:"), tile);
        assertFalse(Pattern.compile("(?<!-)height:").matcher(tile).find(), "a fixed height clips or spills the name");
    }

    @Test
    void aLongUnbrokenEntryTitleBreaksRatherThanWideningTheTable() {
        assertTrue(rule(".entry-cell").contains("overflow-wrap: anywhere"));
    }

    /** The declarations of the first rule whose selector list names {@code selector} exactly. */
    private static String rule(String selector) {
        Matcher m = Pattern.compile("(?m)(?:^|,\\s*)" + Pattern.quote(selector) + "\\s*(?:,[^{}]*)?\\{([^}]*)}").matcher(css);
        assertTrue(m.find(), "pressroom.css has no rule for " + selector);
        return m.group(1);
    }
}
