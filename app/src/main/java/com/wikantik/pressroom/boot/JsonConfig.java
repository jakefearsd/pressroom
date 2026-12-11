package com.wikantik.pressroom.boot;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JacksonModule;

/** Boot's JSON mapper registers every {@link JacksonModule} bean, so this one reaches every request body. */
@Configuration
public class JsonConfig {

    @Bean
    public JacksonModule nulRejectingJsonModule() {
        return new NulRejectingJsonModule();
    }
}
