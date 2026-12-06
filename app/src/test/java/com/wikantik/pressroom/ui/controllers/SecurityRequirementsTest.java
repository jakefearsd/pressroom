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

import java.util.ArrayList;
import java.util.List;

import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.WeblogPermission;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The named requirement sets, and how {@link UISecurityEnforced} answers from one. */
class SecurityRequirementsTest {

    /** A controller that declares nothing: it must get the strictest named set, never an open one. */
    private static final class Undeclared implements UISecurityEnforced {
    }

    private static final class SiteSpaceDeclared implements UISecurityEnforced {
        @Override
        public SecurityRequirements securityRequirements() {
            return SecurityRequirements.WEBLOG_POST_SITE_SPACE;
        }
    }

    @Test
    void aControllerThatDeclaresNothingGetsWeblogAdminWithLogin() {
        UISecurityEnforced c = new Undeclared();
        assertTrue(c.isUserRequired());
        assertTrue(c.isWeblogRequired());
        assertEquals(List.of(WeblogPermission.ADMIN), c.requiredWeblogPermissionActions());
        assertEquals(List.of(GlobalPermission.LOGIN), c.requiredGlobalPermissionActions());
        assertFalse(c.allowsSiteSpace());
    }

    @Test
    void theMethodsAnswerFromTheDeclaredSet() {
        UISecurityEnforced c = new SiteSpaceDeclared();
        assertTrue(c.isUserRequired());
        assertTrue(c.isWeblogRequired());
        assertEquals(List.of(WeblogPermission.POST), c.requiredWeblogPermissionActions());
        assertEquals(List.of(), c.requiredGlobalPermissionActions());
        assertTrue(c.allowsSiteSpace());
    }

    @Test
    void namedSetsGrantWhatTheirNamesSay() {
        assertFalse(SecurityRequirements.PUBLIC.userRequired());
        assertEquals(List.of(), SecurityRequirements.PUBLIC.weblogActions());
        assertEquals(List.of(), SecurityRequirements.PUBLIC.globalActions());
        assertTrue(SecurityRequirements.GLOBAL_ADMIN.userRequired());
        assertFalse(SecurityRequirements.GLOBAL_ADMIN.weblogRequired());
        assertEquals(List.of(GlobalPermission.ADMIN), SecurityRequirements.GLOBAL_ADMIN.globalActions());
        assertEquals(List.of(WeblogPermission.ADMIN), SecurityRequirements.WEBLOG_ADMIN.weblogActions());
        assertEquals(List.of(WeblogPermission.EDIT_DRAFT), SecurityRequirements.WEBLOG_EDIT_DRAFT.weblogActions());
        assertFalse(SecurityRequirements.WEBLOG_POST.siteSpace());
        assertTrue(SecurityRequirements.WEBLOG_POST_SITE_SPACE.siteSpace());
        assertEquals(SecurityRequirements.WEBLOG_POST.weblogActions(),
                SecurityRequirements.WEBLOG_POST_SITE_SPACE.weblogActions());
    }

    @Test
    void listsAreCopiedAndImmutable() {
        ArrayList<String> mine = new ArrayList<>(List.of("post"));
        SecurityRequirements r = new SecurityRequirements(true, true, mine, List.of(), false);
        mine.add("admin");
        assertEquals(List.of("post"), r.weblogActions());
        List<String> actions = r.weblogActions();
        assertThrows(UnsupportedOperationException.class, () -> actions.add("admin"));
    }

    /**
     * PressroomHandlerInterceptor reads nothing past an answer of "no user
     * required", and reads the weblog actions only when a weblog is required.
     * A set that names permissions it can never be asked for reads as a
     * demand it does not make, so the record refuses one.
     */
    @Test
    void aSetNamesNoPermissionTheInterceptorWouldNeverRead() {
        assertThrows(IllegalArgumentException.class, () -> new SecurityRequirements(
                false, false, List.of("admin"), List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> new SecurityRequirements(
                false, false, List.of(), List.of("login"), false));
        assertThrows(IllegalArgumentException.class, () -> new SecurityRequirements(
                false, true, List.of(), List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> new SecurityRequirements(
                true, false, List.of("admin"), List.of("login"), false));
    }
}
