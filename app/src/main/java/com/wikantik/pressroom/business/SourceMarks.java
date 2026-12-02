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

/**
 * The class a preview puts on each top-level block it renders,
 * {@code pr-src-<offset>}, naming where in the submitted text the block came
 * from, so the editor can find the source line of a click and keep the two
 * panes scrolled together. Only the preview asks for it
 * ({@link EntryRenderer#renderMarked}); published HTML never carries one.
 *
 * <p>Marking only adds: a class token at the front of an existing quoted
 * class attribute ({@code class="pr-src-7 pb-timeline"}), or a new attribute
 * straight after the tag name ({@code <div class="pr-src-7">}). Nothing else
 * in the element moves, which is what lets {@link #strip} give back the
 * unmarked HTML byte for byte, after the sanitizer as before it.
 */
public final class SourceMarks {

    /** What every mark's class starts with; the offset follows. */
    public static final String PREFIX = "pr-src-";

    private static final String CLASS = "class";

    private SourceMarks() {
    }

    /**
     * Adds class pr-src-&lt;offset&gt; to the first element of an HTML
     * fragment (into an existing class attribute, else a new one); text with
     * no element is returned unchanged.
     *
     * <p>The first element is the one the fragment starts with, after any
     * whitespace and comments: a fragment that starts with text is not a
     * block. An element whose class attribute is unquoted or has no value is
     * left unmarked, since no mark could be taken out of it again exactly.
     */
    public static String onFirstElement(String html, int sourceOffset) {
        StartTag tag = StartTag.at(html, firstElement(html));
        if (tag == null) {
            return html;
        }
        String mark = PREFIX + sourceOffset;
        if (tag.attributeFrom() < 0) {
            return html.substring(0, tag.nameEnd()) + " class=\"" + mark + '"' + html.substring(tag.nameEnd());
        }
        if (tag.valueFrom() < 0) {
            return html;
        }
        return html.substring(0, tag.valueFrom()) + mark + ' ' + html.substring(tag.valueFrom());
    }

    /**
     * Removes every pr-src-&lt;n&gt; class token and any class attribute left
     * empty: the inverse of what marking adds. A class attribute is taken out
     * only when it holds marks and nothing else, written as marking writes a
     * new one; an author's own {@code class=""} stays.
     */
    public static String strip(String html) {
        if (html == null || !html.contains(PREFIX)) {
            return html;
        }
        StringBuilder out = new StringBuilder(html.length());
        int copied = 0;
        int lt = html.indexOf('<');
        while (lt >= 0) {
            StartTag tag = StartTag.at(html, lt);
            if (tag == null) {
                lt = html.indexOf('<', lt + 1);
                continue;
            }
            if (tag.valueFrom() >= 0) {
                String value = html.substring(tag.valueFrom(), tag.valueTo());
                String kept = withoutMarks(value);
                if (kept == null) {
                    out.append(html, copied, tag.attributeFrom());
                    copied = tag.valueTo() + 1;
                } else if (!kept.equals(value)) {
                    out.append(html, copied, tag.valueFrom()).append(kept);
                    copied = tag.valueTo();
                }
            }
            lt = html.indexOf('<', tag.end());
        }
        return out.append(html, copied, html.length()).toString();
    }

    /** Where the fragment's leading element starts, past whitespace and comments; -1 when it starts otherwise. */
    private static int firstElement(String html) {
        int at = 0;
        while (at < html.length()) {
            if (Character.isWhitespace(html.charAt(at))) {
                at++;
            } else if (html.startsWith("<!--", at)) {
                int close = html.indexOf("-->", at + 4);
                if (close < 0) {
                    return -1;
                }
                at = close + 3;
            } else {
                return html.charAt(at) == '<' ? at : -1;
            }
        }
        return -1;
    }

    /**
     * A class value with its marks taken out (each with the space marking
     * wrote after it), or null when the whole attribute was marking's own:
     * marks only, the last with no space after it.
     */
    private static String withoutMarks(String value) {
        StringBuilder kept = new StringBuilder(value.length());
        boolean marked = false;
        int at = 0;
        while (at < value.length()) {
            int end = markEnd(value, at);
            if (end > at) {
                marked = true;
                at = end < value.length() && value.charAt(end) == ' ' ? end + 1 : end;
            } else {
                kept.append(value.charAt(at));
                at++;
            }
        }
        return marked && kept.isEmpty() && !value.endsWith(" ") ? null : kept.toString();
    }

