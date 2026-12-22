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

import jakarta.servlet.ServletRequest;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;

/**
 * The two request attributes that say who is acting and on which weblog.
 * {@link PressroomHandlerInterceptor} is the only writer; controllers, the
 * API and the date tag read them here instead of by string and cast.
 *
 * <p>The attribute names are also model attributes the JSPs read
 * ({@code authenticatedUser}, {@code actionWeblog}), so the values are fixed.
 */
public final class ActionRequest {

    /** The signed-in user, absent for an anonymous request. */
    static final String USER = "authenticatedUser";

    /** The weblog the request acts on, absent when the URL names none or it is withheld. */
    static final String WEBLOG = "actionWeblog";

    private ActionRequest() {
    }

    /** The signed-in user the interceptor stored, or null. */
    public static User userOf(ServletRequest request) {
        return request.getAttribute(USER) instanceof User user ? user : null;
    }

    /** The action weblog the interceptor stored, or null. */
    public static Weblog weblogOf(ServletRequest request) {
        return request.getAttribute(WEBLOG) instanceof Weblog weblog ? weblog : null;
    }
}
