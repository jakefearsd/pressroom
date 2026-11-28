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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

/**
 * The child tags of a container block ({@code [feature]} in
 * {@code [features]}, {@code [card]} in {@code [cards]}, {@code [event]} in
 * {@code [timeline]}). Children are deliberately not registered shortcodes,
 * like {@code [pin]} and {@code [q]}: the expander leaves them as written,
 * and the container parses them out of its already-expanded body with the
 * expander's own grammar ({@link ShortcodeSyntax#OPEN_TAG} and
 * {@link ShortcodeExpander#findMatchingCloser}), so quoted values, nesting
 * and the escape behave exactly as they do for a registered tag.
 */
final class BlockChildren {

    /**
     * One child, in source order: its attributes (keys lower-cased, in source
     * order) and its body, or null when it was written self-closing. In the
     * body, the escaped {@code [[card ..]]} and {@code [[/card]]} are
     * unescaped to the literal text, because the expander, which unescapes
     * only registered names, left them for the container.
     */
    record Child(Map<String, String> attributes, String body) {
        Child {
            attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        }
    }

    private BlockChildren() {
    }

    /**
     * The children of a container body: an empty list when the body is null
     * or blank, and an empty {@code Optional} when the body is not a list of
     * {@code childName} children: anything but whitespace between or around
     * them, an escaped or different tag, or a child that never closes.
     */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Compares an author's tag name case-insensitively with the child tag asked for; "
                    + "it decides only which of the author's own tags the container reads.")
    static Optional<List<Child>> parse(String body, String childName) {
        List<Child> children = new ArrayList<>();
        if (body == null) {
            return Optional.of(children);
        }
        int pos = skipWhitespace(body, 0);
        while (pos < body.length()) {
            Matcher open = ShortcodeSyntax.OPEN_TAG.matcher(body).region(pos, body.length());
            if (!open.lookingAt() || !open.group(1).isEmpty() || !open.group(2).equalsIgnoreCase(childName)) {
                return Optional.empty();
            }
            String attributeText = open.group(3);
            if (ShortcodeSyntax.isSelfClosing(attributeText, open.group(4))) {
                String stripped = attributeText.stripTrailing();
                children.add(new Child(ShortcodeSyntax.parseAttributes(
                        stripped.endsWith("/") ? stripped.substring(0, stripped.length() - 1) : stripped), null));
                pos = skipWhitespace(body, open.end());
                continue;
            }
            int closerAt = ShortcodeExpander.findMatchingCloser(body, childName, open.end());
            if (closerAt < 0) {
                return Optional.empty();
            }
            children.add(new Child(ShortcodeSyntax.parseAttributes(attributeText),
                    unescape(body.substring(open.end(), closerAt), childName)));
            pos = skipWhitespace(body, closerAt + childName.length() + 3); // "[/" + name + "]"
        }
        return Optional.of(children);
    }

    /** A child body with the escaped {@code [[name ..]]} and {@code [[/name]]} turned into the literal tags. */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Compares an author's tag name case-insensitively with the child tag asked for; "
                    + "it decides only which of the author's escaped tags in a child body are unescaped.")
    private static String unescape(String body, String childName) {
        if (!body.contains("[[")) {
            return body;
        }
        String closer = "[[/" + childName + "]]";
        StringBuilder out = new StringBuilder(body.length());
        Matcher open = ShortcodeSyntax.OPEN_TAG.matcher(body);
        int pos = 0;
        while (pos < body.length()) {
            int at = body.indexOf("[[", pos);
            if (at < 0) {
                break;
            }
            out.append(body, pos, at);
            if (body.regionMatches(true, at, closer, 0, closer.length())) {
                out.append(body, at + 1, at + closer.length() - 1);
                pos = at + closer.length();
            } else if (open.region(at, body.length()).lookingAt() && open.group(2).equalsIgnoreCase(childName)
                    && open.end() < body.length() && body.charAt(open.end()) == ']') {
                out.append(body, at + 1, open.end());
                pos = open.end() + 1;
            } else {
                out.append('[');
                pos = at + 1;
            }
        }
        out.append(body, pos, body.length());
        return out.toString();
    }

    private static int skipWhitespace(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }
}
