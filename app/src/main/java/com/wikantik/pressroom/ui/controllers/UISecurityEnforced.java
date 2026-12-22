/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  The ASF licenses this file to You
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

import java.util.List;


/**
 * Implemented by actions which want to enforce some level of security
 * protection on their action.
 *
 * Available enforcements are ...
 *   - require a logged in user
 *   - require a valid weblog to work on
 *   - require a specific user role, such as "admin"
 *   - require a specific weblog permission
 *
 */
public interface UISecurityEnforced {

    /**
     * What this action demands, as one of the named {@link SecurityRequirements} sets. The four
     * methods below and {@link #allowsSiteSpace()} answer from it, so a controller whose answer is
     * fixed overrides only this one. A controller that declares nothing gets
     * {@link SecurityRequirements#WEBLOG_ADMIN_LOGIN}: it fails closed.
     */
    default SecurityRequirements securityRequirements() {
        return SecurityRequirements.WEBLOG_ADMIN_LOGIN;
    }

    /**
     * Does the action require an authenticated user?
     *
     * @return boolean True if authenticated user is required, false otherwise.
     */
    default boolean isUserRequired() {
        return securityRequirements().userRequired();
    }


    /**
     * Does the action require a valid weblog to work on?
     *
     * This only takes effect if isUserRequired() is 'true'.
     *
     * @return boolean True if action weblog is required, false otherwise.
     */
    default boolean isWeblogRequired() {
        return securityRequirements().weblogRequired();
    }


    /**
     * List of weblog permission actions required to access action if applicable.
     */
    default List<String> requiredWeblogPermissionActions() {
        return securityRequirements().weblogActions();
    }


    /**
     * List of global permission actions required to access resource.
     */
    default List<String> requiredGlobalPermissionActions() {
        return securityRequirements().globalActions();
    }


    /**
     * Does this action work on the site space, the hidden weblog that owns
     * the site's pages ({@link com.wikantik.pressroom.pojos.Weblog#isSiteSpace()})?
     *
     * <p>Only the Pages, Media, Theme and Traffic screens say yes. For every other
     * action {@code PressroomHandlerInterceptor} withholds the site space as if
     * its handle named no weblog, and it does so for every caller who is not a
     * global admin, and for an API caller who is not an interactive session,
     * whatever this answers.
     */
    default boolean allowsSiteSpace() {
        return securityRequirements().siteSpace();
    }
}
