package com.wikantik.pressroom.ui.restapi.v1;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Comparator;
import java.util.List;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.controllers.WeblogSettingsRules;
import com.wikantik.pressroom.ui.restapi.auth.AdminScoped;
import com.wikantik.pressroom.ui.restapi.dto.RelatedPostDtos;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The blogs a weblog may name as related: what its settings form offers, so an owner can learn the handles
 * to send as {@code relatedBlogs} on {@code PATCH /v1/weblogs/{handle}} (spec 2026-12-17-related-blogs,
 * "Declaring related blogs"). Read only. A blog is offered exactly when the save would accept it
 * ({@link WeblogSettingsRules#mayNameAsRelated}), so a hidden or unlisted blog is never named here; the
 * public site already shows the names of the blogs it lists.
 *
 * <p>The settings page's permission, {@code WeblogPermission.ADMIN} on the weblog, with an
 * {@code ADMIN}-role token ({@code @AdminScoped}), as {@link RelatedPostsApi}. A caller with no role on the
 * weblog gets 404 from {@code PressroomHandlerInterceptor}. Its own controller because declarations and
 * tags are per class.
 */
@Tag(name = "Related blogs", description = "The site's blogs a weblog's owner may name as related.")
@RestController
@RequestMapping("/v1/weblogs/{handle}/related-blogs")
@AdminScoped
public class RelatedBlogsApi extends BaseApiController implements UISecurityEnforced {

    @Operation(operationId = "relatedBlogsListCandidates", summary = "The blogs this weblog may name as related.",
            description = "Every public, listed blog of the site other than this one, by name ignoring case, then "
                    + "handle: the handles relatedBlogs on PATCH accepts. A blog listed earlier and hidden or "
                    + "unlisted since is not offered, though it may still be sent back while it stays listed.")
    @GetMapping("/candidates")
    public List<RelatedPostDtos.RelatedBlogCandidate> candidates(HttpServletRequest request)
            throws WebloggerException {
        Weblog weblog = requireActionWeblog(request);
        return weblogger.getWeblogManager().getWeblogs(null, null, null, null, 0, -1).stream()
                .filter(other -> WeblogSettingsRules.mayNameAsRelated(weblog, other))
                .sorted(Comparator.comparing(Weblog::getName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Weblog::getHandle))
                .map(other -> new RelatedPostDtos.RelatedBlogCandidate(other.getHandle(), other.getName()))
                .toList();
    }

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.WEBLOG_ADMIN;
    }
}
