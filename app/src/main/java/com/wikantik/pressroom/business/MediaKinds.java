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
package com.wikantik.pressroom.business;

import java.util.Map;
import java.util.Set;

/**
 * The video, audio and caption files an author may upload, as one closed
 * table: which kind a stored content type or file name is, and the single
 * canonical content type stored for it. Pure static maps. The stored type
 * decides first (parameters stripped, ASCII letters folded), then the file
 * name's last extension; anything else is {@link Kind#NONE}. Serving rules
 * are not decided here ({@code MediaResponseHeaders} reads the stored type).
 */
public final class MediaKinds {

    /** What a file is, for the editor, the blocks and the upload limit. */
    public enum Kind { VIDEO, AUDIO, CAPTIONS, NONE }

    private static final String MP4 = "video/mp4";
    private static final String WEBM = "video/webm";
    private static final String MPEG = "audio/mpeg";
    private static final String M4A = "audio/mp4";
    private static final String OGG = "audio/ogg";
    private static final String VTT = "text/vtt";

    /** Canonical types and their aliases. application/ogg is deliberately absent: the extension decides. */
    private static final Map<String, String> BY_TYPE = Map.ofEntries(
            Map.entry(MP4, MP4), Map.entry("video/x-m4v", MP4), Map.entry(WEBM, WEBM),
            Map.entry(MPEG, MPEG), Map.entry("audio/mp3", MPEG), Map.entry("audio/x-mp3", MPEG),
            Map.entry(M4A, M4A), Map.entry("audio/x-m4a", M4A), Map.entry("audio/m4a", M4A),
            Map.entry(OGG, OGG), Map.entry("audio/x-vorbis+ogg", OGG), Map.entry("audio/opus", OGG),
            Map.entry(VTT, VTT));

    /** Stated types that say nothing about the content: the extension decides. */
    private static final Set<String> EXTENSION_DECIDES = Set.of("application/octet-stream", "application/ogg");

    /**
     * What browsers and operating systems commonly send for a {@code .vtt}. It may make a file captions
     * (served inline as plain text, so nothing becomes active), never video or audio.
     */
    private static final String TEXT_PLAIN = "text/plain";

    private static final Map<String, String> BY_EXTENSION = Map.ofEntries(
            Map.entry("mp4", MP4), Map.entry("m4v", MP4), Map.entry("webm", WEBM),
            Map.entry("mp3", MPEG), Map.entry("m4a", M4A),
            Map.entry("ogg", OGG), Map.entry("oga", OGG), Map.entry("opus", OGG),
            Map.entry("vtt", VTT));

    private MediaKinds() {
    }

    /**
     * The kind of a file: its content type decides when it names a type; the
     * extension decides only when the type is absent, blank, octet-stream or
     * application/ogg, and {@code text/plain} on a {@code .vtt} is captions.
     * Any other type (text/html, application/pdf, text/plain on a video or
     * audio name) is {@link Kind#NONE} whatever the name says.
     */
    public static Kind kindOf(String contentType, String fileName) {
        String canonical = canonicalType(contentType, fileName);
        if (canonical == null) {
            return Kind.NONE;
        }
        if (canonical.startsWith("video/")) {
            return Kind.VIDEO;
        }
        return canonical.startsWith("audio/") ? Kind.AUDIO : Kind.CAPTIONS;
    }

    /**
     * The canonical stored type for the file (the table above), or null when
     * it is not one of ours. A stated type outside the table is never
     * rescued by the extension; see {@link #kindOf}.
     */
    public static String canonicalType(String contentType, String fileName) {
        if (contentType != null) {
            String base = baseType(contentType);
            String byType = BY_TYPE.get(base);
            if (byType != null) {
                return byType;
            }
            if (TEXT_PLAIN.equals(base)) {
                return VTT.equals(byExtension(fileName)) ? VTT : null;
            }
            if (!base.isEmpty() && !EXTENSION_DECIDES.contains(base)) {
                return null;
            }
        }
        return byExtension(fileName);
    }

    /** The canonical type the file name's last extension implies, or null. */
    private static String byExtension(String fileName) {
        if (fileName != null) {
            int dot = fileName.lastIndexOf('.');
            if (dot >= 0) {
                return BY_EXTENSION.get(fold(fileName.substring(dot + 1).strip()));
            }
        }
        return null;
    }

    /** True for a video or audio file. */
    public static boolean isAv(String contentType, String fileName) {
        Kind kind = kindOf(contentType, fileName);
        return kind == Kind.VIDEO || kind == Kind.AUDIO;
    }

    private static String baseType(String type) {
        int semicolon = type.indexOf(';');
        return fold((semicolon < 0 ? type : type.substring(0, semicolon)).strip());
    }

    /**
     * ASCII letters folded to lower case. Only A-Z fold (media types and our
     * extensions are ASCII), so no Unicode case mapping can turn another
     * string into a listed key.
     */
    private static String fold(String value) {
        StringBuilder folded = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            folded.append(c >= 'A' && c <= 'Z' ? (char) (c + 'a' - 'A') : c);
        }
        return folded.toString();
    }
}
