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

import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The built-in {@code [faq]} shortcode: a body of
 * {@code [q]question[/q][a]answer[/a]} pairs rendered as a
 * {@code <dl class="faq">} of {@code <dt>}/{@code <dd>} rows -- dl/dt/dd
 * are sanitizer-allow-listed where {@code <details>}/{@code <summary>} are
 * not.
 *
 * <p>Parsing is delegated to {@link FaqBlocks}, the shared parser the
 * FAQPage JSON-LD emission (Wave 3 T4) also uses, so the FAQ on the page
 * and the structured data in the head cannot drift. Questions and answers
 * are Markdown, rendered through {@link BlockMarkup#inlineBody} (one
 * paragraph loses its {@code <p>}, several keep theirs), and the list is
 * returned through {@link BlockMarkup#finish}, so a blank line inside an
 * answer cannot end the HTML block. Inline HTML in them passes through to
 * the downstream entry-content sanitizer.
 *
 * <p>Returns null -- the expander's "leave the shortcode text exactly as
 * written" failure signal -- when the body is missing or does not match
 * the strict pair grammar, so the author sees their text instead of half
 * an FAQ.
 */
public class FaqShortcode implements ShortcodeHandler {

    private static final Logger log = LoggerFactory.getLogger(FaqShortcode.class);

    @Override
    public String getName() {
        return "faq";
    }

    /**
     * Two pairs, not one: the grammar only makes sense once an author can see
     * that [q]/[a] repeat.
     */
    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("faq", "shortcode.faq.label",
                "[faq]\n[q]How do I get there?[/q]\n[a]Answer.[/a]\n"
                        + "[q]When should I visit?[/q]\n[a]Answer.[/a]\n[/faq]");
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        if (StringUtils.isBlank(body)) {
            log.debug("[faq] shortcode without a body; leaving it as written");
            return null;
        }
        List<FaqBlocks.Qa> pairs = FaqBlocks.parsePairs(body);
        if (pairs.isEmpty()) {
            log.debug("[faq] shortcode body is not well-formed [q]..[/q][a]..[/a]"
                    + " pairs; leaving it as written");
            return null;
        }

        StringJoiner rows = new StringJoiner("\n");
        for (FaqBlocks.Qa pair : pairs) {
            rows.add(BlockMarkup.tag("dt", null, pair.questionHtml()));
            rows.add(BlockMarkup.tag("dd", null, pair.answerHtml()));
        }
        return BlockMarkup.finish(BlockMarkup.tag("dl", "faq", rows.toString()));
    }
}
