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
package com.wikantik.pressroom.ui.controllers.core;

import com.wikantik.pressroom.ui.controllers.BaseController;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import com.wikantik.pressroom.ui.core.security.sso.ReturnPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Where an unlock that did not happen ends: says why the admin area stayed locked, and offers to try
 * again or to use the password. It decides nothing and never redirects, which is what keeps a refused
 * unlock from going round in a loop. Anyone may read it; the session behind it is a reader's.
 */
@Controller
@RequestMapping("/pressroom-ui")
public class AdminLockedController extends BaseController {

    private static final String ADMIN_HOME = "/pressroom-ui/app/";

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.PUBLIC;
    }

    @Override
    public String getPageTitle() {
        return "adminLocked.title";
    }

    /**
     * @param reason     {@code not_connected}, {@code unavailable} or {@code refused}; anything else is refused
     * @param returnPath the admin page that was asked for
     */
    @GetMapping("/admin-locked.rol")
    public String show(@RequestParam(name = "reason", required = false) String reason,
                       @RequestParam(name = "return", required = false) String returnPath,
                       HttpServletRequest request, HttpServletResponse response, Model model) {
        populateCommonModel(request, model);
        response.setHeader("Cache-Control", "private, no-store");

        String contextPath = request.getContextPath();
        String back = ReturnPaths.sanitize(returnPath, contextPath);
        if (back.equals(contextPath + "/")) {
            // Nothing usable was asked for, and the site's front page needs no unlock.
            back = contextPath + ADMIN_HOME;
        }
        model.addAttribute("lockedReason", SsoPaths.LOCKED_NOT_CONNECTED.equals(reason)
                || SsoPaths.ERROR_UNAVAILABLE.equals(reason) ? reason : SsoPaths.ERROR_REFUSED);
        model.addAttribute("returnPath", back);
        // With the staff sign-in off its start is a 404; asking for the page again comes back here.
        model.addAttribute("tryAgainUrl", SsoSettings.staffFromConfig().enabled()
                ? SsoPaths.staffStart(contextPath, back) : back);
        return ".AdminLocked";
    }
}