    /** The end of the whole mark token starting at {@code at}, or {@code at} when none starts there. */
    private static int markEnd(String value, int at) {
        if (at > 0 && !Character.isWhitespace(value.charAt(at - 1)) || !value.startsWith(PREFIX, at)) {
            return at;
        }
        int digits = at + PREFIX.length();
        int end = digits;
        while (end < value.length() && value.charAt(end) >= '0' && value.charAt(end) <= '9') {
            end++;
        }
        boolean whole = end > digits && (end == value.length() || Character.isWhitespace(value.charAt(end)));
        return whole ? end : at;
    }

    /**
     * A start tag: where its name ends, where it ends, and its first class
     * attribute (from the whitespace before the name, -1 when there is none)
     * with its quoted value ({@code valueFrom} -1 when unquoted or absent).
     */
    private record StartTag(int nameEnd, int end, int attributeFrom, int valueFrom, int valueTo) {

        /** The start tag at {@code lt}, or null when there is none or it never closes. */
        static StartTag at(String html, int lt) {
            if (lt < 0 || lt + 1 >= html.length() || !isAsciiLetter(html.charAt(lt + 1))) {
                return null;
            }
            return new Scanner(html, lt + 1).tag();
        }

        private static boolean isAsciiLetter(char c) {
            return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
        }
    }

    /** Reads one start tag, attribute by attribute, quotes respected. */
    private static final class Scanner {

        private final String html;
        private int at;
        private int attributeFrom = -1;
        private int valueFrom = -1;
        private int valueTo = -1;

        Scanner(String html, int nameFrom) {
            this.html = html;
            this.at = nameFrom;
        }

        StartTag tag() {
            while (at < html.length() && !endsName(html.charAt(at))) {
                at++;
            }
            int nameEnd = at;
            while (at < html.length()) {
                int space = at;
                skipSpace();
                if (at >= html.length()) {
                    return null;
                }
                char c = html.charAt(at);
                if (c == '>') {
                    return new StartTag(nameEnd, at + 1, attributeFrom, valueFrom, valueTo);
                }
                if (c == '/') {
                    at++;
                } else if (!attribute(space)) {
                    return null;
                }
            }
            return null;
        }

        /** One attribute, recorded when it is the first class; false when its quoted value never closes. */
        private boolean attribute(int space) {
            int nameFrom = at;
            while (at < html.length() && !endsName(html.charAt(at)) && html.charAt(at) != '=') {
                at++;
            }
            boolean isClass = attributeFrom < 0 && isClass(nameFrom, at);
            if (isClass) {
                attributeFrom = space;
            }
            int nameEnd = at;
            skipSpace();
            if (at >= html.length() || html.charAt(at) != '=') {
                // no value: the space read past belongs to the next attribute
                at = nameEnd;
                return true;
            }
            at++;
            skipSpace();
            if (at < html.length() && (html.charAt(at) == '"' || html.charAt(at) == '\'')) {
                int close = html.indexOf(html.charAt(at), at + 1);
                if (close < 0) {
                    return false;
                }
                if (isClass) {
                    valueFrom = at + 1;
                    valueTo = close;
                }
                at = close + 1;
                return true;
            }
            while (at < html.length() && !Character.isWhitespace(html.charAt(at)) && html.charAt(at) != '>') {
                at++;
            }
            return true;
        }

        private void skipSpace() {
            while (at < html.length() && Character.isWhitespace(html.charAt(at))) {
                at++;
            }
        }

        /** "class", ASCII case ignored, as HTML reads attribute names. */
        private boolean isClass(int from, int to) {
            if (to - from != CLASS.length()) {
                return false;
            }
            for (int i = 0; i < CLASS.length(); i++) {
                if ((html.charAt(from + i) | 0x20) != CLASS.charAt(i)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean endsName(char c) {
            return Character.isWhitespace(c) || c == '>' || c == '/';
        }
    }
}
