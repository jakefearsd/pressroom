/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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

package com.wikantik.pressroom.ui.controllers;

import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link ActionRequest} reads what {@link PressroomHandlerInterceptor} stored: the attribute names are
 * the ones the JSPs read, so they are pinned here, and a value of the wrong type is no user and no weblog.
 */
class ActionRequestTest {

    @Test
    void theUserAndWeblogAreReadFromTheInterceptorsAttributes() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        User user = new User();
        Weblog weblog = new Weblog();
        request.setAttribute("authenticatedUser", user);
        request.setAttribute("actionWeblog", weblog);

        assertSame(user, ActionRequest.userOf(request));
        assertSame(weblog, ActionRequest.weblogOf(request));
    }

    @Test
    void anAbsentOrForeignAttributeIsNoUserAndNoWeblog() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        assertNull(ActionRequest.userOf(request));
        assertNull(ActionRequest.weblogOf(request));

        request.setAttribute("authenticatedUser", "alice");
        request.setAttribute("actionWeblog", "blog");
        assertNull(ActionRequest.userOf(request));
        assertNull(ActionRequest.weblogOf(request));
    }
}
