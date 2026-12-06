/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.wikantik.pressroom.boot;

import java.util.Collections;
import java.util.List;

import org.apache.tomcat.util.descriptor.web.JspConfigDescriptorImpl;
import org.apache.tomcat.util.descriptor.web.JspPropertyGroup;
import org.apache.tomcat.util.descriptor.web.JspPropertyGroupDescriptorImpl;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.error.ErrorPage;
import org.springframework.boot.web.error.ErrorPageRegistrar;
import org.springframework.boot.web.error.ErrorPageRegistry;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

/**
 * Container-level web configuration that Boot's embedded Tomcat has no
 * property for: the error pages, the welcome file, and the JSP property group
 * (page encoding and whitespace handling for {@code *.jsp}).
 */
@Configuration
public class WebContainerConfig {

    /**
     * The five error pages: an uncaught {@code Exception} and a 500 go to
     * {@code error.jsp}, a 403 to {@code 403.jsp}, and both 400 and 404 to
     * {@code 404.jsp}.
     */
    @Bean
    public ErrorPageRegistrar pressroomErrorPageRegistrar() {
        return (ErrorPageRegistry registry) -> registry.addErrorPages(
                new ErrorPage(Exception.class, "/pressroom-ui/errors/error.jsp"),
                new ErrorPage(HttpStatus.INTERNAL_SERVER_ERROR, "/pressroom-ui/errors/error.jsp"),
                new ErrorPage(HttpStatus.FORBIDDEN, "/pressroom-ui/errors/403.jsp"),
                // 400 reuses the 404 template.
                new ErrorPage(HttpStatus.BAD_REQUEST, "/pressroom-ui/errors/404.jsp"),
                new ErrorPage(HttpStatus.NOT_FOUND, "/pressroom-ui/errors/404.jsp"));
    }

    /**
     * Welcome file and JSP property group, applied via a Tomcat context
     * customizer since neither has a dedicated
     * {@code ConfigurableServletWebServerFactory} setter.
     *
     * <p>Welcome file: only {@code index.jsp}, the one the webapp root
     * ({@code app/src/main/webapp/}) actually contains.
     *
     * <p>JSP property group: Tomcat 11's {@code Context} has no
     * {@code addJspPropertyGroup} method (only {@code get/setJspConfigDescriptor}),
     * so the single {@code *.jsp} property group is wrapped in a
     * {@code JspConfigDescriptorImpl} and installed via
     * {@code setJspConfigDescriptor}.
     */
    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> pressroomTomcatCustomizer() {
        return factory -> {
            // Whitespace. Jasper splits template text at every tag, so the
            // line break between <spring:message/> and a following <span> is
            // a whitespace-only text node of its own. Deleting every
            // such node (trim-directive-whitespaces) glues words together
            // ("Entries2" on Main Menu), so Jasper's trimSpaces=single is
            // used instead: each whitespace-only node becomes one space,
            // which keeps the output compact without joining words. Only nodes that are entirely whitespace change, and
            // every JSP renders HTML, where a run of whitespace outside
            // <pre>/<textarea> is one space anyway. This customizer runs
            // after Boot's own (unordered beans sort last), so
            // server.servlet.jsp cannot replace it.
            factory.getSettings().getJsp().getInitParameters().put("trimSpaces", "single");
            factory.addContextCustomizers(WebContainerConfig::customizeContext);
        };
    }

    private static void customizeContext(org.apache.catalina.Context context) {
        context.addWelcomeFile("index.jsp");

        JspPropertyGroup group = new JspPropertyGroup();
        group.addUrlPattern("*.jsp");
        group.setPageEncoding("UTF-8");
        // Off: trimSpaces=single (above) replaces it.
        group.setTrimWhitespace("false");

        context.setJspConfigDescriptor(new JspConfigDescriptorImpl(
                List.of(new JspPropertyGroupDescriptorImpl(group)),
                Collections.emptyList()));
    }
}
