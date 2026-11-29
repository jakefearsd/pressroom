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
package com.wikantik.pressroom.ui.rendering;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sites phase 6, Task 3, criterion 13 (the no-script half): the dropdown is a
 * {@code <details>} and needs no script, so the macro and the theme partials
 * that draw it carry no {@code <script>} and no inline event handler, and the
 * site theme's CSS-only drawer toggle is the checkbox it was.
 */
class NavDropdownCspTest {

    private static final Path VELOCITY = Paths.get("src/main/webapp/WEB-INF/velocity");
    private static final Path THEMES = Paths.get("src/main/webapp/themes");
    private static final Pattern HANDLER = Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);

    /** The macros of the dropdown, each from its opening line to its closing line. */
    @Test
    void theDropdownMacrosCarryNoScriptAndNoInlineHandler() throws IOException {
        String vm = Files.readString(VELOCITY.resolve("weblog.vm"), StandardCharsets.UTF_8);
        for (String macro : List.of("#macro(showPageLinks $weblog)", "#macro(showNavSubOpen $subOwner)")) {
            int from = vm.indexOf(macro);
            assertTrue(from >= 0, macro);
            String body = vm.substring(from, vm.indexOf("\n#**", from));
            assertNoScript(body, macro);
        }
    }

    /** The partials that call the macro for their nav, and frontpage's tabs, add no script. */
    @Test
    void theNavMarkupOfEveryThemeCarriesNoNewScriptOrHandler() throws IOException {
        List<String> nav = new ArrayList<>();
        for (String theme : List.of("journal", "portfolio", "travel", "site", "frontpage")) {
            try (var files = Files.list(THEMES.resolve(theme))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".vm")).toList()) {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    Matcher navBlock = Pattern.compile("<nav\\b.*?</nav>", Pattern.DOTALL).matcher(text);
                    while (navBlock.find()) {
                        nav.add(file + ":\n" + navBlock.group());
                    }
                }
            }
        }
        assertTrue(nav.size() >= 15, "the nav blocks were found: " + nav.size());
        for (String block : nav) {
            assertNoScript(block, block);
        }
    }

    /** The drawer: a checkbox, its label and the nav as siblings, with no script to flip it. */
    @Test
    void theSiteDrawerStaysACheckboxToggle() throws IOException {
        String header = Files.readString(THEMES.resolve("site/_header.vm"), StandardCharsets.UTF_8);
        assertTrue(header.contains(
                "<input class=\"st-menu-toggle\" id=\"st-menu-toggle\" type=\"checkbox\">"), header);
        assertTrue(header.contains("<label class=\"st-menu-btn\" for=\"st-menu-toggle\">"), header);
        assertEquals(0, header.split("<script", -1).length - 1, header);
        // the dropdown is not a second drawer: no checkbox of its own in the macro
        String vm = Files.readString(VELOCITY.resolve("weblog.vm"), StandardCharsets.UTF_8);
        int sub = vm.indexOf("#macro(showNavSubOpen $subOwner)");
        assertTrue(!vm.substring(sub, vm.indexOf("\n#**", sub)).contains("type=\"checkbox\""));
    }

    private static void assertNoScript(String text, String label) {
        assertTrue(!text.toLowerCase(java.util.Locale.ROOT).contains("<script"), "a script in " + label);
        assertTrue(!HANDLER.matcher(text).find(), "an inline handler in " + label);
        assertTrue(!text.toLowerCase(java.util.Locale.ROOT).contains("javascript:"), "javascript: in " + label);
    }
}
