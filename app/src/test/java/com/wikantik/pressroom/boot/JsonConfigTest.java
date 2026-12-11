package com.wikantik.pressroom.boot;

import org.junit.jupiter.api.Test;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The mapper Spring MVC reads request bodies with is Boot's, so the NUL refusal has to be registered
 * where Boot finds it: a {@code JacksonModule} bean. {@link NulRejectingJsonModuleTest} proves the
 * module; this proves nothing about the module and everything about it being wired in.
 */
class JsonConfigTest {

    record Body(String title) { }

    @Test
    void theApplicationsJsonMapperRefusesANulInAString() {
        try (AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext(JacksonAutoConfiguration.class, JsonConfig.class)) {
            JsonMapper mapper = context.getBean(JsonMapper.class);
            assertThrows(JacksonException.class,
                    () -> mapper.readValue("{\"title\":\"a\\u0000b\"}", Body.class));
        }
    }
}
