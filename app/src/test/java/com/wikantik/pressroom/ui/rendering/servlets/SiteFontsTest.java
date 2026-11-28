/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
 * under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package com.wikantik.pressroom.ui.rendering.servlets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The site theme self-hosts its web fonts. Every one is OFL, so each family
 * must ship its licence text and be named in {@code NOTICE.txt}; the files
 * must stay small (readers pay for them on a first visit); and
 * {@code font-faces.txt}, the block Task 4 pastes into the stylesheet, must
 * agree with what is on disk.
 */
class SiteFontsTest {

    private static final Path FONTS = Paths.get("src/main/webapp/themes/site/fonts");
    private static final Path NOTICE = Paths.get("..", "NOTICE.txt");
    private static final long BUDGET_BYTES = 1_200_000L;

    /** File-name prefix to the family name the type-pair tokens spell, and the licence file. */
    private static final Map<String, String[]> FAMILIES = Map.of(
            "inter", new String[] {"Inter", "Inter-OFL.txt"},
            "source-serif-4", new String[] {"Source Serif 4", "SourceSerif4-OFL.txt"},
            "source-sans-3", new String[] {"Source Sans 3", "SourceSans3-OFL.txt"},
            "cormorant-garamond", new String[] {"Cormorant Garamond", "CormorantGaramond-OFL.txt"},
            "jost", new String[] {"Jost", "Jost-OFL.txt"},
            "dm-serif-display", new String[] {"DM Serif Display", "DMSerifDisplay-OFL.txt"},
            "dm-sans", new String[] {"DM Sans", "DMSans-OFL.txt"});

    private static final Pattern FONT_URL =
            Pattern.compile("url\\(\"([^\"]*/themes/site/fonts/([^\"/]+\\.woff2))\"\\)");

    private static List<Path> woff2Files() throws IOException {
        assertTrue(Files.isDirectory(FONTS), "Expected " + FONTS.toAbsolutePath());
        try (Stream<Path> files = Files.list(FONTS)) {
            return files.filter(f -> f.toString().endsWith(".woff2")).sorted().toList();
        }
    }

    private static String fontFaces() throws IOException {
        return Files.readString(FONTS.resolve("font-faces.txt"), StandardCharsets.UTF_8);
    }

    private static String[] familyOf(Path file) {
        String name = file.getFileName().toString();
        return FAMILIES.entrySet().stream()
                .filter(e -> name.startsWith(e.getKey() + "-latin-"))
                .map(Map.Entry::getValue).findFirst()
                .orElseThrow(() -> new AssertionError("No family mapped for " + name));
    }

    @Test
    void everyFontFileHasALicenseAndANoticeEntry() throws IOException {
        List<Path> files = woff2Files();
        assertFalse(files.isEmpty(), "No fonts vendored");
        String notice = Files.readString(NOTICE, StandardCharsets.UTF_8);
        for (Path file : files) {
            String[] family = familyOf(file);
            Path license = FONTS.resolve("licenses").resolve(family[1]);
            assertTrue(Files.isRegularFile(license), file + " has no licence " + license);
            assertTrue(Files.readString(license, StandardCharsets.UTF_8).contains("SIL OPEN FONT LICENSE"),
                    license + " is not an OFL text");
            assertTrue(notice.contains(family[0]), "NOTICE.txt does not name " + family[0]);
        }
    }

    @Test
    void fontFacesTxtUrlsAllExist() throws IOException {
        Matcher m = FONT_URL.matcher(fontFaces());
        int seen = 0;
        while (m.find()) {
            seen++;
            assertTrue(m.group(1).startsWith("$url.site/themes/site/fonts/"), m.group(1));
            assertTrue(Files.isRegularFile(FONTS.resolve(m.group(2))), "Missing " + m.group(2));
        }
        assertTrue(seen > 0, "font-faces.txt references no fonts");
    }

    @Test
    void everyFontFaceIsSwapAndWoff2() throws IOException {
        String[] blocks = fontFaces().split("(?=@font-face)");
        int faces = 0;
        for (String block : blocks) {
            if (!block.startsWith("@font-face")) {
                continue;
            }
            faces++;
            assertTrue(block.contains("font-display: swap"), "Not swap:\n" + block);
            assertTrue(block.contains("format(\"woff2\")"), "Not woff2:\n" + block);
            assertFalse(block.contains(".woff\""), "Non-woff2 source:\n" + block);
            assertTrue(block.contains("unicode-range:"), "No unicode-range:\n" + block);
        }
        assertEquals(woff2Files().size(), faces, "One @font-face per font file");
    }

    @Test
    void theFontsStayUnderTheBudget() throws IOException {
        long total = 0;
        for (Path file : woff2Files()) {
            total += Files.size(file);
        }
        assertTrue(total <= BUDGET_BYTES, "Fonts total " + total + " bytes, budget " + BUDGET_BYTES);
    }

    @Test
    void noFontFileIsOrphaned() throws IOException {
        Set<String> referenced = new HashSet<>();
        Matcher m = FONT_URL.matcher(fontFaces());
        while (m.find()) {
            referenced.add(m.group(2));
        }
        List<String> orphans = new ArrayList<>();
        for (Path file : woff2Files()) {
            if (!referenced.contains(file.getFileName().toString())) {
                orphans.add(file.getFileName().toString());
            }
        }
        assertTrue(orphans.isEmpty(), "Not referenced by font-faces.txt: " + orphans);
    }
}
