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

import com.wikantik.pressroom.ui.controllers.PressroomHandlerInterceptor;
import com.wikantik.pressroom.ui.controllers.PressroomViewResolver;
import com.wikantik.pressroom.ui.restapi.auth.ApiScopeInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

/**
 * Spring MVC configuration: the handler interceptors, the message source,
 * and the view resolvers. Deliberately does <b>not</b> carry an
 * {@code @EnableWebMvc} annotation: that annotation switches Spring MVC into
 * fully-manual mode and disables Boot's own {@code WebMvcAutoConfiguration},
 * which is exactly the auto-configuration this class layers on top of
 * (multipart resolver, message converters, etc.), not replaces.
 *
 * <p>Controllers and the business-tier configuration are found by
 * {@code PressroomApplication}'s component scan, not registered here. There
 * is no explicit multipart resolver either: Boot's
 * {@code MultipartAutoConfiguration} registers one whenever a
 * {@code MultipartConfigElement} is present, which
 * {@link ServletRegistrationConfig#dispatcherServletRegistration} supplies.
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final PressroomHandlerInterceptor pressroomHandlerInterceptor;

    /**
     * @param pressroomHandlerInterceptor the {@code @Component} interceptor,
     *        constructor-injected with its {@code WebloggerProvider} and a lazy
     *        {@code Weblogger}; registering the bean rather than a {@code new}
     *        instance is what lets it hold those dependencies at all.
     */
    public WebMvcConfig(PressroomHandlerInterceptor pressroomHandlerInterceptor) {
        this.pressroomHandlerInterceptor = pressroomHandlerInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(pressroomHandlerInterceptor);
        // "/v1/**", not "/api/**": ServletRegistrationConfig.API_URL_PATTERNS
        // ("/api/*") is a servlet-spec PREFIX mapping, so the container
        // strips "/api" before the request ever reaches Spring MVC's lookup
        // path -- the same reason every API controller is @RequestMapping'd
        // at "/v1/...", not "/api/v1/...". addPathPatterns matches against
        // that same stripped path, so "/api/**" here never matches anything
        // and the whole ceiling was inert. See ApiScopeInterceptorDispatchTest,
        // which dispatches a real request through this exact registration
        // (not a mock) and is what would have caught this.
        registry.addInterceptor(new ApiScopeInterceptor()).addPathPatterns("/v1/**");
    }

    /**
     * Serves {@code /webjars/**} from the classpath, but is currently
     * unreachable in practice: {@link ServletRegistrationConfig#dispatcherServletRegistration}
     * maps {@code DispatcherServlet} to {@code *.rol} (plus the SEO and
     * newsletter patterns) only, so a request for e.g. {@code /webjars/foo.js}
     * never reaches this handler -- Tomcat's own default servlet answers it
     * directly from the webjars jars' {@code META-INF/resources}. The handler
     * becomes load-bearing if {@code DispatcherServlet} is ever re-scoped to
     * {@code /}.
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/webjars/**")
                .addResourceLocations("classpath:/META-INF/resources/webjars/");
    }

    /**
     * i18n message source for {@code ApplicationResources*.properties}.
     * The bean name "messageSource" is significant -- Spring's own
     * {@code MessageSource}-aware infrastructure (e.g. JSTL's
     * {@code <fmt:message>} bridging) looks it up by that exact name.
     */
    @Bean
    public ResourceBundleMessageSource messageSource() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("ApplicationResources");
        messageSource.setDefaultEncoding("UTF-8");
        return messageSource;
    }

    /**
     * Lightweight Tiles replacement, order 1 (checked before the plain-JSP
     * fallback below). Its {@code init} method runs as the bean's init method.
     */
    @Bean(initMethod = "init")
    public PressroomViewResolver pressroomViewResolver() {
        PressroomViewResolver resolver = new PressroomViewResolver();
        resolver.setOrder(1);
        return resolver;
    }

    /**
     * Fallback for plain JSP views (redirect:, forward:, or direct paths),
     * order 2 -- consulted only when {@link #pressroomViewResolver} declines to
     * resolve a view name.
     */
    @Bean
    public InternalResourceViewResolver internalResourceViewResolver() {
        InternalResourceViewResolver resolver = new InternalResourceViewResolver();
        resolver.setPrefix("/WEB-INF/jsps/");
        resolver.setSuffix(".jsp");
        resolver.setOrder(2);
        return resolver;
    }
}
