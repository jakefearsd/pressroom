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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The player figure itself: a poster and a caption track belong to video
 * only, whatever the caller hands in, and are absent when not given.
 */
class AvMarkupFigureTest {

    private static final AvMarkup.Track TRACK = new AvMarkup.Track("/b/mediaresource/c1", "de", "Deutsch");

    @Test
    void anAudioPlayerNeverCarriesAPosterOrATrack() {
        String html = AvMarkup.figure(AvMarkup.Player.AUDIO, "/b/mediaresource/a1", "audio/mpeg", "/b/mediaresource/p1?w=960",
                TRACK, "Song", "", "Download");

        assertTrue(html.contains("<audio "), html);
        assertFalse(html.contains("poster="), html);
        assertFalse(html.contains("<track"), html);
        assertFalse(html.contains("playsinline"), html);
    }

    @Test
    void aVideoPlayerCarriesTheGivenPosterAndTrack() {
        String html = AvMarkup.figure(AvMarkup.Player.VIDEO, "/b/mediaresource/v1", "video/mp4", "/b/mediaresource/p1?w=960",
                TRACK, "Clip", "", "Download");

        assertTrue(html.contains(" poster=\"/b/mediaresource/p1?w=960\""), html);
        assertTrue(html.contains("<track kind=\"captions\" src=\"/b/mediaresource/c1\" srclang=\"de\""
                + " label=\"Deutsch\">"), html);
    }

    @Test
    void aVideoPlayerWithoutAPosterOrTrackHasNeither() {
        String html = AvMarkup.figure(AvMarkup.Player.VIDEO, "/b/mediaresource/v1", "video/mp4", null, null, "Clip", "", "Download");

        assertFalse(html.contains("poster="), html);
        assertFalse(html.contains("<track"), html);
    }
}
