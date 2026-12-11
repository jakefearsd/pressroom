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
package com.wikantik.pressroom.ui.restapi;

import java.util.List;

import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;

/**
 * A stand-in automation-API handler that asks for what a test says: it lives in
 * the {@code ui.restapi} package, which is what makes the handler interceptor
 * treat it as an API handler (denials become problems, not redirects).
 */
public class SecuredProbeApi implements UISecurityEnforced {

    private final boolean userRequired;
    private final List<String> globalActions;
    private final boolean weblogRequired;
    private final List<String> weblogActions;

    public SecuredProbeApi(boolean userRequired, List<String> globalActions, boolean weblogRequired,
                           List<String> weblogActions) {
        this.userRequired = userRequired;
        this.globalActions = globalActions;
        this.weblogRequired = weblogRequired;
        this.weblogActions = weblogActions;
    }

    public String handle() {
        return "ok";
    }

    @Override
    public boolean isUserRequired() {
        return userRequired;
    }

    @Override
    public boolean isWeblogRequired() {
        return weblogRequired;
    }

    @Override
    public List<String> requiredGlobalPermissionActions() {
        return globalActions;
    }

    @Override
    public List<String> requiredWeblogPermissionActions() {
        return weblogActions;
    }

    /** As the Pages and Media routes: needs a signed-in user and a weblog, and offers the site space. */
    public static class SiteSpace extends SecuredProbeApi {
        public SiteSpace() {
            super(true, List.of(), true, List.of("admin"));
        }

        @Override
        public boolean allowsSiteSpace() {
            return true;
        }
    }
}
