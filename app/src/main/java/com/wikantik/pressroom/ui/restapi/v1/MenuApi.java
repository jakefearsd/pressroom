package com.wikantik.pressroom.ui.restapi.v1;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.GlobalPermission;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.controllers.MenuRules;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.FieldErrors;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.ui.restapi.auth.AdminScoped;
import com.wikantik.pressroom.ui.restapi.dto.MenuDtos;
import com.wikantik.pressroom.util.cache.CacheManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A weblog's menu, read and replaced whole (spec
 * 2026-11-28-sites-from-pages-design, Phase 1, "The menu"). The menu sits
 * with the blog's settings, so this declares what {@link WeblogSettingsApi}
 * declares: {@code WeblogPermission.ADMIN} on the {@code {handle}} weblog,
 * with {@code GlobalPermission.LOGIN}, and an {@code ADMIN}-role token
 * ({@code @AdminScoped}), for the read too. {@code PressroomHandlerInterceptor}
 * answers a weblog the caller holds no role on, one a token is pinned away
 * from and the site space 404.
 *
 * <p>{@code PUT} judges every item with {@link MenuRules} and reports each
 * broken rule on its item's index ({@code items[2].url}); nothing is stored
 * unless all pass. A stored menu moves the weblog's {@code lastModified}
 * ({@code WeblogMenuManager.replaceMenu}), so rendered pages expire.
 */
@Tag(name = "Weblog menu", description = "A weblog's menu, for its owner.")
@RestController
@RequestMapping("/v1/weblogs/{handle}/menu")
@AdminScoped
public class MenuApi extends BaseApiController implements UISecurityEnforced {

    @Operation(operationId = "menuGet", summary = "The weblog's menu, in order; no items when it has none.")
    @GetMapping("")
    public MenuDtos.Menu get(HttpServletRequest request) throws WebloggerException {
        return MenuDtos.toView(weblogger.getWeblogMenuManager().getMenu(requireActionWeblog(request)));
    }

    @Operation(operationId = "menuReplace",
            summary = "Replace the weblog's whole menu; an empty list removes it. Answers the stored menu.")
    @PutMapping("")
    public MenuDtos.Menu replace(HttpServletRequest request, @RequestBody MenuDtos.Menu body)
            throws WebloggerException {
        Weblog weblog = requireActionWeblog(request);
        if (body.items() == null) {
            throw ApiException.problemOnField(MenuRules.ITEMS, ProblemCode.FIELD_REQUIRED, MenuRules.ITEMS);
        }
        List<MenuRules.ItemError> broken = MenuRules.check(weblog, body.items(), weblogger.getWeblogPageManager(),
                weblogger.getWeblogEntryManager().getWeblogCategories(weblog));
        FieldErrors errors = new FieldErrors();
        for (MenuRules.ItemError error : broken) {
            errors.add(error.path(), error.code(), error.args().toArray(String[]::new));
        }
        errors.throwIfAny();

        weblogger.getWeblogMenuManager().replaceMenu(weblog, MenuRules.rows(body.items()));
        weblogger.flush();
        CacheManager.invalidate(weblog);
        return MenuDtos.toView(weblogger.getWeblogMenuManager().getMenu(weblog));
    }

    @Override
    public boolean isUserRequired() {
        return true;
    }

    @Override
    public boolean isWeblogRequired() {
        return true;
    }

    @Override
    public List<String> requiredWeblogPermissionActions() {
        return List.of(WeblogPermission.ADMIN);
    }

    @Override
    public List<String> requiredGlobalPermissionActions() {
        return List.of(GlobalPermission.LOGIN);
    }
}
