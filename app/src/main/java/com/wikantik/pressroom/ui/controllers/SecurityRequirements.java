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

import java.util.List;

import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.WeblogPermission;

/**
 * What a controller demands before {@code PressroomHandlerInterceptor} lets a request reach it: whether
 * a signed-in user is needed, whether a weblog must resolve, which weblog and global permission actions
 * the caller must hold, and whether the site space counts as a weblog for it. A controller states its
 * requirement by returning one of the named sets below from
 * {@link UISecurityEnforced#securityRequirements()}, so what each endpoint grants is read from a name
 * and every endpoint with the same grant shares one definition.
 *
 * <p>The interceptor reads the four lists and flags through the {@code UISecurityEnforced} methods,
 * which answer from this record unless a controller (a test fixture, say) overrides them to compute an
 * answer. The weblog list is read only when a user and a weblog are required, and the global list only
 * when a user is required, so the record refuses a set that names a permission the interceptor would
 * never ask for: such a set reads as a demand it does not make.
 *
 * @param userRequired    whether the request needs an authenticated user
 * @param weblogRequired  whether a weblog must resolve (only meaningful when a user is required)
 * @param weblogActions   weblog permission actions the caller must hold (copied, immutable)
 * @param globalActions   global permission actions the caller must hold (copied, immutable)
 * @param siteSpace       whether the hidden site-space weblog is offered to the controller
 */
public record SecurityRequirements(boolean userRequired, boolean weblogRequired,
                                   List<String> weblogActions, List<String> globalActions,
                                   boolean siteSpace) {

    /** No user, no weblog, no permission: a page anyone may fetch. */
    public static final SecurityRequirements PUBLIC =
            new SecurityRequirements(false, false, List.of(), List.of(), false);

    /** Any signed-in user who holds the global {@code login} action, with no weblog involved. */
    public static final SecurityRequirements SIGNED_IN =
            new SecurityRequirements(true, false, List.of(), List.of(GlobalPermission.LOGIN), false);

    /** A signed-in site administrator, with no weblog involved. */
    public static final SecurityRequirements GLOBAL_ADMIN =
            new SecurityRequirements(true, false, List.of(), List.of(GlobalPermission.ADMIN), false);

    /** ADMIN on the addressed weblog; a site administrator reaches every weblog through the implied permission. */
    public static final SecurityRequirements WEBLOG_ADMIN =
            new SecurityRequirements(true, true, List.of(WeblogPermission.ADMIN), List.of(), false);

    /** ADMIN on the addressed weblog plus the global {@code login} action; the safe default for a controller. */
    public static final SecurityRequirements WEBLOG_ADMIN_LOGIN =
            new SecurityRequirements(true, true, List.of(WeblogPermission.ADMIN),
                    List.of(GlobalPermission.LOGIN), false);

    /** POST (publish) on the addressed weblog. */
    public static final SecurityRequirements WEBLOG_POST =
            new SecurityRequirements(true, true, List.of(WeblogPermission.POST), List.of(), false);

    /** POST on the addressed weblog, which may be the site space (Pages, Media). */
    public static final SecurityRequirements WEBLOG_POST_SITE_SPACE = WEBLOG_POST.withSiteSpace();

    /** EDIT_DRAFT (write a draft) on the addressed weblog. */
    public static final SecurityRequirements WEBLOG_EDIT_DRAFT =
            new SecurityRequirements(true, true, List.of(WeblogPermission.EDIT_DRAFT), List.of(), false);

    /**
     * Copies the lists so a set cannot be changed through the list a caller passed or received, and
     * refuses a permission the interceptor would never read.
     *
     * @throws IllegalArgumentException when a set with no user names a weblog or a permission, or a set
     *         with no weblog names a weblog action
     */
    public SecurityRequirements {
        if (!userRequired && (weblogRequired || !weblogActions.isEmpty() || !globalActions.isEmpty())) {
            throw new IllegalArgumentException("a set that requires no user can demand nothing else");
        }
        if (!weblogRequired && !weblogActions.isEmpty()) {
            throw new IllegalArgumentException("a set that requires no weblog can name no weblog action");
        }
        weblogActions = List.copyOf(weblogActions);
        globalActions = List.copyOf(globalActions);
    }

    /** The same requirement, with the site space offered to the controller. */
    public SecurityRequirements withSiteSpace() {
        return new SecurityRequirements(userRequired, weblogRequired, weblogActions, globalActions, true);
    }
}
