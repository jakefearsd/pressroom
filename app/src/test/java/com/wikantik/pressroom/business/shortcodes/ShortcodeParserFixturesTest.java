package com.wikantik.pressroom.business.shortcodes;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/**
 * Characterisation test: freezes the grammar of {@link ShortcodeExpander#walk}
 * (what {@code ShortcodeExpander} and {@code ShortcodeSyntax} do with nesting,
 * closers, quoting, escapes and the depth limit) in
 * {@code shortcodes/parser-fixtures.json}. It passes at once against the
 * unchanged parser; it was written after the code on purpose. The TypeScript
 * parser the block editor uses ({@code shortcodeParser.ts}) is checked against
 * the same file in vitest, so the two cannot drift.
 *
 * <p>Each fixture's {@code body} is what the Java walk reports. It differs
 * from the text as written only when the body holds an escape ({@code [[x]]}
 * is unescaped on the way); such a fixture carries a {@code written} field the
 * TypeScript side compares instead, and this test ignores it.
 *
 * <p><b>Adding a case.</b> Append an object to {@code cases} with {@code name}, {@code names}
 * (the registered tag names the walk should know), {@code text} and {@code expect}: each tag the
 * walk reports, inner tags first, as {@code name}, {@code attributes} (a list of
 * {@code [key, value]} pairs in source order) and {@code body} (null for a tag with no closer).
 * Add {@code written} when the body holds an escape. Run this class and
 * {@code shortcodeParser.test.ts}; both read the same file.
 */
class ShortcodeParserFixturesTest {

    private static final String RESOURCE = "/shortcodes/parser-fixtures.json";

    @TestFactory
    Stream<DynamicTest> everyFixtureWalksAsRecorded() throws Exception {
        JsonNode root;
        try (InputStream in = ShortcodeParserFixturesTest.class.getResourceAsStream(RESOURCE)) {
            root = new ObjectMapper().readTree(in);
        }
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode fixture : root.get("cases")) {
            tests.add(dynamicTest(fixture.get("name").asString(), () -> check(fixture)));
        }
        return tests.stream();
    }

    private static void check(JsonNode fixture) {
        List<ShortcodeHandler> handlers = new ArrayList<>();
        for (JsonNode name : fixture.get("names")) {
            handlers.add(new Silent(name.asString()));
        }
        List<String> seen = new ArrayList<>();
        new ShortcodeExpander(handlers).walk(null, fixture.get("text").asString(),
                (name, attributes, body) -> seen.add(describe(name, attributes, body)));

        List<String> expected = new ArrayList<>();
        for (JsonNode tag : fixture.get("expect")) {
            List<Map.Entry<String, String>> attributes = new ArrayList<>();
            for (JsonNode pair : tag.get("attributes")) {
                attributes.add(Map.entry(pair.get(0).asString(), pair.get(1).asString()));
            }
            JsonNode body = tag.get("body");
            expected.add(describe(tag.get("name").asString(), attributes,
                    body.isNull() ? null : body.asString()));
        }
        assertEquals(expected, seen);
    }

    private static String describe(String name, Map<String, String> attributes, String body) {
        return describe(name, List.copyOf(attributes.entrySet()), body);
    }

    private static String describe(String name, List<? extends Map.Entry<String, String>> attributes, String body) {
        StringBuilder out = new StringBuilder(name).append('|');
        for (Map.Entry<String, String> attribute : attributes) {
            out.append(attribute.getKey()).append('=').append(attribute.getValue()).append('\u0001');
        }
        return out.append('|').append(body == null ? "<none>" : "<" + body + ">").toString();
    }

    /** A registered name that renders nothing: the walk only reports it. */
    private record Silent(String name) implements ShortcodeHandler {
        @Override
        public String getName() {
            return name;
        }

        @Override
        public ShortcodeCard getCard() {
            return null;
        }

        @Override
        public String render(Map<String, String> attributes, String body, ShortcodeContext content,
                             ShortcodeReads reads) {
            return null;
        }
    }
}
