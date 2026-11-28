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
 * The {@code [features]} block: a grid of {@code [feature title=.. icon=.. image=..]} children, each an
 * icon or picture, a heading and a Markdown body. Two to four columns, three by default. An image
 * that does not resolve, or an unknown icon, drops only that part of the feature.
 */
public class FeaturesShortcode extends ChildListShortcode {

    private static final Set<String> COLUMNS = Set.of("2", "3", "4");
    private static final String SIZES = "(min-width: 48rem) 25vw, 100vw";

    private final Weblogger weblogger;

    /**
     * @param weblogger the tier whose media manager resolves a feature's image; never dereferenced at
     *                  construction, so a lazy proxy is fine
     */
    public FeaturesShortcode(Weblogger weblogger) {
        super("features", "feature");
        this.weblogger = weblogger;
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("features", "shortcode.features.label",
                "[features columns=\"3\"]\n[feature icon=\"star\" title=\"First\"]Describe it.[/feature]\n[feature icon=\"heart\" title=\"Second\"]Describe it.[/feature]\n[/features]").withSchema();
    }

    @Override
    String wrapperClass(Map<String, String> attributes) {
        return "pb-features pb-cols-" + BlockMarkup.choice(attributes.get("columns"), COLUMNS, "3");
    }

    @Override
    String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                       ShortcodeContext content, ShortcodeReads reads) {
        String title = child.attributes().get("title");
        if (StringUtils.isBlank(title)) {
            return null;
        }
        Weblog weblog = content == null ? null : content.getWeblog();
        MediaFileWrapper media = PublicMedia.resolve(weblogger, weblog, child.attributes().get("image"), true, reads);
        // An image wins over an icon; an unknown icon renders nothing (BlockIcons.span).
        String visual = media == null
                ? BlockIcons.span(child.attributes().get("icon"))
                : BlockMarkup.tag("div", "pb-feature-media", ImageMarkup.picture(media, SIZES, null));
        String body = BlockMarkup.body(child.body());
        return BlockMarkup.tag("div", "pb-feature", visual
                + BlockMarkup.tag("h3", "pb-feature-title", BlockMarkup.esc(title))
                + (body.isEmpty() ? "" : BlockMarkup.tag("div", "pb-feature-body", body)));
    }
}
