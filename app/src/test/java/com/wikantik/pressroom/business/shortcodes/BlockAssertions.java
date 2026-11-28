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
package com.wikantik.pressroom.business.shortcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.wikantik.pressroom.util.HTMLSanitizer;
import org.apache.commons.text.StringEscapeUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Test support for the block shortcodes: a block's markup must pass the
 * entry sanitizer intact, or a theme styles markup that readers never get
 * (the shipped default sanitizes every entry and page).
 */
final class BlockAssertions {

    private static final Pattern TAG = Pattern.compile("<([a-zA-Z][a-zA-Z0-9]*)([^>]*)>");
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*\"|'[^']*'");
    private static final Pattern ATTRIBUTE_NAME = Pattern.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=");

    private BlockAssertions() {
    }

    /**
     * {@code HTMLSanitizer.sanitize(html)} equals {@code html} once both are
     * normalised (attribute quoting, self-closing slashes, entity spelling,
     * whitespace, including the space the sanitizer puts before a srcset comma) and the input's {@code <!---->} lines are removed, and no
     * element or attribute was dropped (the tag-and-attribute inventories of
     * both sides are equal).
     */
    static void assertSurvivesSanitizer(String html) {
        String sanitized = HTMLSanitizer.sanitize(html);
        String input = html.replace("<!---->", "");
        assertEquals(inventory(input), inventory(sanitized), "the sanitizer dropped an element or attribute:\n" + html);
        assertEquals(normalise(input), normalise(sanitized), "the sanitizer changed the markup:\n" + html);
    }

    private static String normalise(String html) {
        String text = html.replaceAll("\\s*/>", ">");
        text = text.replaceAll("=\\s*'([^']*)'", "=\"$1\"");
        text = StringEscapeUtils.unescapeHtml4(text);
        // the sanitizer re-spaces srcset candidates ("480w , ..."): same value
        return text.replaceAll("\\s+", " ").replaceAll(" ,", ",").replaceAll(">\\s+<", "><").strip();
    }

    /** Every start tag as {@code name[attribute names, sorted]}, in document order. */
    private static List<String> inventory(String html) {
        List<String> tags = new ArrayList<>();
        Matcher tag = TAG.matcher(html);
        while (tag.find()) {
            List<String> names = new ArrayList<>();
            Matcher name = ATTRIBUTE_NAME.matcher(QUOTED.matcher(tag.group(2)).replaceAll(""));
            while (name.find()) {
                names.add(name.group(1).toLowerCase(java.util.Locale.ROOT));
            }
            names.sort(null);
            tags.add(tag.group(1).toLowerCase(java.util.Locale.ROOT) + names);
        }
        return tags;
    }
}
