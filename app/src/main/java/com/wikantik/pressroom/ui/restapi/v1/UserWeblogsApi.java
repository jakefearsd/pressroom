package com.wikantik.pressroom.ui.restapi.v1;

import io.swagger.v3.oas.annotations.Operation;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.controllers.Memberships;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.restapi.ApiException;
import com.wikantik.pressroom.ui.restapi.FieldErrors;
import com.wikantik.pressroom.ui.restapi.ProblemCode;
import com.wikantik.pressroom.ui.restapi.auth.AdminScoped;
import com.wikantik.pressroom.ui.restapi.auth.SessionOnly;
import com.wikantik.pressroom.ui.restapi.dto.AdminDtos;
import com.wikantik.pressroom.ui.restapi.dto.MetaDtos;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An account's memberships, written from its person or agent page (the whole table at once) and from the Users
 * screen's Weblogs tab (taking weblogs over). All {@code @SessionOnly} (SA-18): a role granted to another account is
 * lasting access that revoking a token does not remove. The rules are {@link Memberships}', the ones the Members page
 * applies. The list is {@code AdminApi}'s, token-safe.
 */
@Tag(name = "User memberships", description = "Granting, changing and removing an account's roles on weblogs "
        + "(session only: the admin app, never a token).")
@RestController
@RequestMapping("/v1/admin/users/{userName}/weblogs")
@AdminScoped
public class UserWeblogsApi extends BaseApiController implements UISecurityEnforced {

    /** The level that is none: takes the account off the weblog. */
    private static final String NONE = "NONE";
    /** What may become of a weblog's other administrators. */
    private static final Set<String> OTHERS = Set.of("KEEP", "AUTHOR", "REMOVE");

    /**
     * The account's page saves its whole table at once: every change is judged before any is written, so a refusal
     * changes nothing. The rules are the Members page's, except the one against changing one's own role.
     */
    @Operation(operationId = "userWeblogsChangeAll", summary = "Set the levels an account holds on several weblogs, "
            + "all or none of them (session only).")
    @SessionOnly
    @PatchMapping("")
    public AdminDtos.UserWeblogsPage changeAll(HttpServletRequest request, @PathVariable("userName") String userName,
            @RequestBody AdminDtos.UserWeblogsPatch body) throws WebloggerException {
        User account = requireAccount(userName);
        User actor = requireAuthenticatedUser(request);
        if (body.changes() == null || body.changes().isEmpty()) {
            throw ApiException.problemOnField("changes", ProblemCode.FIELD_REQUIRED, "changes");
        }
        UserManager users = weblogger.getUserManager();
        Map<Weblog, String> levels = levelsOf(body.changes());
        requireMayGainAny(users, account, levels);
        requireAnAdminLeft(users, account, levels);
        for (Map.Entry<Weblog, String> change : levels.entrySet()) {
            Memberships.bring(users, change.getKey(), actor, account, change.getValue());
        }
        weblogger.flush();
        return memberships(account);
    }

