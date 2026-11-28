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

import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.TestUtils;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogTheme;
import com.wikantik.pressroom.ui.rendering.SiteChromeFixture.PageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The favicon in the head of every theme (per-site favicon, task 4).
 *
 * <p>{@link #unsetFaviconRendersTheTodayTagOnEveryHead} is a characterisation
 * test: it was written before any template changed and passes against the
 * old, hard-coded tag. It pins that a blog that names no favicon renders the
 * platform tag exactly as before, on every page type of every bundled theme
 * and on the shared fallback page template.
 */
class FaviconHeadRenderingTest {

    static final String PLATFORM_TAG =
            "<link href=\"http://localhost:8080/pressroom/favicon.svg\" rel=\"icon\" type=\"image/svg+xml\" />";

    private final SiteChromeFixture fixture = new SiteChromeFixture("favhead");

    @BeforeEach
    void setUp() throws Exception {
        fixture.setUp();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.tearDown();
    }

    @Test
    void unsetFaviconRendersTheTodayTagOnEveryHead() throws Exception {
        List<String> failures = new ArrayList<>();
        for (String theme : SiteChromeFixture.THEMES) {
            Weblog blog = fixture.blog("favunset" + theme, theme, false);
            for (PageType type : PageType.values()) {
                countTag(failures, theme + " " + type, fixture.render(blog, type), PLATFORM_TAG);
            }
        }
        Weblog custom = fixture.blog("favunsetcustom", WeblogTheme.CUSTOM, false);
        countTag(failures, "the fallback page template", fixture.render(custom, PageType.PAGE), PLATFORM_TAG);
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    static void countTag(List<String> failures, String label, String body, String tag) {
        int count = body.split(java.util.regex.Pattern.quote(tag), -1).length - 1;
        if (count != 1) {
            failures.add(label + ": expected the tag once, found " + count);
        }
    }
}
