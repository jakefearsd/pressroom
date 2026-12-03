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
package com.wikantik.pressroom.business;

import com.wikantik.pressroom.business.plugins.PluginManager;
import com.wikantik.pressroom.business.shortcodes.ShortcodeExpander;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.util.HTMLSanitizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Characterisation test: what the real pipeline does with a registered shortcode written inside
 * Markdown code. It passes at once against the unchanged server; it records behaviour the Rich
 * editor's card scan follows (a column-0 whole-line tag in a fence is a card).
 *
 * <p>The expander runs before CommonMark and knows nothing of Markdown code, so a registered tag
 * in a fence, an indented block or a code span is expanded, and the HTML it produced then shows
 * as code (CommonMark escapes it). {@code [[name]]} is the way to show a tag's text.
 */
class ShortcodeInCodeRenderingTest {

    private static final String TAG = "[cta href=\"https://example.com\" label=\"Go\"]";

    private EntryRenderer renderer;
    private WeblogEntry entry;
    private Boolean savedXssEnabled;

    @BeforeEach
    void setUp() {
        savedXssEnabled = HTMLSanitizer.xssEnabled;
        Weblog weblog = new Weblog();
        weblog.setHandle("blog");
        weblog.setLocale("en_US");
        entry = new WeblogEntry();
        entry.setWebsite(weblog);
        entry.setAnchor("code");
        Weblogger weblogger = mock(Weblogger.class);
        MediaFileManager media = mock(MediaFileManager.class);
        renderer = new EntryRenderer(ShortcodeExpander.builtIn(weblogger, media), mock(PluginManager.class));
    }

    @AfterEach
    void tearDown() {
        HTMLSanitizer.xssEnabled = savedXssEnabled;
    }

    private String render(String text) {
        return renderer.render(entry, text);
    }

    @Test
    void aFencedTagIsExpandedAndItsHtmlShowsAsCode() {
        String html = render("```\n" + TAG + "\n```\n");
        assertTrue(html.contains("<pre><code>"), html);
        assertTrue(html.contains("&lt;"), html);
        assertFalse(html.contains(TAG), html);
    }

    @Test
    void anIndentedTagIsExpandedAndShowsAsCode() {
        String html = render("Code:\n\n    " + TAG + "\n");
        assertTrue(html.contains("<pre><code>"), html);
        assertTrue(html.contains("&lt;"), html);
        assertFalse(html.contains(TAG), html);
    }

    @Test
    void aTagInACodeSpanIsExpandedInsideTheSpan() {
        String html = render("Use `" + TAG + "` here.\n");
        assertTrue(html.matches("(?s).*<code>[^<]*&lt;.*</code>.*"), html);
        assertFalse(html.contains(TAG), html);
    }
}