    /**
     * Puts weblogs in one person's hands without a visit to each: they become its administrator, and the other
     * administrators stay, become authors or leave. All or nothing. An agent or a disabled account may not: nobody
     * could sign in to run the weblog.
     */
    @Operation(operationId = "userWeblogsTakeOver", summary = "Make a person the administrator of several weblogs "
            + "(session only).")
    @SessionOnly
    @PostMapping("/take-over")
    public AdminDtos.UserWeblogsPage takeOver(HttpServletRequest request, @PathVariable("userName") String userName,
            @RequestBody AdminDtos.WeblogTakeOver body) throws WebloggerException {
        User account = requireAccount(userName);
        User actor = requireAuthenticatedUser(request);
        if (account.isAgent()) {
            throw ApiException.problem(ProblemCode.MEMBER_AGENT_TAKES_OVER);
        }
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw ApiException.problem(ProblemCode.MEMBER_USER_UNKNOWN);
        }
        FieldErrors errors = new FieldErrors();
        if (body.handles() == null || body.handles().isEmpty()) {
            errors.add("handles", ProblemCode.FIELD_REQUIRED, "handles");
        }
        if (body.others() == null || !OTHERS.contains(body.others())) {
            errors.add("others", ProblemCode.PARAMETER_INVALID_VALUE, "others");
        }
        Map<Weblog, String> levels = new LinkedHashMap<>();
        for (String handle : body.handles() == null ? List.<String>of() : body.handles()) {
            Weblog weblog = weblogFor(handle);
            if (weblog == null) {
                errors.add("handles", ProblemCode.USER_WEBLOG_UNKNOWN);
            } else {
                levels.put(weblog, WeblogPermission.ADMIN);
            }
        }
        errors.throwIfAny();
        UserManager users = weblogger.getUserManager();
        requireMayGainAny(users, account, levels);
        String others = switch (body.others()) {
            case "AUTHOR" -> WeblogPermission.POST;
            case "REMOVE" -> Memberships.REMOVE;
            default -> null;
        };
        for (Weblog weblog : levels.keySet()) {
            Memberships.takeOver(users, weblog, actor, account, others);
        }
        weblogger.flush();
        return memberships(account);
    }

    /** The level asked for on each weblog; any one that names no weblog or no level refuses them all. */
    private Map<Weblog, String> levelsOf(List<AdminDtos.UserWeblogLevel> changes) throws WebloggerException {
        FieldErrors errors = new FieldErrors();
        Map<Weblog, String> levels = new LinkedHashMap<>();
        for (AdminDtos.UserWeblogLevel change : changes) {
            Weblog weblog = change == null ? null : weblogFor(change.handle());
            String level = change == null ? null
                    : NONE.equals(change.permission()) ? Memberships.REMOVE : Memberships.actionFor(change.permission());
            if (weblog == null) {
                errors.add("changes", ProblemCode.USER_WEBLOG_UNKNOWN);
            } else if (level == null) {
                errors.add("changes", ProblemCode.MEMBER_LEVEL_INVALID);
            } else {
                levels.put(weblog, level);
            }
        }
        errors.throwIfAny();
        return levels;
    }

    /** Refuses changes that would take the last administrator from a weblog, naming each such weblog. */
    private static void requireAnAdminLeft(UserManager users, User account, Map<Weblog, String> levels)
            throws WebloggerException {
        List<String> orphaned = new ArrayList<>();
        for (Map.Entry<Weblog, String> change : levels.entrySet()) {
            WeblogPermission current = users.getWeblogPermission(change.getKey(), account);
            if (current != null && Memberships.leavesNoAdmin(users, change.getKey(), current, change.getValue())) {
                orphaned.add(change.getKey().getHandle());
            }
        }
        if (!orphaned.isEmpty()) {
            throw ApiException.problem(ProblemCode.MEMBER_LAST_ADMIN_OF, String.join(", ", orphaned));
        }
    }

    /** For changes that give the account a role it lacks: a reader holds none, and with group blogging off nobody is new. */
    private static void requireMayGainAny(UserManager users, User account, Map<Weblog, String> levels)
            throws WebloggerException {
        boolean gains = false;
        for (Map.Entry<Weblog, String> change : levels.entrySet()) {
            gains |= !Memberships.REMOVE.equals(change.getValue())
                    && users.getWeblogPermission(change.getKey(), account) == null;
        }
        if (gains && !Memberships.mayHold(users, account)) {
            throw ApiException.problem(ProblemCode.MEMBER_READER_ACCOUNT);
        }
        if (gains && Memberships.groupBloggingOff()) {
            throw ApiException.problem(ProblemCode.MEMBER_GROUP_BLOGGING_OFF);
        }
    }

    /** What the account holds now, as the list route answers. */
    private AdminDtos.UserWeblogsPage memberships(User account) throws WebloggerException {
        return new AdminDtos.UserWeblogsPage(Memberships.of(weblogger, account).stream()
                .map(row -> new MetaDtos.WeblogMembership(row.handle(), row.name(), row.level())).toList());
    }

    /**
     * The weblog a membership names, or null for none. The site space answers null too: it holds no
     * permission rows and must never gain one, which would list it among that person's blogs.
     */
    private Weblog weblogFor(String handle) throws WebloggerException {
        Weblog weblog = StringUtils.isBlank(handle)
                ? null : weblogger.getWeblogManager().getWeblogByHandle(handle, null);
        return weblog == null || weblog.isSiteSpace() ? null : weblog;
    }

    /** The account named, in any enabled state; none is a 404. */
    private User requireAccount(String userName) throws WebloggerException {
        User account = StringUtils.isBlank(userName) ? null
                : weblogger.getUserManager().getUserByUserName(userName, null);
        if (account == null) {
            throw ApiException.problem(ProblemCode.USER_NOT_FOUND);
        }
        return account;
    }

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.GLOBAL_ADMIN;
    }

}
