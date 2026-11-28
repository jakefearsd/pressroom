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
 * The {@code [hero]} block: an introduction with an optional picture and an
 * optional action button. {@code side} puts the picture right, left or behind
 * the text; {@code image} is a public image of this weblog's media; the
 * button needs {@code action} text and a target, {@code href} (a page slug, an
 * http(s) URL or a mailto address, {@link BlockLinks}) or else {@code file}
 * (any public media id, linked by its permalink). A missing or unresolvable
 * optional input drops only that part; a blank body leaves the text as written.
 */
public class HeroShortcode implements ShortcodeHandler {

    private static final Set<String> SIDES = Set.of("right", "left", "behind");
    private static final String SIZES_BESIDE = "(min-width: 48rem) 50vw, 100vw";
    private static final String SIZES_BEHIND = "100vw";

    private final Weblogger weblogger;

    /** @param weblogger the tier the handler reads media and pages through; never dereferenced at construction */
    public HeroShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public String getName() {
        return "hero";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("hero", "shortcode.hero.label",
                "[hero side=\"right\"]\nA short, friendly introduction.\n[/hero]").withSchema();
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        if (StringUtils.isBlank(body)) {
            return null;
        }
        Weblog weblog = content == null ? null : content.getWeblog();
        String side = BlockMarkup.choice(attributes.get("side"), SIDES, "right");
        String sizes = "behind".equals(side) ? SIZES_BEHIND : SIZES_BESIDE;

        MediaFileWrapper image = PublicMedia.resolve(weblogger, weblog, attributes.get("image"), true, reads);
        // Behind the text the picture is decoration (alt=""); beside it, it keeps the alt chain. The hero
        // tops the page, so its picture loads at once.
        String alt = "behind".equals(side) ? "" : null;
        String media = image == null ? ""
                : BlockMarkup.tag("div", "pb-hero-media", ImageMarkup.picture(image, sizes, alt, false));
        String inner = BlockMarkup.body(body) + action(attributes, weblog, reads);
        String text = BlockMarkup.tag("div", "pb-hero-body", inner);
        return BlockMarkup.finish(BlockMarkup.tag("div", "pb-hero pb-hero-" + side, text + media));
    }

    /** The button row, or "" when there is no action text or no target resolves. */
    private String action(Map<String, String> attributes, Weblog weblog, ShortcodeReads reads) {
        String label = StringUtils.trimToNull(attributes.get("action"));
        if (label == null) {
            return "";
        }
        String url = BlockLinks.resolve(weblogger, weblog, attributes.get("href"), reads);
        if (url == null) {
            MediaFileWrapper file = PublicMedia.resolve(weblogger, weblog, attributes.get("file"), false, reads);
            url = file == null ? null : file.getPermalink();
        }
        return url == null ? ""
                : BlockMarkup.tag("div", "pb-hero-actions", BlockMarkup.link("pb-button", url, BlockMarkup.esc(label)));
    }
}
