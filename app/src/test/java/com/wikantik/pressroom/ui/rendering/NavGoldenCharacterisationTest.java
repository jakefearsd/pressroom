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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Characterisation test, written against the code as it stood before the
 * owner-controlled menu (sites phase 1, Task 7) and passing against it at
 * once: it pins acceptance criterion 4, "a blog without a menu has a nav
 * identical to today's". For each bundled theme, a blog with published nav
 * pages, a front door and two categories of its own renders its home page,
 * and the theme's nav block ({@code qj-nav}, {@code pf-nav}, {@code tg-nav},
 * {@code st-menu}, frontpage's {@code fd-tabs}) must equal the golden copy
 * beside this class ({@code nav-golden-<theme>.html}), byte for byte. The
 * {@code site} golden was taken from that theme's first render: it is
 * journal's nav byte for byte bar the opening tag and its first indent.
 *
 * <p>A golden changes only when the nav is meant to change; then regenerate
 * it from the new output and say why in the commit.
 */
class NavGoldenCharacterisationTest {

    private static final Pattern NAV = Pattern.compile(
            "<nav class=\"(?:qj-nav|pf-nav|tg-nav|st-menu|fd-tabs)\"[^>]*>.*?</nav>", Pattern.DOTALL);

    private final SiteChromeFixture fixture = new SiteChromeFixture("navgolden");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void navOfABlogWithoutMenuMatchesGolden() throws Exception {
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog blog = fixture.blog("navgolden" + theme, theme, false);
            String body = fixture.render(blog, PageType.FRONT_DOOR);
            Matcher nav = NAV.matcher(body);
            assertTrue(nav.find(), theme + ": no nav block:\n" + body);
            String actual = nav.group();
            assertFalse(nav.find(), theme + ": one nav block only:\n" + body);
            assertEquals(golden(theme), actual, theme + ": the nav changed");
        }
    }

    private static String golden(String theme) throws IOException {
        String name = "nav-golden-" + theme + ".html";
        try (InputStream in = NavGoldenCharacterisationTest.class.getResourceAsStream(name)) {
            assertNotNull(in, "missing golden " + name);
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            // the file ends with a newline; the fragment does not
            return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        }
    }
}
