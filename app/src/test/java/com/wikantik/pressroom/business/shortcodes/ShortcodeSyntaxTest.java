package com.wikantik.pressroom.business.shortcodes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

import org.junit.jupiter.api.Test;

/** The shared tag grammar: child tags read out of a body, and the expander's walk. */
class ShortcodeSyntaxTest {

    @Test
    void childTagsAreReadInSourceOrderWithTheirAttributes() {
        List<Map<String, String>> tags = ShortcodeSyntax.childTags(
                "x [pin lat=\"1\" lng='2' label=\"A [b]\"] y [PIN lat=3 lng=4 /] [pin/]", "pin");

        assertEquals(List.of(
                Map.of("lat", "1", "lng", "2", "label", "A [b]"),
                Map.of("lat", "3", "lng", "4"),
                Map.<String, String>of()), tags);
    }

    @Test
    void anEscapedOtherNamedOrUnclosedTagIsNotAChild() {
        assertEquals(List.of(), ShortcodeSyntax.childTags(
                "[[pin lat=1 lng=2]] [pins lat=1 lng=2] [pin-x lat=1] [pin lat=1", "pin"));
    }

    @Test
    void walkVisitsEachRegisteredTagWithoutRewritingAnything() {
        ShortcodeExpander expander = new ShortcodeExpander(List.of(new FaqShortcode(), new CtaShortcode()));
        List<String> seen = new ArrayList<>();

        expander.walk(null, "a [faq x=\"1\"]body[/faq] b [cta url=\"u\"] c [unknown]",
                (name, attributes, body) -> seen.add(name + attributes + "|" + body));

        assertEquals(List.of("faq{x=1}|body", "cta{url=u}|null"), seen);
    }

    @Test
    void aSelfCloseSlashIsNeverPartOfABareChildValue() {
        assertEquals(java.util.List.of(java.util.Map.of("lat", "48.8", "lng", "2.3")),
                ShortcodeSyntax.childTags("[pin lat=48.8 lng=2.3/]", "pin"));
        assertEquals(java.util.List.of(java.util.Map.of("lat", "48.8", "lng", "2.3")),
                ShortcodeSyntax.childTags("[pin lat=48.8 lng=2.3 /]", "pin"));
    }

    private static ShortcodeSyntax.OpenTag firstTag(String text) {
        Matcher matcher = ShortcodeSyntax.OPEN_TAG.matcher(text);
        assertTrue(matcher.find(), text);
        return ShortcodeSyntax.openTag(matcher);
    }

    @Test
    void anOpenTagKnowsItsNameItsPlaceAndItsAttributes() {
        ShortcodeSyntax.OpenTag tag = firstTag("ab [Map Zoom=\"3\"] c");

        assertTrue(tag.isNamed("map"));
        assertFalse(tag.isNamed("maps"));
        assertEquals(Map.of("zoom", "3"), tag.attributes());
        assertFalse(tag.escaped());
        assertFalse(tag.selfClosing());
        assertEquals("[Map Zoom=\"3\"]", "ab [Map Zoom=\"3\"] c".substring(tag.start(), tag.end()));
    }

    @Test
    void aSelfClosingTagSaysSoAndKeepsTheSlashOutOfItsAttributes() {
        for (String text : List.of("[map zoom=3/]", "[map zoom=3 /]", "[map zoom=\"3\" /]")) {
            ShortcodeSyntax.OpenTag tag = firstTag(text);

            assertTrue(tag.selfClosing(), text);
            assertEquals(Map.of("zoom", "3"), tag.attributes(), text);
        }
    }

    @Test
    void aDoubledBracketMarksTheTagEscaped() {
        assertTrue(firstTag("[[map zoom=3]").escaped());
    }
}
