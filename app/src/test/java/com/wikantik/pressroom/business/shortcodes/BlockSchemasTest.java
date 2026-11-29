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

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The field schemas the block shortcodes publish to the editor form. */
class BlockSchemasTest {

    private static final Set<String> NAMES =
            Set.of("hero", "features", "cards", "timeline", "posts", "section", "file", "video", "audio");

    @Test
    void loadsEverySchema() {
        assertEquals(NAMES, BlockSchemas.names());
        BlockSchema hero = BlockSchemas.of("hero");
        assertEquals(List.of("image", "side", "action", "href", "file", "body"),
                hero.fields().stream().map(BlockSchema.Field::name).toList());
        BlockSchema.Field side = hero.fields().get(1);
        assertEquals("choice", side.kind());
        assertEquals(List.of("right", "left", "behind"), side.choices());
        assertEquals("right", side.defaultValue());
        assertEquals(Boolean.TRUE, hero.fields().get(0).imagesOnly());
        assertTrue(hero.fields().get(5).required());
        BlockSchema posts = BlockSchemas.of("posts");
        BlockSchema.Field count = posts.fields().get(0);
        assertEquals("number", count.kind());
        assertEquals(1, count.min());
        assertEquals(12, count.max());
        assertEquals("3", count.defaultValue());
        BlockSchema section = BlockSchemas.of("section");
        assertNull(section.fields().get(0).defaultValue());
        assertEquals("opaque", section.fields().get(1).kind());
        assertTrue(section.fields().get(1).required(), "a blank section body renders nothing (SectionShortcode): required");
    }

    /**
     * The video form: the file, a poster image, a captions file and its words, an embed url, the embed's own
     * {@code caption} attribute (the embed reads only that one) and the caption body of a file.
     */
    @Test
    void videoAndAudioSchemas() {
        BlockSchema video = BlockSchemas.of("video");
        assertEquals(List.of("id", "poster", "captions", "lang", "label", "url", "caption", "body"),
                video.fields().stream().map(BlockSchema.Field::name).toList());
        assertEquals(List.of("media", "media", "media", "text", "text", "text", "text", "markdown"),
                video.fields().stream().map(BlockSchema.Field::kind).toList());
        assertEquals(List.of(false, true, false), video.fields().subList(0, 3).stream()
                .map(BlockSchema.Field::imagesOnly).toList());
        assertTrue(video.fields().stream().noneMatch(BlockSchema.Field::required), "an id or a url, neither required");
        BlockSchema audio = BlockSchemas.of("audio");
        assertEquals(List.of("id", "body"), audio.fields().stream().map(BlockSchema.Field::name).toList());
        assertTrue(audio.fields().get(0).required());
        assertEquals(Boolean.FALSE, audio.fields().get(0).imagesOnly());
        assertEquals("markdown", audio.fields().get(1).kind());
    }

    @Test
    void containerBlocksDeclareAChildAndTheOthersDoNot() {
        assertEquals("feature", BlockSchemas.of("features").child().name());
        assertEquals("card", BlockSchemas.of("cards").child().name());
        assertEquals("event", BlockSchemas.of("timeline").child().name());
        assertEquals(List.of("when", "title", "place", "body"),
                BlockSchemas.of("timeline").child().fields().stream()
                        .map(BlockSchema.Field::name).toList());
        assertTrue(BlockSchemas.of("timeline").fields().isEmpty());
        for (String plain : List.of("hero", "posts", "section", "file", "video", "audio")) {
            assertNull(BlockSchemas.of(plain).child(), plain);
        }
    }

    @Test
    void everyCardOfASchemaBlockCarriesItsSchema() {
        for (ShortcodeCard card : BuiltInExpanders.withMocks().cards()) {
            if (BlockSchemas.names().contains(card.name())) {
                assertNotNull(card.schema(), card.name());
            } else {
                assertNull(card.schema(), card.name());
            }
        }
    }

    @Test
    void snippetsParseAgainstTheirSchema() {
        for (ShortcodeCard card : BuiltInExpanders.withMocks().cards()) {
            if (card.schema() == null) {
                continue;
            }
            assertTagMatches(card.name(), card.snippet(), card.schema().fields());
            if (card.schema().child() != null) {
                String child = card.schema().child().name();
                var m = java.util.regex.Pattern.compile("\\[" + child + "(\\s[^\\]]*)\\]")
                        .matcher(card.snippet());
                assertTrue(m.find(), card.name() + " snippet has no [" + child + "]");
                do {
                    assertAttrs(child, m.group(1), card.schema().child().fields());
                } while (m.find());
            }
        }
    }

    private static void assertTagMatches(String name, String snippet, List<BlockSchema.Field> fields) {
        var m = java.util.regex.Pattern.compile("^\\[" + name + "([^\\]]*)\\]").matcher(snippet);
        assertTrue(m.find(), name);
        assertAttrs(name, m.group(1), fields);
    }

    private static void assertAttrs(String tag, String attrText, List<BlockSchema.Field> fields) {
        Map<String, String> attrs = ShortcodeSyntax.parseAttributes(attrText);
        Set<String> declared = new java.util.HashSet<>();
        fields.forEach(f -> declared.add(f.name()));
        for (String key : attrs.keySet()) {
            assertTrue(declared.contains(key), tag + " writes undeclared attribute " + key);
        }
        for (BlockSchema.Field f : fields) {
            boolean isBody = "markdown".equals(f.kind()) || "opaque".equals(f.kind());
            if (f.required() && !isBody) {
                assertTrue(attrs.containsKey(f.name()), tag + " lacks required " + f.name());
            }
        }
    }

    @Test
    void unknownBlockNameHasNoSchema() {
        assertNull(BlockSchemas.of("image"));
        assertNull(BlockSchemas.of(null));
    }
}
