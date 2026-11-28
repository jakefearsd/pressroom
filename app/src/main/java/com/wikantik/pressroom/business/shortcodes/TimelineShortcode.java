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

import org.apache.commons.lang3.StringUtils;

/**
 * The {@code [timeline]} block: an ordered list of {@code [event when=.. title=.. place=..]} children.
 * A missing {@code when} or {@code place} drops only that line.
 */
public class TimelineShortcode extends ChildListShortcode {

    /** Registered by {@link BlockShortcodes}; reads nothing, so it needs no tier. */
    public TimelineShortcode() {
        super("timeline", "event");
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("timeline", "shortcode.timeline.label",
                "[timeline]\n[event when=\"2020 to 2024\" title=\"Role\" place=\"Company\"]What you did.[/event]\n[/timeline]").withSchema();
    }

    @Override
    String wrapperTag() {
        return "ol";
    }

    @Override
    String wrapperClass(Map<String, String> attributes) {
        return "pb-timeline";
    }

    @Override
    String renderChild(BlockChildren.Child child, Map<String, String> parentAttributes,
                       ShortcodeContext content, ShortcodeReads reads) {
        String title = child.attributes().get("title");
        if (StringUtils.isBlank(title)) {
            return null;
        }
        String when = child.attributes().get("when");
        String place = child.attributes().get("place");
        return BlockMarkup.tag("li", "pb-event",
                (StringUtils.isBlank(when) ? "" : BlockMarkup.tag("div", "pb-event-when", BlockMarkup.esc(when)))
                + BlockMarkup.tag("div", "pb-event-body",
                        BlockMarkup.tag("h3", "pb-event-title", BlockMarkup.esc(title))
                        + (StringUtils.isBlank(place) ? "" : BlockMarkup.tag("p", "pb-event-place", BlockMarkup.esc(place)))
                        + BlockMarkup.body(child.body())));
    }
}
