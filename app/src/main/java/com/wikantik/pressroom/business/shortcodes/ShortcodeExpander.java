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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.business.SourceMarks;
import com.wikantik.pressroom.business.Weblogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Expands {@code [name attr="value"]body[/name]} shortcodes in entry text
 * into HTML, using a registry of {@link ShortcodeHandler}s.
 *
 * <p>Syntax rules:
 * <ul>
 *   <li>{@code [name attr="v"]body[/name]} -- body form; the body is
 *       expanded recursively first, so shortcodes may nest. Same-name tags
 *       pair inside-out like HTML elements; when opens and closers do not
 *       balance, the outermost tag takes the last closer and the leftover
 *       inner opens fall back to self-closing (a closer that had a matching
 *       open never leaks into the output as raw text).</li>
 *   <li>The closer scan sees TAGS, not substrings: a {@code [/name]}
 *       look-alike inside any well-formed tag's quoted attribute value
 *       ({@code [b caption="[/a]"]}) is part of that value, never a closer.
 *       A bare {@code [/name]} in plain body text IS a closer -- the parser
 *       cannot read minds -- but a tag's body extends to the LAST closer in
 *       the run before the next same-name open, so prose that mentions
 *       {@code [/name]} between the intended end and the real closer stays
 *       inside the body as literal text instead of truncating it and leaking
 *       the real closer. For precision, escape it (next bullet).</li>
 *   <li>{@code [name attr="v"]} or {@code [name attr="v" /]} -- self-closing
 *       (no matching {@code [/name]} means self-closing too).</li>
 *   <li>Attribute values may be double-quoted, single-quoted, or bare
 *       (no whitespace); a quoted value may contain {@code ]} and {@code [}.
 *       Names are matched case-insensitively. Quote anything URL-shaped or
 *       bracket-containing -- a bare value can contain neither.</li>
 *   <li>{@code [[name ...]]} escapes a REGISTERED shortcode's open tag and
 *       {@code [[/name]]} its closer: they render as the literal text
 *       {@code [name ...]} / {@code [/name]} and play no structural role --
 *       the way to mention shortcode syntax in prose.</li>
 *   <li>Anything that is not a registered shortcode -- unknown names,
 *       unmatched brackets, malformed tags -- passes through completely
 *       unchanged. That keeps this expander forward-compatible: text written
 *       today with a Wave 2/3 shortcode renders as-is until the handler
 *       ships.</li>
 * </ul>
 *
 * <p>Expansion runs UNCONDITIONALLY in the entry render pipeline
 * ({@code EntryRenderer}), before
 * {@code HTMLSanitizer.conditionallySanitize} -- shortcodes are not
 * opt-in-per-entry the way named {@code WeblogEntryPlugin}s are (deliberate
 * contract change; see docs/dev/content-features.md, "Shortcodes").
 *
 * <p>Caching: expansion is deterministic for a given entry text and media
 * metadata, so it is safe inside the whole-page render caches
 * (WeblogPageCache and friends) -- those are already invalidated via the
 * weblog's lastModified whenever content or media change.
 */
public final class ShortcodeExpander {

    private static final Logger log = LoggerFactory.getLogger(ShortcodeExpander.class);

    /**
     * How deep body expansion may recurse. Nesting beyond this leaves the
     * inner shortcodes unexpanded rather than risking a runaway.
     */
    private static final int MAX_NESTING_DEPTH = 10;

    private final Map<String, ShortcodeHandler> handlers;

    public ShortcodeExpander(List<ShortcodeHandler> handlerList) {
        Map<String, ShortcodeHandler> byName = new LinkedHashMap<>();
        for (ShortcodeHandler handler : handlerList) {
            byName.put(handler.getName().toLowerCase(Locale.ROOT), handler);
        }
        this.handlers = Collections.unmodifiableMap(byName);
    }

    /**
     * The built-in registry: every shipped shortcode, in the order the
     * editor's insert menu lists them. ([pin], [q], and [a] are deliberately
     * NOT registered: they are child tags that MapPins/FaqBlocks parse out of
     * the [map]/[faq] bodies.)
     *
     * <p>This used to be a static {@code DEFAULT} instance; the handlers that
     * resolve media ([image], [gallery], [map auto=..]) reached the business
     * tier through the static service locator. They now take what they use,
     * so the registry is built once by {@code WebloggerBeanConfig} with the
     * tier's own collaborators and reached through
     * {@link com.wikantik.pressroom.business.EntryRenderer}; tests build
     * one over mocks.
     *
     * @param weblogger  the facade the media-rendering handlers wrap files
     *                   with (url strategy + media manager); may be a lazy
     *                   proxy -- it is not dereferenced here
     * @param mediaFiles the media manager [map auto=..] resolves directories
     *                   through
     */
    public static ShortcodeExpander builtIn(Weblogger weblogger, MediaFileManager mediaFiles) {
        List<ShortcodeHandler> all = new ArrayList<>(List.of(new ImageShortcode(weblogger),
                new GalleryShortcode(weblogger), new MapShortcode(mediaFiles),
                new CtaShortcode(), new FaqShortcode(), new VideoShortcode(weblogger),
                new AudioShortcode(weblogger), new ContactShortcode(), new SubscribeShortcode()));
        all.addAll(BlockShortcodes.all(weblogger));
        return new ShortcodeExpander(all);
    }

    /**
     * What the entry editor should offer for the registered shortcodes, in
     * registration order. The editor's insert menu is built from this, so the
     * shortcodes an author can insert are by construction the ones that
     * actually render.
     */
    public List<ShortcodeCard> cards() {
        return handlers.values().stream().map(ShortcodeHandler::getCard).toList();
    }

    /**
     * Expands every registered shortcode in {@code text}. Null-safe; returns
     * {@code text} itself when there is nothing to do. A handler that throws
     * or returns null leaves its shortcode in the output exactly as written.
     */
    public String expand(ShortcodeContext content, String text) {
        return expand(content, text, ShortcodeReads.IGNORED, null);
    }

    /**
     * {@link #expand(ShortcodeContext, String)}, telling {@code reads} the
     * owner of everything a handler looked up beyond the content's weblog.
     */
    public String expand(ShortcodeContext content, String text, ShortcodeReads reads) {
        return expand(content, text, reads, null);
    }

    /**
     * {@link #expand(ShortcodeContext, String, ShortcodeReads)}, and with a
     * {@code map}, for a preview's source marks: the first element of every
     * tag's output, a nested tag's too, gets the class
     * {@code pr-src-<offset of its opening bracket>} ({@link SourceMarks})
     * unless the tag sits in code, and each top-level replacement (an escape
     * included) is added to {@code map}, so that an offset of the expanded
     * text can be turned back into one of {@code text}. A null map expands
     * exactly as the other forms do.
     */
    public String expand(ShortcodeContext content, String text, ShortcodeReads reads, SourceMap map) {
        return expand(content, text, reads, 0, Marking.of(map));
    }

    /**
     * Where the text being expanded sits in the text as written, for source
     * marks: {@code base} is its offset there, and only the top level (the
     * text as written itself) records its replacements. {@link #NONE} when
     * nothing is marked.
     */
    private record Marking(SourceMap map, int base, boolean top) {

        static final Marking NONE = new Marking(null, 0, false);

        static Marking of(SourceMap map) {
            return map == null ? NONE : new Marking(map, 0, true);
        }

        /** The marking of a body that starts at {@code offset} of this text. */
        Marking inner(int offset) {
            return map == null ? NONE : new Marking(map, base + offset, false);
        }

        /** A tag's output, marked with where the tag starts, unless nothing is marked or it is code. */
        String mark(String html, int tagStart) {
            int source = base + tagStart;
            return map == null || !map.marks(source) ? html : SourceMarks.onFirstElement(html, source);
        }

        /** Records that {@code [from, to)} of this text became {@code [outFrom, outTo)}, at the top level. */
        void replaced(int from, int to, int outFrom, int outTo) {
            if (top) {
                map.add(from, to, outFrom, outTo);
            }
        }
    }

    /**
     * Visits every registered shortcode in {@code text} -- the same tags, in
     * the same grammar (nesting, quoted attributes, the {@code [[name]]}
     * escape) as {@link #expand} -- without rewriting anything. A nested tag
     * is visited before the tag that contains it, and its enclosing tag's
     * body is as it was written. Readers of raw entry text (the JSON-LD
     * head) use this instead of a regex of their own, so they cannot drift
     * from the page.
     */
    public void walk(ShortcodeContext content, String text, ShortcodeVisitor visitor) {
        List<ShortcodeHandler> visiting = handlers.values().stream()
                .<ShortcodeHandler>map(handler -> new Visiting(handler, visitor)).toList();
        new ShortcodeExpander(visiting).expand(content, text);
    }

    /** A registered name that reports to a visitor and renders nothing (null: left as written). */
    private record Visiting(ShortcodeHandler handler, ShortcodeVisitor visitor) implements ShortcodeHandler {
        @Override
        public String getName() {
            return handler.getName();
        }

        @Override
        public ShortcodeCard getCard() {
            return handler.getCard();
        }

        @Override
        public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
            visitor.visit(getName().toLowerCase(Locale.ROOT), attributes, body);
            return null;
        }
    }

    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-cases a shortcode name to look up one of Pressroom's registered handlers, "
                    + "whose names are ASCII; it chooses only which built-in renders the author's content, "
                    + "and EntryRenderer's sanitizing step still follows.")
    private String expand(ShortcodeContext content, String text, ShortcodeReads reads, int depth,
            Marking marking) {
        if (text == null || handlers.isEmpty() || depth > MAX_NESTING_DEPTH
                || text.indexOf('[') < 0) {
            return text;
        }

        Matcher matcher = ShortcodeSyntax.OPEN_TAG.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        Map<String, Integer> unclosedFrom = new HashMap<>();
        // No tag reaches past the last close bracket, so the pattern is never offered the text past
        // it: at each open bracket with no close bracket after it, the pattern read to the end of the
        // text and failed, which made n such brackets cost n scans of the text.
        int tagEnd = text.lastIndexOf(']') + 1;
        int last = 0;
        boolean expandedAnything = false;

        while (last < tagEnd && matcher.region(last, tagEnd).find()) {
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            ShortcodeHandler handler = handlers.get(name);
            expandedAnything |= appendPlainText(out, text, last, matcher.start(), marking);
            if (handler == null) {
                // Unknown shortcode: pass through unchanged (forward-compat).
                out.append(text, matcher.start(), matcher.end());
                last = matcher.end();
                continue;
            }

            boolean doubledBracket = !matcher.group(1).isEmpty();
            if (doubledBracket && closesDoubled(text, matcher.end())) {
                // [[name ...]] is the escape form: emit the literal [name ...]
                int outFrom = out.length();
                out.append(text, matcher.start() + 1, matcher.end());
                marking.replaced(matcher.start(), matcher.end() + 1, outFrom, out.length());
                last = matcher.end() + 1;
                expandedAnything = true;
                continue;
            }
            if (doubledBracket) {
                // "[[name]" with no closing pair: the first bracket is just text.
                out.append('[');
            }
            int tagStart = matcher.start() + (doubledBracket ? 1 : 0);
            Rendered rendered = render(content, text, reads, depth, matcher, name, handler, marking, unclosedFrom);
            if (rendered.replacement() != null) {
                int outFrom = out.length();
                out.append(marking.mark(rendered.replacement(), tagStart));
                marking.replaced(tagStart, rendered.consumedEnd(), outFrom, out.length());
                expandedAnything = true;
            } else {
                out.append(text, tagStart, rendered.consumedEnd());
            }
            last = rendered.consumedEnd();
        }

        expandedAnything |= appendPlainText(out, text, last, text.length(), marking);
        if (!expandedAnything) {
            return text;
        }
        return out.toString();
    }

    /** What one registered tag rendered to (null: leave it as written) and where it ended. */
    private record Rendered(String replacement, int consumedEnd) {
    }

    /** Whether the text at {@code at} is the {@code ]} that closes a doubled-bracket form. */
    private static boolean closesDoubled(String text, int at) {
        return at < text.length() && text.charAt(at) == ']';
    }

    /**
     * Renders the registered tag {@code matcher} found: its attributes, and
     * the body up to the MATCHING {@code [/name]} (nested same-name opens
     * are balanced, and the body is expanded first) unless it is written
     * self-closing or has no closer. A handler that fails leaves the tag as
     * the author wrote it.
     */
    private Rendered render(ShortcodeContext content, String text, ShortcodeReads reads, int depth,
            Matcher matcher, String name, ShortcodeHandler handler, Marking marking,
            Map<String, Integer> unclosedFrom) {
        boolean selfClosing = ShortcodeSyntax.isSelfClosing(matcher.group(3), matcher.group(4));
        String attributeText = matcher.group(3);
        if (selfClosing) {
            // strip the explicit self-close slash so it never reads as
            // part of a bare attribute value
            String stripped = attributeText.stripTrailing();
            if (stripped.endsWith("/")) {
                attributeText = stripped.substring(0, stripped.length() - 1);
            }
        }

        String body = null;
        int consumedEnd = matcher.end();
        int closerAt = selfClosing ? -1 : closerOf(text, name, matcher.end(), unclosedFrom);
        if (closerAt >= 0) {
            body = expand(content, text.substring(matcher.end(), closerAt), reads, depth + 1,
                    marking.inner(matcher.end()));
            consumedEnd = closerAt + name.length() + 3; // "[/" + name + "]"
        }

        try {
            return new Rendered(handler.render(ShortcodeSyntax.parseAttributes(attributeText), body, content, reads),
                    consumedEnd);
        } catch (Exception e) {
            log.warn("Shortcode [{}] handler failed; leaving the "
                    + "shortcode text as the author wrote it", name, e);
            // a degraded render, not the render: never kept
            reads.readFrom(null);
            return new Rendered(null, consumedEnd);
        }
    }

    /**
     * {@link #findMatchingCloser}, remembering where a name was found to have
     * no closer at all. Past such a point none can exist either, so the next
     * open tag of that name answers at once instead of scanning the rest of
     * the text again: without this, a text of n unclosed tags cost n scans of
     * up to n tags each, and an entry of 300,000 {@code [x]} (the entry text
     * limit is a million characters) held a request thread for minutes.
     *
     * @param unclosedFrom per expansion of one text: name to the earliest body
     *                     start from which a scan found no closer
     */
    private static int closerOf(String text, String name, int from, Map<String, Integer> unclosedFrom) {
        Integer none = unclosedFrom.get(name);
        if (none != null && from >= none) {
            return -1;
        }
        int closerAt = findMatchingCloser(text, name, from);
        if (closerAt < 0) {
            unclosedFrom.merge(name, from, Math::min);
        }
        return closerAt;
    }

    /**
     * Appends the plain-text span {@code [from, to)} to {@code out},
     * unescaping {@code [[/name]]} to the literal {@code [/name]} for
     * registered names on the way (the closer counterpart of the
     * {@code [[name ...]]} escape, which the main loop handles because it
     * matches ShortcodeSyntax.OPEN_TAG), each unescape a replacement for
     * {@code marking}. Returns whether anything was unescaped.
     */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Lower-cases a shortcode name to check it against Pressroom's registered ASCII "
                    + "handler names, only to decide whether an escaped closer in the author's text is "
                    + "unescaped.")
    private boolean appendPlainText(StringBuilder out, String text, int from, int to, Marking marking) {
        boolean changed = false;
        int pos = from;
        int idx;
        while ((idx = text.indexOf("[[/", pos)) >= 0 && idx < to) {
            int nameStart = idx + 3;
            int close = text.indexOf(']', nameStart);
            if (close >= 0 && close + 1 < to && text.charAt(close + 1) == ']'
                    && handlers.containsKey(
                            text.substring(nameStart, close).toLowerCase(Locale.ROOT))) {
                out.append(text, pos, idx);
                int outFrom = out.length();
                out.append("[/").append(text, nameStart, close).append(']');
                marking.replaced(idx, close + 2, outFrom, out.length());
                pos = close + 2;
                changed = true;
            } else {
                out.append(text, pos, idx + 1);
                pos = idx + 1;
            }
        }
        out.append(text, pos, to);
        return changed;
    }

    /**
     * Finds the {@code [/name]} that closes an open tag whose body starts at
     * {@code from}. The scan walks TAGS, not raw substrings:
     *
     * <ul>
     *   <li>Any well-formed open tag of ANY name is skipped as one opaque
     *       span, so a closer look-alike inside its quoted attribute value
     *       ({@code [b caption="[/a]"]}) never counts as a closer.</li>
     *   <li>Nested same-name opens are balanced so
     *       {@code [a]..[a]..[/a]..[/a]} pairs inside-out like HTML;
     *       self-closing and escaped ({@code [[name ...]]}) inner opens do
     *       not consume a closer, and escaped closers ({@code [[/name]]})
     *       are not closers at all.</li>
     *   <li>The body extends GREEDILY to the last closer in the run before
     *       the next body-form same-name open (or end of text). A bare
     *       {@code [/name]} in body prose is structurally a closer, so when
     *       one appears before the author's real closer, the greedy rule
     *       keeps the prose mention inside the body as literal text rather
     *       than truncating the body there and leaking the real closer as
     *       raw output. Stopping at the next same-name open keeps sequential
     *       pairs ({@code [a]x[/a] .. [a]y[/a]}) pairing first-with-first.</li>
     *   <li>When opens outnumber closers a strict pairing would leave THIS
     *       tag unclosed even though the author wrote a closer -- fallback:
     *       the tag takes the last closer seen, and the leftover inner opens
     *       (re-scanned when the body is recursively expanded, where their
     *       closers are absent) degrade to self-closing.</li>
     * </ul>
     *
     * Matching is case-insensitive, like tag names everywhere else.
     * Returns -1 only when no closer exists at all.
     */
    @SuppressFBWarnings(
            value = "IMPROPER_UNICODE",
            justification = "Compares shortcode names case-insensitively to pair an author's opening tag "
                    + "with its closer; it decides only how the author's own text nests.")
    static int findMatchingCloser(String text, String name, int from) {
        String closer = "[/" + name + "]";
        CloserScan scan = new CloserScan();
        int pos = from;
        int tagEnd = text.lastIndexOf(']') + 1;

        int idx;
        while ((idx = text.indexOf('[', pos)) >= 0 && idx < tagEnd) {
            if (text.regionMatches(true, idx, closer, 0, closer.length())) {
                pos = scan.closerAt(text, idx, closer.length());
                continue;
            }
            Matcher open = ShortcodeSyntax.OPEN_TAG.matcher(text).region(idx, tagEnd);
            if (!open.lookingAt()) {
                pos = idx + 1;
                continue;
            }
            // A well-formed tag (any name): skip its whole span so its
            // quoted attribute values are opaque to this scan.
            boolean escapedOpen = !open.group(1).isEmpty() && closesDoubled(text, open.end());
            if (!escapedOpen && open.group(2).equalsIgnoreCase(name)
                    && !ShortcodeSyntax.isSelfClosing(open.group(3), open.group(4))) {
                // a same-name open that has a body
                if (scan.depth == 0) {
                    // This tag's run of closers is over; the ones that
                    // follow belong to the new same-name open.
                    return scan.candidate;
                }
                scan.depth++;
            }
            pos = escapedOpen ? open.end() + 1 : open.end();
        }
        return scan.candidate >= 0 ? scan.candidate : scan.lastCloser;
    }

    /** Where findMatchingCloser's scan stands: open depth and the closers seen. */
    private static final class CloserScan {
        private int depth = 1;
        private int candidate = -1;   // best closer so far once the tag is balanced
        private int lastCloser = -1;  // unbalanced-opens fallback

        /** Takes the closer at {@code idx} into account and returns where the scan resumes. */
        int closerAt(String text, int idx, int closerLength) {
            if (idx > 0 && text.charAt(idx - 1) == '[' && closesDoubled(text, idx + closerLength)) {
                // [[/name]]: a literal mention, not structure.
                return idx + closerLength + 1;
            }
            lastCloser = idx;
            if (depth > 0) {
                depth--;
            }
            if (depth == 0) {
                candidate = idx;
            }
            return idx + closerLength;
        }
    }
}
