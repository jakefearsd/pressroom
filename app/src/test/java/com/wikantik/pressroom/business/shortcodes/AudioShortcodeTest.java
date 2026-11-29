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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wikantik.pressroom.business.MediaFileManager;
import com.wikantik.pressroom.pojos.WeblogEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** The {@code [audio id= title=]} player for an uploaded audio file. */
class AudioShortcodeTest {

    private ChildBlockFixture fixture;
    private AudioShortcode audio;

    @BeforeEach
    void setUp() throws Exception {
        fixture = new ChildBlockFixture();
        fixture.weblog.setLocale("en");
        fixture.addFile("a-mp3", "Morning_song.mp3", "audio/mpeg", false, false);
        fixture.addFile("a-m4a", "talk.m4a", "audio/x-m4a", false, false);
        fixture.addFile("a-ogg", "birds.ogg", "audio/ogg", false, false);
        fixture.addFile("a-private", "secret.mp3", "audio/mpeg", false, true);
        fixture.addFile("a-foreign", "theirs.mp3", "audio/mpeg", true, false);
        fixture.addFile("v-mp4", "clip.mp4", "video/mp4", false, false);
        fixture.addFile("c-de", "de.vtt", "text/vtt", false, false);
        fixture.addFile("p-1", "poster.jpg", "image/jpeg", false, false);
        audio = new AudioShortcode(fixture.weblogger);
    }

    private String render(Map<String, String> attributes, String body) {
        return audio.render(attributes, body, fixture.context, fixture.reads::add);
    }

    private List<String> reads() {
        return fixture.reads.stream().map(weblog -> weblog == null ? null : weblog.getHandle()).toList();
    }

    @ParameterizedTest
    @CsvSource({"a-mp3,audio/mpeg,Morning song", "a-m4a,audio/mp4,talk", "a-ogg,audio/ogg,birds"})
    void mp3M4aOggRenderAudioControlsPreloadMetadata(String id, String type, String title) {
        assertEquals("\n\n<figure class=\"media media-audio\"><audio class=\"media-player\" controls=\"controls\" "
                + "preload=\"metadata\" title=\"" + title + "\"><source src=\"/blog/mediaresource/" + id + "\" type=\""
                + type + "\"><a class=\"media-fallback\" href=\"/blog/mediaresource/" + id + "\">Download the audio</a>"
                + "</audio></figure>\n\n", render(Map.of("id", id), null));
        assertEquals(List.of("blog"), reads());
    }

    @Test
    void survivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "a-mp3"), null));
        BlockAssertions.assertSurvivesSanitizer(render(Map.of("id", "a-m4a", "title", "A <b>&</b> é"),
                "Recorded **live**"));
    }

    @Test
    void videoIdRendersEmpty() {
        assertEquals("", render(Map.of("id", "v-mp4"), null));
        assertEquals(List.of("blog"), reads());
    }

    @Test
    void imageIdRendersEmpty() {
        assertEquals("", render(Map.of("id", "p-1"), null));
        assertEquals("", render(Map.of("id", "c-de"), null));
    }

    @Test
    void noPosterNoTrackAttributesAreIgnored() {
        Map<String, String> extra = new HashMap<>(Map.of("id", "a-mp3", "poster", "p-1", "captions", "c-de",
                "lang", "de", "label", "Deutsch", "autoplay", "", "loop", "", "muted", ""));
        extra.put("preload", "auto");
        String html = render(extra, null);
        assertEquals(render(Map.of("id", "a-mp3"), null), html);
        for (String absent : List.of("poster", "<track", "playsinline", "autoplay", "loop", "muted", "auto\"")) {
            assertFalse(html.contains(absent), absent + " in " + html);
        }
    }

    @Test
    void bodyIsTheCaption() {
        String html = render(Map.of("id", "a-mp3"), "Recorded **live**");
        assertTrue(html.endsWith("</audio><figcaption class=\"media-caption\"><p>Recorded <strong>live</strong></p>"
                + "</figcaption></figure>\n\n"), html);
    }

    @Test
    void blankIdLeavesTextAsWritten() {
        assertNull(render(Map.of(), null));
        assertNull(render(Map.of("id", " "), null));
        assertEquals("", audio.render(Map.of("id", "a-mp3"), null, new WeblogEntry(), ShortcodeReads.IGNORED));
        ShortcodeExpander expander = ShortcodeExpander.builtIn(fixture.weblogger, mock(MediaFileManager.class));
        assertEquals("[audio] stays", expander.expand(fixture.context, "[audio] stays"));
        assertTrue(expander.expand(fixture.context, "[audio id=\"a-mp3\"]").contains("media-audio"));
    }

    @Test
    void unknownPrivateForeignRenderEmptyAndReport() {
        assertEquals("", render(Map.of("id", "nope"), null));
        assertEquals("", render(Map.of("id", "a-private"), null));
        assertEquals("", render(Map.of("id", "a-foreign"), null));
        assertEquals(List.of("blog", "other"), reads());
    }

    @Test
    void theFallbackLinkIsInTheWeblogLocale() {
        fixture.weblog.setLocale("fr");
        String html = render(Map.of("id", "a-mp3"), null);
        assertTrue(html.contains(">Télécharger le fichier audio</a>"), html);
    }

    @Test
    void theCardOffersAFormWithIdAndCaption() {
        ShortcodeCard card = audio.getCard();
        assertEquals("audio", card.name());
        assertEquals("audio", audio.getName());
        assertEquals("shortcode.audio.label", card.labelKey());
        assertEquals(List.of("id", "body"), card.schema().fields().stream().map(BlockSchema.Field::name).toList());
        assertTrue(card.schema().fields().get(0).required());
        assertEquals(Boolean.FALSE, card.schema().fields().get(0).imagesOnly());
    }
}
