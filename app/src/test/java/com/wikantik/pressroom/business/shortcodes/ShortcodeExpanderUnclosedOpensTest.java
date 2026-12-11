/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Expansion time on text that is mostly open tags. An open tag with no closer
 * scans the rest of the text for one, and a text of n such tags cost n scans of
 * up to n tags each: 20,000 of them (60 KB, a fifteenth of the entry limit)
 * took about 24 seconds, and 300,000 would hold a request thread for minutes.
 * A name that has no closer after one tag has none after any later one.
 */
class ShortcodeExpanderUnclosedOpensTest {

    private static final ShortcodeHandler X = new ShortcodeHandler() {
        @Override
        public String getName() {
            return "x";
        }

        @Override
        public ShortcodeCard getCard() {
            return ShortcodeCard.snippet("x", "test.label", "[x]");
        }

        @Override
        public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
            return "<" + (body == null ? "-" : body) + ">";
        }
    };

    private final ShortcodeExpander expander = new ShortcodeExpander(List.of(X));

    @Test
    void tagsWithNoCloserStillRenderWithoutABody() {
        assertEquals("<-><-> text <->", expander.expand(null, "[x][x] text [x]"));
        // the one closer goes to the first open (greedy); the open inside its body is bare, as is the one after
        assertEquals("<<->><->", expander.expand(null, "[x][x][/x][x]"));
    }

    @Test
    void thousandsOfUnclosedTagsExpandInTime() {
        String text = "[x]".repeat(20_000);

        String expanded = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> expander.expand(null, text));

        assertEquals("<->".repeat(20_000), expanded);
    }

    @Test
    void thousandsOfOpensAroundASingleCloserExpandInTime() {
        String text = "[x]a".repeat(20_000) + "[/x]";

        String expanded = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> expander.expand(null, text));

        assertEquals("<a" + "<->a".repeat(19_999) + ">", expanded);
    }

    @Test
    void aCloserThatPairsWithAnEarlierOpenIsNotOfferedToLaterOnes() {
        assertEquals("<a><-><->", expander.expand(null, "[x]a[/x][x][x]"));
    }
}
