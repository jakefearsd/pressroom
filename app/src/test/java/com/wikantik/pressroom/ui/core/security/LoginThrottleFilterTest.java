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
package com.wikantik.pressroom.ui.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The sign-in throttle decides on the decoded path, under any context path. */
class LoginThrottleFilterTest {

    private static final String URL = "/pressroom_j_security_check";

    private static String run(String contextPath, String requestUri) throws Exception {
        LoginThrottle throttle = new LoginThrottle();
        for (int i = 0; i < 3; i++) {
            throttle.recordFailure("203.0.113.9");
        }
        MockHttpServletRequest request = new MockHttpServletRequest("POST", requestUri);
        request.setContextPath(contextPath);
        request.setRemoteAddr("203.0.113.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new LoginThrottleFilter(throttle, URL).doFilter(request, response, new MockFilterChain());
        return response.getRedirectedUrl();
    }

    @Test
    void aBlockedAddressIsRefusedAtTheRootAndUnderAContextPath() throws Exception {
        assertEquals("/pressroom-ui/login.rol?error=blocked", run("", URL));
        assertEquals("/p/pressroom-ui/login.rol?error=blocked", run("/p", "/p" + URL));
    }

    @Test
    void anEncodedLoginUrlIsRefusedToo() throws Exception {
        assertEquals("/pressroom-ui/login.rol?error=blocked", run("", "/pressroom%5Fj_security_check"));
        assertEquals("/p/pressroom-ui/login.rol?error=blocked", run("/p", "/p/%70ressroom_j_security_check"));
    }

    @Test
    void anotherPathIsLeftAlone() throws Exception {
        assertNull(run("", "/pressroom-ui/login.rol"));
    }
}
