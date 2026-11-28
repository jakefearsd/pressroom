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
import com.wikantik.pressroom.business.Weblogger;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.wrapper.MediaFileWrapper;

/**
 * The {@code [cards]} block: {@code [card title=.. image=.. href=..]} children laid out as a list, a
 * grid or large stacked cards. A {@code href} that is not a web, mail or published-page address drops
 * the link only; an image that does not resolve drops the picture only.
 */
public class CardsShortcode extends ChildListShortcode {

    private static final Set<String> STYLES = Set.of("list", "grid", "large");
    private static final Map<String, String> SIZES = Map.of(
            "large", "100vw",
            "grid", "(min-width: 48rem) 33vw, 100vw",
            "list", "(min-width: 48rem) 20vw, 40vw");

    private final Weblogger weblogger;

    /**
     * @param weblogger the tier whose media manager resolves a card's image and whose page manager
     *                  resolves its link; never dereferenced at construction
     */
    public CardsShortcode(Weblogger weblogger) {
        super("cards", "card");
        this.weblogger = weblogger;
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("cards", "shortcode.cards.label",
                "[cards style=\"list\"]\n[card title=\"First\" href=\"/about\"]Describe it.[/card]\n[card title=\"Second\"]Describe it.[/card]\n[/cards]").withSchema();
    }

    private static String style(Map<String, String> attributes) {
        return BlockMarkup.choice(attributes.get("style"), STYLES, "list");
    }

    @Override
    String wrapperClass(Map<String, String> attributes) {
        return "pb-cards-" + style(attributes);
    }

    @Override
    String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                       ShortcodeContext content, ShortcodeReads reads) {
        String title = child.attributes().get("title");
        if (StringUtils.isBlank(title)) {
            return null;
        }
        Weblog weblog = content == null ? null : content.getWeblog();
        String url = BlockLinks.resolve(weblogger, weblog, child.attributes().get("href"), reads);
        String heading = BlockMarkup.esc(title);
        MediaFileWrapper media = PublicMedia.resolve(weblogger, weblog, child.attributes().get("image"), true, reads);
        String picture = media == null ? "" : ImageMarkup.picture(media, SIZES.get(style(parentAttributes)), null);
        String body = BlockMarkup.body(child.body());
        // One link per card, on the title; its stretched hit area (the block styles) covers the picture.
        return BlockMarkup.tag("div", "pb-card",
                (media == null ? "" : BlockMarkup.tag("div", "pb-card-media", picture))
                + BlockMarkup.tag("div", "pb-card-body",
                        BlockMarkup.tag("h3", "pb-card-title",
                                url == null ? heading : BlockMarkup.link(null, url, heading)) + body));
    }
}
