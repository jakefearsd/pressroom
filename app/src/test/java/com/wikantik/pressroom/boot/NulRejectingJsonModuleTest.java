package com.wikantik.pressroom.boot;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A JSON string holding U+0000 reaches PostgreSQL as a text parameter, which refuses it
 * ("invalid byte sequence for encoding UTF8: 0x00") and surfaced as a 500 from every text
 * field of every write (bug hunt ROB-1). The mapper now refuses it where the body is read,
 * so it is a 400 malformed body for every field at once, an array element included.
 */
class NulRejectingJsonModuleTest {

    record Body(String title, List<String> tags, Inner inner) { }

    record Inner(String note) { }

    private final JsonMapper mapper = JsonMapper.builder().addModule(new NulRejectingJsonModule()).build();

    @Test
    void aNulInAStringPropertyIsRefused() {
        assertThrows(JacksonException.class, () -> mapper.readValue("{\"title\":\"a\\u0000b\"}", Body.class));
    }

    @Test
    void aNulInAnArrayElementIsRefused() {
        assertThrows(JacksonException.class,
                () -> mapper.readValue("{\"tags\":[\"ok\",\"a\\u0000\"]}", Body.class));
    }

    @Test
    void aNulInANestedObjectIsRefused() {
        assertThrows(JacksonException.class,
                () -> mapper.readValue("{\"inner\":{\"note\":\"\\u0000\"}}", Body.class));
    }

    @Test
    void aNulInAPlainStringValueIsRefused() {
        assertThrows(JacksonException.class, () -> mapper.readValue("\"\\u0000\"", String.class));
    }

    @Test
    void ordinaryTextNullsAndUnusualCharactersPass() {
        Body body = mapper.readValue(
                "{\"title\":\"a\\u2028b \\u202e \\ud83d\\ude00 \\\\u0000\",\"tags\":[\"x\"],\"inner\":null}",
                Body.class);
        assertEquals("a\u2028b \u202e \ud83d\ude00 \\u0000", body.title());
        assertEquals(List.of("x"), body.tags());
        assertNull(body.inner());
    }
}
