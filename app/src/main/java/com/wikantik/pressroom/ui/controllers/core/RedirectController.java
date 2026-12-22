package com.wikantik.pressroom.ui.controllers.core;

import com.wikantik.pressroom.ui.controllers.BaseController;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import com.wikantik.pressroom.ui.core.security.LocalSignOut;
import com.wikantik.pressroom.ui.core.security.sso.SsoPaths;
import com.wikantik.pressroom.ui.core.security.sso.SsoSignOut;
import com.wikantik.pressroom.ui.core.security.sso.StoredSignIn;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;


/**
 * Handles simple redirect actions that had no Struts action class —
 * they were just result mappings to JSP pages -- and signing out.
 */
@Controller
@RequestMapping("/pressroom-ui")
public class RedirectController extends BaseController {

    private final ObjectProvider<SsoSignOut> providers;

    /** @param providers knows where to sign out besides here; there is none with single sign-on off */
    public RedirectController(ObjectProvider<SsoSignOut> providers) {
        this.providers = providers;
    }

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.PUBLIC;
    }

    @GetMapping("/login-redirect.rol")
    public String loginRedirect() {
        return "forward:/pressroom-ui/login-redirect.jsp";
    }

    @GetMapping("/home.rol")
    public String home() {
        return "redirect:/";
    }

    /**
     * Signs out here first, whatever becomes of the rest, and then at the providers the session used.
     *
     * <p>It ends on the login page, not the site root: the root forwards to setup.rol when no frontpage weblog
     * is configured, and that needs the admin authority, so signing out would lead through a 403.
     */
    @GetMapping("/logout.rol")
    @SuppressFBWarnings(
            value = "UNVALIDATED_REDIRECT",
            justification = "The target is the login page under the context path. SsoSignOut.begin "
                    + "has the others.")
    public void logout(HttpServletRequest request, HttpServletResponse response) throws IOException {
        HttpSession session = request.getSession(false);
        SsoSignOut provider = providers.getIfAvailable();
        List<String> addresses = provider == null ? List.of() : provider.addresses(StoredSignIn.of(session), session);
        LocalSignOut.end(request, response);
        if (addresses.isEmpty()) {
            response.sendRedirect(request.getContextPath() + SsoPaths.LOGIN_PAGE);
        } else {
            provider.begin(request, response, addresses);
        }
    }

    /**
     * Landing page for authorization failures.
     *
     * <p>PressroomHandlerInterceptor redirects here whenever a request fails a
     * permission check, which includes the very common case of hitting an
     * /authoring/ route without a resolvable {@code weblog} parameter. The target
     * previously had no handler and no {@code .rol} suffix, so the DispatcherServlet
     * never saw it and every denial produced a bare 404 instead of the
     * denied page that has existed all along.
     *
     * <p>Returns the {@code .denied} view name -- resolved by
     * {@link com.wikantik.pressroom.ui.controllers.PressroomViewResolver}
     * to the {@code .tiles-errorpage} layout with {@code denied.jsp} as its
     * content -- rather than forwarding to the raw JSP fragment directly.
     * The raw forward used to skip that layout entirely, serving denied.jsp
     * with no head/banner/footer chrome and no design-system CSS at all.
     */
    @GetMapping("/access-denied.rol")
    public String accessDenied(Model model) {
        // The errorpage layout falls back to the generic `error` key when no
        // pageTitle is set, which put "Error" in the tab for what is really a
        // permission answer. Base-bundle-only key on purpose: every locale
        // falls back to it, so the title can never disagree in language with
        // denied.jsp's deliberately hardcoded English body.
        model.addAttribute("pageTitle", "denied.title");
        return ".denied";
    }
}
