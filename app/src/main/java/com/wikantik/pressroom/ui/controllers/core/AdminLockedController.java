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
import com.wikantik.pressroom.ui.core.security.sso.SessionRights;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Where an unlock that did not happen ends: says why the admin area stayed locked, and offers to try
 * again or to use the password. It decides nothing, and stays where it is, which is what keeps a refused
 * unlock from going round in a loop; only while another page of the browser is unlocking does it look again by itself. Anyone may read it, signed in or not.
 */
@Controller
@RequestMapping("/pressroom-ui")
public class AdminLockedController extends BaseController {

    private static final Set<String> REASONS = Set.of(SsoPaths.LOCKED_NOT_CONNECTED, SsoPaths.ERROR_UNAVAILABLE,
            SsoPaths.LOCKED_WAITING);
    private static final int LOOK_AGAIN_SECONDS = 2;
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
     * @param reason     {@code not_connected}, {@code unavailable}, {@code waiting} or {@code refused}; anything else is refused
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
        model.addAttribute("lockedReason", reason != null && REASONS.contains(reason) ? reason : SsoPaths.ERROR_REFUSED);
        if (SsoPaths.LOCKED_WAITING.equals(reason)) {
            // Not a loop: the page is let through, starts an unlock of its own once the other's turn is over, or
            // comes back here for another reason.
            response.setHeader("Refresh", LOOK_AGAIN_SECONDS + ";url=" + back);
            model.addAttribute("pageTitle", "adminLocked.waitingTitle");
            model.addAttribute("unlockHereUrl", SsoPaths.staffStart(contextPath, back));
        }
        // The page itself, not the staff sign-in: a limited session is sent on to its unlock from there, and
        // one that another tab has unlocked since must not have its sign-in replaced.
        model.addAttribute("tryAgainUrl", back);
        model.addAttribute("stillReader",
                SessionRights.isLimited(SecurityContextHolder.getContext().getAuthentication()));
        return ".AdminLocked";
    }
}
