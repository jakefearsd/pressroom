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

import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.business.MarkdownRenderer;
import com.wikantik.pressroom.util.HTMLSanitizer;

/**
 * The markup helpers every block shortcode builds its HTML through, so the
 * six handlers share one escaping rule, one Markdown rule and one way of
 * surviving the outer Markdown pass.
 *
 * <p>The entry pipeline is expand, then Markdown, then the sanitizer, and
 * commonmark ends an HTML block at its first blank line and parses no
 * Markdown inside one. So a block renders its own body with
 * {@link #body(String)} (exactly what the same text renders to outside a
 * block) and hands its markup to {@link #finish(String)}, which makes it one
 * HTML block the outer pass leaves alone. A nested block was expanded
 * before its container rendered, so it passes through the container's
 * Markdown pass verbatim the same way.
 *
 * <p>Handlers build HTML only through {@link #tag}, {@link #link},
 * {@link #esc}, {@link #body}, {@link BlockIcons#span},
 * {@link ImageMarkup#picture} and, for the players, {@link AvMarkup#figure};
 * no handler concatenates a start tag of its own.
 */
final class BlockMarkup {

    /**
     * The elements {@link #tag} writes: the sanitizer's block allow-list
     * minus the ones that need an attribute besides {@code class}
     * ({@code a}: {@link #link}; {@code img}, {@code picture},
     * {@code source}: {@link ImageMarkup}; {@code video}, {@code audio},
     * {@code source}, {@code track}: {@link AvMarkup}).
     */
    private static final Set<String> ELEMENTS =
            Set.of("div", "span", "p", "h2", "h3", "ul", "ol", "li", "figure", "figcaption",
                    "dl", "dt", "dd");

    /** A line holding nothing but spaces and tabs: commonmark's blank line. */
    private static final Pattern BLANK_LINE = Pattern.compile("(?m)^([ \\t]*)$");

    /** One class name a block may emit. */
    private static final Pattern CLASS_TOKEN = Pattern.compile("[a-z0-9-]+");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private BlockMarkup() {
    }

    /** An author-typed value as element text or an attribute value; null is {@code ""}. */
    static String esc(String value) {
        return value == null ? "" : HTMLSanitizer.htmlEncodeApexesAndTags(value);
    }

    /**
     * A block body rendered as Markdown, exactly as the same text renders
     * outside a block: leading blank lines and trailing whitespace dropped
     * (the first line's indent is kept, it can make a code block), the result
     * trimmed. Null or blank is {@code ""}.
     */
    static String body(String body) {
        if (StringUtils.isBlank(body)) {
            return "";
        }
        // the line the first visible character is on starts after the last
        // line break before it; a body that is not blank has such a character
        int first = StringUtils.indexOfAnyBut(body, " \t\r\n");
        int start = Math.max(body.lastIndexOf('\n', first), body.lastIndexOf('\r', first)) + 1;
        return MarkdownRenderer.render(body.substring(start).stripTrailing()).strip();
    }

    /**
     * {@link #body} for a place that holds phrasing content (a {@code <dd>}):
     * the rendered body with its wrapping {@code <p>}..{@code </p>} removed
     * when the result is exactly one paragraph; anything else (two
     * paragraphs, a list, a code block, nothing) as {@link #body} returns it.
     */
    static String inlineBody(String body) {
        String html = body(body);
        String single = onlyParagraph(html);
        return single == null ? html : single;
    }

    /**
     * Text for a place that holds one line of phrasing content (a {@code <dt>}):
     * the one paragraph Markdown renders, unwrapped. When Markdown renders anything
     * else (a list, a heading, a quote, two paragraphs) the text as the author
     * wrote it, stripped and escaped, so "1. How do I get there?" stays a
     * question rather than becoming a list. Blank is {@code ""}.
     */
    static String inline(String text) {
        if (StringUtils.isBlank(text)) {
            return "";
        }
        String single = onlyParagraph(body(text));
        return single == null ? esc(text.strip()) : single;
    }

