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

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.business.shortcodes.SourceMap;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.alerts.AlertsExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.heading.anchor.HeadingAnchorExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;

/**
 * Turns an entry's markdown into HTML.
 *
 * <p>Every entry is markdown. There is no per-entry format flag and no second
 * format to fall back to: {@link EntryRenderer} calls this
 * unconditionally, and the column that once expressed an alternative was
 * dropped in V009 so the invariant cannot drift back into a convention.
 *
 * <p>Three deliberate choices, each of which a future change could quietly
 * undo:
 *
 * <ul>
 * <li><b>Raw HTML passes through</b> ({@code escapeHtml=false}, commonmark's
 *     default). Authors paste embed snippets and hand-written markup into
 *     posts, and shortcodes have already expanded into HTML by this step, so
 *     escaping here would leave both visible as source text. This is NOT a
 *     security decision: {@code HTMLSanitizer} still runs last on the combined
 *     output, and it -- not commonmark -- is the XSS boundary.</li>
 * <li><b>It runs after shortcode expansion.</b> Markdown first would escape
 *     the quotes in a shortcode's attributes, and the expander would no longer
 *     recognise it. The HTML a shortcode emits comes through here unchanged.
 *     See {@link EntryRenderer}.</li>
 * <li><b>Extensions are fixed, not configurable.</b> Tables, strikethrough and
 *     autolink are what a travel or photography post actually uses, and GitHub
 *     alerts and heading ids are what a technical one does; making the
 *     set per-weblog would mean the same source rendering differently in two
 *     places, which is exactly the drift the shortcode parsers were designed
 *     to avoid.</li>
 * </ul>
 *
 * <p>The parser and renderer are immutable and thread-safe once built
 * (commonmark documents this), so both are shared statics.
 *
 * <p>The editor's preview asks for a second form, {@link #render(String, SourceMap)}:
 * the same HTML with each top-level block marked with where it came from
 * ({@link SourceMarks}). It parses with source spans, which the published
 * path never pays for, and builds a renderer per call, since the marks are
 * that call's own.
 */
public final class MarkdownRenderer {


    /** Package-visible so {@link ExternalImages} parses entry text exactly as it renders. */
    static final List<Extension> EXTENSIONS = List.of(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            AutolinkExtension.create(),
            // > [!NOTE] and its four siblings: a callout the theme styles, so
            // an author never needs inline colors that one theme cannot read.
            AlertsExtension.create(),
            // An id on every heading, so a section can be linked to.
            HeadingAnchorExtension.create());

    private static final Parser PARSER = Parser.builder()
            .extensions(EXTENSIONS)
            .build();

    private static final HtmlRenderer RENDERER = HtmlRenderer.builder()
            .extensions(EXTENSIONS)
            .build();

    /** {@link #PARSER} with each block's place in the input, for the marked form. */
    private static final Parser MARKING_PARSER = Parser.builder()
            .extensions(EXTENSIONS)
            .includeSourceSpans(IncludeSourceSpans.BLOCKS)
            .build();

    /** {@link #PARSER} with every node's place in the input, inline code's included, to find the code. */
    private static final Parser CODE_PARSER = Parser.builder()
            .extensions(EXTENSIONS)
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build();

    private MarkdownRenderer() {
    }


    /**
     * Render markdown to HTML. A null or blank input returns it unchanged
     * rather than an empty document, so callers can pass an entry's summary
     * without a null guard of their own.
     */
    public static String render(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return markdown;
        }
        return RENDERER.render(PARSER.parse(markdown));
    }

    /**
     * {@link #render(String)} with each top-level block marked: a child of the
     * document other than an HTML block (a shortcode's output, which the
     * expander marked itself) gets the class {@code pr-src-<offset>} on its
     * first element, where the offset is {@code map.toSource} of the block's
     * start in {@code markdown}. A null map is {@link #render(String)}.
     */
    public static String render(String markdown, SourceMap map) {
        if (map == null || markdown == null || markdown.isBlank()) {
            return render(markdown);
        }
        Node document = MARKING_PARSER.parse(markdown);
        Map<Node, Integer> offsets = new IdentityHashMap<>();
        for (Node block = document.getFirstChild(); block != null; block = block.getNext()) {
            if (!(block instanceof HtmlBlock) && !block.getSourceSpans().isEmpty()) {
                offsets.put(block, map.toSource(block.getSourceSpans().get(0).getInputIndex()));
            }
        }
        // The first tag a block writes takes its mark (a fence's pre, not its code).
        HtmlRenderer renderer = HtmlRenderer.builder()
                .extensions(EXTENSIONS)
                .attributeProviderFactory(context -> (node, tagName, attributes) -> {
                    Integer offset = offsets.remove(node);
                    if (offset != null) {
                        attributes.merge("class", SourceMarks.PREFIX + offset, (own, mark) -> mark + ' ' + own);
                    }
                })
                .build();
        return renderer.render(document);
    }

    /**
     * A map for marking {@code markdown}'s rendering that knows where its code
     * is: a fenced or indented code block, or a code span. A shortcode there
     * still expands, but its output shows as text, so it gets no mark.
     */
    public static SourceMap sourceMap(String markdown) {
        SourceMap map = new SourceMap();
        CODE_PARSER.parse(markdown).accept(new AbstractVisitor() {
            @Override
            public void visit(FencedCodeBlock code) {
                skip(code);
            }

            @Override
            public void visit(IndentedCodeBlock code) {
                skip(code);
            }

            @Override
            public void visit(Code code) {
                skip(code);
            }

            private void skip(Node code) {
                for (SourceSpan span : code.getSourceSpans()) {
                    map.skip(span.getInputIndex(), span.getInputIndex() + span.getLength());
                }
            }
        });
        return map;
    }
}
