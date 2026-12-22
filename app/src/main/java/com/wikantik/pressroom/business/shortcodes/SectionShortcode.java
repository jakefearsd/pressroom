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

import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

/**
 * The {@code [section]} block: a full-width band holding prose and other
 * blocks. {@code tone} is {@code soft}, {@code strong} or {@code accent};
 * anything else is a plain band. A blank body leaves the text as written.
 *
 * <p>The body arrives already expanded (inner blocks are intact HTML blocks),
 * and {@link BlockMarkup#body} renders the prose around them as Markdown.
 */
public class SectionShortcode implements ShortcodeHandler {

    private static final Set<String> TONES = Set.of("soft", "strong", "accent");

    @Override
    public String getName() {
        return "section";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("section", "shortcode.section.label",
                "[section tone=\"soft\"]\nBlocks and text go here.\n[/section]").withSchema();
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        if (StringUtils.isBlank(body)) {
            return null;
        }
        String tone = BlockMarkup.choice(attributes.get("tone"), TONES, null);
        String inner = BlockMarkup.tag("div", "pb-section-inner", BlockMarkup.body(body));
        return BlockMarkup.finish(BlockMarkup.tag("div", tone == null ? "pb-section" : "pb-section pb-tone-" + tone, inner));
    }
}
