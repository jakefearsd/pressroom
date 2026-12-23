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

import jakarta.servlet.http.HttpServletRequest;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;

import java.util.Map;

import com.wikantik.pressroom.config.WebloggerRuntimeConfig;
import com.wikantik.pressroom.ui.controllers.BaseController;
import com.wikantik.pressroom.ui.core.security.sso.ReturnPaths;
import com.wikantik.pressroom.ui.core.security.sso.SignInMark;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoSettings;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.HtmlUtils;


/**
 * Handle user logins.
 */
@Controller
@RequestMapping("/pressroom-ui")
public class LoginController extends BaseController {

    /** The {@code sso} codes the SSO failure handler sends; anything else is ignored. */
    private static final Map<String, String> SSO_MESSAGES = Map.of(
            "unavailable", "login.sso.unavailable",
            "failed", "login.sso.failed",
            "refused", "login.sso.refused",
            "no_google_id", "login.sso.noGoogleId",
            "unknown_staff", "login.sso.unknownStaff");

    private final SsoSettings sso;

    public LoginController(SsoSettings sso) {
        this.sso = sso;
    }

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.PUBLIC;
    }

    @Override
    public String getPageTitle() {
        return "loginPage.title";
    }

    @GetMapping("/login.rol")
    public String execute(HttpServletRequest request, Model model,
                          @RequestParam(value = "error", required = false) String error,
                          @RequestParam(value = "sso", required = false) String ssoCode,
                          @RequestParam(value = "return", required = false) String returnPath,
                          @RequestParam(value = "author", required = false) String author) {

        populateCommonModel(request, model);

        // A page's Sign in link carries the page's path. Only a path under the
        // context reaches the page, where the form and the Google button hand
        // it on; ReturnPathLoginSuccessHandler and SsoSuccessHandler check it
        // again, since the posted value is the client's.
        if (returnPath != null && returnPath.equals(ReturnPaths.sanitize(returnPath, request.getContextPath()))) {
            model.addAttribute("returnPath", returnPath);
        }

        // set action error message if there was login error
        if (error != null) {
            // error=blocked is LoginThrottleFilter's refusal; any other value is a failed password.
            addError(model, "blocked".equals(error) ? "login.throttled" : "error.password.mismatch", request);
        }

        String ssoMessage = ssoCode == null ? null : SSO_MESSAGES.get(ssoCode);
        if (ssoMessage != null) {
            addError(model, ssoMessage, request);
        }

        model.addAttribute("ssoOtherAccount", SsoPaths.ERROR_REFUSED.equals(ssoCode));
        // spring:message arguments are not escaped, so the label is escaped here.
        model.addAttribute("ssoEnabled", sso.enabled());
        String label = HtmlUtils.htmlEscape(sso.providerLabel());
        model.addAttribute("ssoLabel", label);
        // An Object[] is used as the argument array as-is; a String would be split on ','.
        model.addAttribute("ssoLabelArgs", new Object[] {label});

        if (sso.enabled()) {
            // The staff link's landing: the page the visitor came from, else the admin home.
            Object back = model.getAttribute("returnPath");
            model.addAttribute("staffReturnPath", back != null ? back : request.getContextPath() + "/pressroom-ui/app/");
            readerFirst(request, model, error != null || author != null);
        }
        return ".Login";
    }

    /**
     * With reader sign-in on, the page is the readers' door (0.18.0): the
     * heading ("Sign in to {site}") names the site, the provider's button
     * comes first with its mark, and the password form waits in a collapsed "Author sign-in" section that
     * a failed password or {@code ?author} opens. With SSO off none of this is
     * in the model, so the page renders as it did before.
     */
    private void readerFirst(HttpServletRequest request, Model model, boolean authorFormOpen) {
        String siteName = HtmlUtils.htmlEscape(StringUtils.defaultIfBlank(
                WebloggerRuntimeConfig.getProperty("site.name"), "Pressroom").trim());
        // The layout prints pageTitle as a message code with itself as the
        // fallback text, so bundle text with the escaped name in it prints as is.
        model.addAttribute("pageTitle", getText("login.reader.title", new Object[] {siteName}, request));
        model.addAttribute("ssoMark", SignInMark.forProvider(sso));
        model.addAttribute("authorSignInOpen", authorFormOpen);
        model.addAttribute("staffSignIn", SsoSettings.staffFromConfig().enabled());
    }
}
