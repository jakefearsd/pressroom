package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.ui.controllers.ActionRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.WeblogEntryManager;
import com.wikantik.pressroom.business.related.RelatedPostsManager;
import com.wikantik.pressroom.business.related.StoredPick;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogEntry;
import com.wikantik.pressroom.ui.controllers.ContributorRules;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.restapi.Paging;
import com.wikantik.pressroom.ui.restapi.auth.AdminScoped;
import com.wikantik.pressroom.ui.restapi.auth.Caller;
import com.wikantik.pressroom.ui.restapi.dto.RelatedPostDtos;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The posts of related blogs picked for this weblog's posts, as stored by the last match (spec
 * 2026-12-17-related-blogs, "API and MCP"). Nobody approves a link, so this is how they are inspected.
 * Read only; the picks change when the background match runs.
 *
 * <p>The settings page's permission, {@code WeblogPermission.ADMIN} on the weblog, with an
 * {@code ADMIN}-role token ({@code @AdminScoped}): whoever may read the weblog's settings, which name
 * the related blogs. A caller with no role on the weblog gets 404 from {@code PressroomHandlerInterceptor}.
 * Its own controller because declarations are per class.
 */
@Tag(name = "Related posts", description = "The posts of related blogs picked to show under a weblog's posts, "
        + "for its owner.")
@RestController
@RequestMapping("/v1/weblogs/{handle}/related-posts")
@AdminScoped
public class RelatedPostsApi extends BaseApiController implements UISecurityEnforced {

    @Operation(operationId = "relatedPostsList", summary = "The posts of related blogs picked for this weblog's "
            + "posts.", description = "Each stored pick, newest post of this weblog first, then by position, with "
            + "the site's last match. A pick whose post is no longer public (unpublished, noindex, or its blog "
            + "hidden or unlisted), or whose blog this weblog no longer lists, is left out of the page, as pages leave "
            + "it out: all of them while this weblog does not show other blogs. total still counts them. "
            + "lastRun.error, why the last match failed, is the site's: only a site administrator reads it (with "
            + "a token, an ADMIN-role one); others see state FAILED alone.")
    @GetMapping("")
    public RelatedPostDtos.RelatedPostPage list(HttpServletRequest request,
            @Parameter(description = "How many picks to skip. Default 0.")
            @RequestParam(value = "offset", defaultValue = "0") int offset,
            @Parameter(description = "The page size: default 50, at most 200.")
            @RequestParam(value = "limit", defaultValue = "50") int limit) throws WebloggerException {
        Paging.requireRange(limit, offset);
        Weblog weblog = requireActionWeblog(request);
        int bounded = Math.min(limit, Paging.MAX_LIMIT);
        RelatedPostsManager related = weblogger.getRelatedPostsManager();
        List<StoredPick> picks = related.getPicks(weblog, offset, bounded);
        int total = related.countPicks(weblog);
        WeblogEntryManager entries = weblogger.getWeblogEntryManager();
        List<RelatedPostDtos.RelatedPost> items = new ArrayList<>();
        for (StoredPick pick : picks) {
            WeblogEntry entry = entries.getWeblogEntry(pick.entryId());
            WeblogEntry match = entries.getWeblogEntry(pick.matchId());
            // Gone since the read, no longer public (another blog's draft is not this caller's to see), or no
            // longer shown by this weblog's pages: the pages' own rule.
            if (entry != null && RelatedPostsManager.mayShow(weblog, match)) {
                items.add(RelatedPostDtos.toView(pick, entry, match, weblogger.getUrlStrategy()
                        .getWeblogEntryURL(match.getWebsite(), null, match.getAnchor(), true)));
            }
        }
        return new RelatedPostDtos.RelatedPostPage(items, offset, bounded, offset + picks.size() < total, total,
                RelatedPostDtos.toView(related.getLastRun(), mayReadFailure(request)));
    }

    /**
     * Whether the caller may read why the last match failed: the run is the site's and its reason may carry
     * the scorer's or the database's internals, so only a site admin, and with a token only an
     * {@code ADMIN}-role one ({@link Caller#mayReadSettingsFields()}). A check that cannot be answered is a
     * denial.
     */
    private boolean mayReadFailure(HttpServletRequest request) {
        User user = ActionRequest.userOf(request);
        return user != null
                && Caller.current().mayReadSettingsFields()
                && ContributorRules.isSiteAdmin(weblogger.getUserManager(), user);
    }

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.WEBLOG_ADMIN;
    }
}
