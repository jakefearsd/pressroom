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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Icons are CSS masks named by block-icons.txt; a name outside the list renders no icon at all. */
class BlockIconsTest {

    private static final Path ICON_LIST =
            Path.of("src/main/resources/com/wikantik/pressroom/business/shortcodes/block-icons.txt");

    @Test
    void knownNamesRenderASpan() {
        assertTrue(BlockIcons.known("mail"));
        assertEquals("<span class=\"pb-icon pb-icon-mail\"></span>", BlockIcons.span("mail"));
        assertEquals("<span class=\"pb-icon pb-icon-map-pin\"></span>", BlockIcons.span(" Map-Pin "));
    }

    /**
     * The editor's icon check is {@code value.trim().toLowerCase()} against the same list, so a
     * name it accepts renders an icon and one it refuses renders none: JavaScript's trim, not
     * Java's strip, which keeps no-break spaces and the byte-order mark and drops the information
     * separators (U+001C to U+001F) that JavaScript keeps.
     */
    @Test
    void trimsExactlyWhatTheEditorsIconCheckTrims() {
        for (String name : new String[] {" mail ", "﻿mail", " Mail ", " mail　",
                "\t\n\u000B\f\rMAIL "}) {
            assertTrue(BlockIcons.known(name), name);
            assertEquals("<span class=\"pb-icon pb-icon-mail\"></span>", BlockIcons.span(name), name);
        }
        for (String name : new String[] {"\u001Cmail", "mail\u001F", "\u0085mail", "​mail"}) {
            assertFalse(BlockIcons.known(name), name);
            assertEquals("", BlockIcons.span(name), name);
        }
    }

    @Test
    void unknownOrBlankRendersNothing() {
        for (String name : new String[] {"unicorn", "", "  ", null, "mail2"}) {
            assertFalse(BlockIcons.known(name), String.valueOf(name));
            assertEquals("", BlockIcons.span(name), String.valueOf(name));
        }
    }

    @Test
    void aNameWithMarkupCharactersRendersNothing() {
        assertEquals("", BlockIcons.span("mail\" onclick=\"x"));
        assertEquals("", BlockIcons.span("<b>mail</b>"));
        assertEquals("", BlockIcons.span("mail pb-hero"));
    }

    @Test
    void namesMatchBlockIconsTxt() throws IOException {
        List<String> lines = Files.readAllLines(ICON_LIST, StandardCharsets.UTF_8).stream()
                .map(String::strip).filter(line -> !line.isEmpty()).toList();

        assertEquals(lines, BlockIcons.names());
        assertEquals(47, BlockIcons.names().size());
    }

    @Test
    void theSpanSurvivesTheSanitizer() {
        BlockAssertions.assertSurvivesSanitizer("<div class=\"pb-feature\">" + BlockIcons.span("rocket") + "</div>");
    }
}
