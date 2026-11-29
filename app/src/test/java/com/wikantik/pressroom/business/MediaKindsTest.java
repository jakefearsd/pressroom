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
package com.wikantik.pressroom.business;

import java.util.Map;

import com.wikantik.pressroom.business.MediaKinds.Kind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaKindsTest {

    private static final Map<String, String> EXTENSIONS = Map.ofEntries(
            Map.entry("mp4", "video/mp4"), Map.entry("m4v", "video/mp4"), Map.entry("webm", "video/webm"),
            Map.entry("mp3", "audio/mpeg"), Map.entry("m4a", "audio/mp4"), Map.entry("ogg", "audio/ogg"),
            Map.entry("oga", "audio/ogg"), Map.entry("opus", "audio/ogg"), Map.entry("vtt", "text/vtt"));

    private static Kind expectedKind(String canonical) {
        return canonical.startsWith("video/") ? Kind.VIDEO : canonical.startsWith("audio/") ? Kind.AUDIO
                : Kind.CAPTIONS;
    }

    @Test
    void eachExtensionMapsToItsKindAndCanonicalType() {
        EXTENSIONS.forEach((ext, canonical) -> {
            for (String name : new String[] {"clip." + ext, "CLIP." + ext.toUpperCase(java.util.Locale.ROOT),
                    "a.b." + ext}) {
                assertEquals(expectedKind(canonical), MediaKinds.kindOf(null, name), name);
                assertEquals(canonical, MediaKinds.canonicalType(null, name), name);
                assertEquals(!canonical.startsWith("text/"), MediaKinds.isAv(null, name), name);
            }
        });
    }

    @Test
    void typeBeatsExtension() {
        assertEquals(Kind.AUDIO, MediaKinds.kindOf("audio/mpeg", "x.mp4"));
        assertEquals("audio/mpeg", MediaKinds.canonicalType("audio/mpeg", "x.mp4"));
        assertEquals(Kind.VIDEO, MediaKinds.kindOf("video/webm", "x.mp3"));
        assertEquals(Kind.CAPTIONS, MediaKinds.kindOf("text/vtt", "x.mp4"));
        assertTrue(MediaKinds.isAv("video/mp4", "x.vtt"));
        assertFalse(MediaKinds.isAv("text/vtt", "x.mp4"));
    }

    @Test
    void m4aVariantsCanonicalise() {
        assertEquals("audio/mp4", MediaKinds.canonicalType("audio/x-m4a", "a.bin"));
        assertEquals("audio/mp4", MediaKinds.canonicalType("audio/m4a", "a.bin"));
        assertEquals("audio/mpeg", MediaKinds.canonicalType("audio/mp3", "a.bin"));
        assertEquals("audio/mpeg", MediaKinds.canonicalType("audio/x-mp3", "a.bin"));
        assertEquals("video/mp4", MediaKinds.canonicalType("video/x-m4v", "a.bin"));
        assertEquals(Kind.AUDIO, MediaKinds.kindOf("audio/x-m4a", null));
        assertEquals(Kind.VIDEO, MediaKinds.kindOf("video/x-m4v", null));
    }

    /** What some systems send for Ogg Vorbis and Opus files: aliases of audio/ogg, whatever the name says. */
    @Test
    void vorbisAndOpusTypesAreOggAliases() {
        assertEquals("audio/ogg", MediaKinds.canonicalType("audio/x-vorbis+ogg", "song.ogg"));
        assertEquals("audio/ogg", MediaKinds.canonicalType("audio/opus", "voice.opus"));
        assertEquals("audio/ogg", MediaKinds.canonicalType("Audio/Opus; codecs=opus", null));
        assertEquals(Kind.AUDIO, MediaKinds.kindOf("audio/x-vorbis+ogg", null));
        assertEquals(Kind.AUDIO, MediaKinds.kindOf("audio/opus", "a.bin"));
    }

    @Test
    void parametersAndCaseFolded() {
        assertEquals(Kind.VIDEO, MediaKinds.kindOf("VIDEO/MP4; codecs=avc1", "x.bin"));
        assertEquals("video/mp4", MediaKinds.canonicalType("  Video/MP4 ;codecs=avc1", "x.bin"));
        assertEquals("text/vtt", MediaKinds.canonicalType("TEXT/VTT; charset=utf-8", null));
        assertEquals("audio/ogg", MediaKinds.canonicalType("audio/ogg;codecs=opus", null));
    }

    @Test
    void unknownAndNullAreNone() {
        assertEquals(Kind.NONE, MediaKinds.kindOf(null, null));
        assertEquals(Kind.NONE, MediaKinds.kindOf("", " "));
        assertEquals(Kind.NONE, MediaKinds.kindOf("application/pdf", "x.pdf"));
        assertEquals(Kind.NONE, MediaKinds.kindOf(null, "x.pdf"));
        assertEquals(Kind.NONE, MediaKinds.kindOf(null, "noextension"));
        assertEquals(Kind.NONE, MediaKinds.kindOf(null, "trailingdot."));
        assertEquals(Kind.NONE, MediaKinds.kindOf("video/quicktime", "x.mov"));
        assertEquals(Kind.NONE, MediaKinds.kindOf("application/ogg", "x.pdf"));
        assertNull(MediaKinds.canonicalType(null, null));
        assertNull(MediaKinds.canonicalType("application/pdf", "x.pdf"));
        assertFalse(MediaKinds.isAv(null, null));
    }

    @Test
    void octetStreamFallsBackToExtension() {
        assertEquals(Kind.AUDIO, MediaKinds.kindOf("application/octet-stream", "a.m4a"));
        assertEquals("text/vtt", MediaKinds.canonicalType("application/octet-stream", "a.vtt"));
        assertEquals(Kind.NONE, MediaKinds.kindOf("application/octet-stream", "a.exe"));
        // application/ogg is not mapped: the extension decides.
        assertEquals("audio/ogg", MediaKinds.canonicalType("application/ogg", "a.opus"));
        assertEquals(Kind.NONE, MediaKinds.kindOf("application/ogg", "a.ogv"));
    }

    /**
     * Browsers and operating systems commonly send {@code text/plain} for a {@code .vtt}: there, and only
     * there, the extension decides (captions are served inline as plain text, so nothing becomes active).
     * {@code text/plain} on a video or audio name stays no kind, as any other stated type does.
     */
    @Test
    void textPlainOnAVttIsCaptionsButNeverMedia() {
        assertEquals(Kind.CAPTIONS, MediaKinds.kindOf("text/plain", "de.vtt"));
        assertEquals("text/vtt", MediaKinds.canonicalType("text/plain", "de.vtt"));
        assertEquals("text/vtt", MediaKinds.canonicalType("TEXT/Plain; charset=utf-8", "DE.VTT"));
        for (String name : new String[] {"clip.mp4", "clip.m4v", "clip.webm", "song.mp3", "song.m4a",
                                         "song.ogg", "song.oga", "song.opus", "notes.txt", "noext", null}) {
            assertEquals(Kind.NONE, MediaKinds.kindOf("text/plain", name), String.valueOf(name));
            assertNull(MediaKinds.canonicalType("text/plain", name), String.valueOf(name));
            assertFalse(MediaKinds.isAv("text/plain", name), String.valueOf(name));
        }
    }

    @Test
    void aKnownOtherTypeIsNotOverriddenByTheExtension() {
        assertEquals(Kind.NONE, MediaKinds.kindOf("text/html", "x.mp4"));
        assertEquals(Kind.NONE, MediaKinds.kindOf("application/pdf", "x.mp4"));
        assertNull(MediaKinds.canonicalType("application/pdf", "x.mp4"));
        assertNull(MediaKinds.canonicalType("text/html; charset=utf-8", "x.vtt"));
        assertFalse(MediaKinds.isAv("text/html", "x.mp4"));
    }
}
