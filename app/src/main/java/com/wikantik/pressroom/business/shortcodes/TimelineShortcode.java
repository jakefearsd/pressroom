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

/** The {@code [timeline]} block shortcode. Stub: renders nothing yet, so the text stays as written. */
public class TimelineShortcode implements ShortcodeHandler {

    @Override
    public String getName() {
        return "timeline";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("timeline", "shortcode.timeline.label",
                "[timeline]\n[event when=\"2020 to 2024\" title=\"Role\" place=\"Company\"]What you did.[/event]\n[/timeline]").withSchema();
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return null;
    }
}