    /** The inside of {@code html} when it is exactly one {@code <p>}..{@code </p>}, else null. */
    private static String onlyParagraph(String html) {
        if (html.startsWith("<p>") && html.endsWith("</p>")
                && html.indexOf("<p>", 1) < 0 && html.indexOf("</p>") == html.length() - 4) {
            return html.substring(3, html.length() - 4);
        }
        return null;
    }

    /**
     * {@code <name class="cssClass">innerHtml</name>}; no class attribute
     * when {@code cssClass} has no valid token (see {@link #choice} for
     * author-derived suffixes, and classAttribute for the token rule). {@code innerHtml} is markup and is not
     * escaped: it is built from this class's own helpers.
     *
     * <p>The one reviewed place a block writes an element: the name is one
     * of a fixed allow-list and the class is escaped; the inner HTML comes
     * from this class's own helpers (escaped author values, Markdown, media
     * markup), and the expanded entry then passes through HTMLSanitizer, the
     * one content boundary, whenever weblogAdminsUntrusted is on.
     *
     * @throws IllegalArgumentException for an element outside {@link #ELEMENTS},
     *         a programming error a handler's constant tag names never make
     */
    static String tag(String name, String cssClass, String innerHtml) {
        if (!ELEMENTS.contains(name)) {
            throw new IllegalArgumentException("Not a block element: " + name);
        }
        return "<" + name + classAttribute(cssClass) + ">" + StringUtils.defaultString(innerHtml) + "</" + name + ">";
    }

    /**
     * {@code <a class="cssClass" href="href">innerHtml</a>}. The href is
     * escaped here but not judged: callers pass one {@link BlockLinks#resolve}
     * or a media permalink produced.
     */
    static String link(String cssClass, String href, String innerHtml) {
        return "<a" + classAttribute(cssClass) + " href=\"" + esc(href) + "\">" + StringUtils.defaultString(innerHtml)
                + "</a>";
    }

    /**
     * The handler's result: its markup as its own HTML block, wherever the
     * author put the tag. Wrapped in blank lines; every blank line inside
     * (only fenced code can have one) becomes a line holding an empty
     * comment, which keeps commonmark inside the block, reads blank inside a
     * {@code <pre>} and is dropped by the sanitizer. CR and CRLF line endings
     * are normalised first, so a Windows paste cannot hide a blank line.
     * Null or blank markup is {@code ""}: nothing to render.
     */
    static String finish(String html) {
        String normalised = StringUtils.defaultString(html).replace("\r\n", "\n").replace('\r', '\n').strip();
        if (normalised.isEmpty()) {
            return "";
        }
        return "\n\n" + BLANK_LINE.matcher(normalised).replaceAll("$1<!---->") + "\n\n";
    }

    /**
     * An author-typed choice (a side, a tone, a column count) as one of the
     * listed tokens: the value trimmed and lower-cased when {@code allowed}
     * holds it, else {@code fallback} (which may be null: "no class").
     * Every class suffix derived from an author's value goes through this,
     * so no author text ever becomes a class name.
     */
    static String choice(String value, Set<String> allowed, String fallback) {
        String token = value == null ? null : value.strip().toLowerCase(Locale.ROOT);
        return token != null && allowed.contains(token) ? token : fallback;
    }

    /**
     * {@code class="..."} of the valid tokens of {@code cssClass}, or
     * nothing when it has none. A token is lower-case letters, digits and
     * hyphens; any other token (markup, quotes, upper case) is dropped rather
     * than escaped into the page.
     */
    private static String classAttribute(String cssClass) {
        if (cssClass == null) {
            return "";
        }
        StringJoiner tokens = new StringJoiner(" ");
        for (String token : WHITESPACE.split(cssClass.strip())) {
            if (CLASS_TOKEN.matcher(token).matches()) {
                tokens.add(token);
            }
        }
        return tokens.length() == 0 ? "" : " class=\"" + tokens + "\"";
    }
}
