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

import com.wikantik.pressroom.business.Weblogger;

/**
 * The {@code [audio id= title=]} player: the browser's own audio player for one
 * uploaded audio file of the weblog (MP3, M4A, OGG by its stored type), a
 * download link as its fallback and the body as its caption. Built by
 * {@link AvMarkup} like {@code [video id=]}, without a poster or tracks. A
 * blank {@code id} leaves the text as written; an id that is unknown, private,
 * another weblog's or not audio renders nothing.
 */
public class AudioShortcode implements ShortcodeHandler {

    private final Weblogger weblogger;

    /** @param weblogger the tier the handler reads media through; never dereferenced at construction */
    public AudioShortcode(Weblogger weblogger) {
        this.weblogger = weblogger;
    }

    @Override
    public String getName() {
        return "audio";
    }

    @Override
    public ShortcodeCard getCard() {
        return ShortcodeCard.snippet("audio", "shortcode.audio.label", "[audio id=\"media-id\"]").withSchema();
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content) {
        return render(attributes, body, content, ShortcodeReads.IGNORED);
    }

    @Override
    public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                         ShortcodeReads reads) {
        return AvMarkup.render(weblogger, false, attributes, body, content, reads);
    }
}
