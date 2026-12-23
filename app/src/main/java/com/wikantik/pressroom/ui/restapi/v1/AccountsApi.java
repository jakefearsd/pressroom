package com.wikantik.pressroom.ui.restapi.v1;

import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.pojos.ApiToken;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.pojos.Weblog;
import com.wikantik.pressroom.pojos.WeblogPermission;
import com.wikantik.pressroom.ui.controllers.Memberships;
import com.wikantik.pressroom.ui.controllers.SecurityRequirements;
import com.wikantik.pressroom.ui.controllers.UISecurityEnforced;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections.Kind;
import com.wikantik.pressroom.ui.restapi.auth.AdminScoped;
import com.wikantik.pressroom.ui.restapi.auth.SessionOnly;
import com.wikantik.pressroom.ui.restapi.dto.AccountDtos;
import com.wikantik.pressroom.ui.restapi.dto.MetaDtos;
import com.wikantik.pressroom.ui.restapi.dto.TokenDtos;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What accounts exist, how each gets in and what it can do: the Users screen's one read. Session only (SA-18), as the
 * token list is: it names every way into the site. A fixed number of queries whatever the number of accounts, and any
 * of them failing fails the read: a list with a sign-in or a token missing would say an account can do less than it can.
 */
@Tag(name = "Accounts", description = "Every account with its sign-ins, memberships and live tokens (session only: the "
        + "admin app, never a token).")
@RestController
@RequestMapping("/v1/admin/accounts")
@AdminScoped
@SessionOnly
public class AccountsApi extends BaseApiController implements UISecurityEnforced {

    private final SsoConnections connections;

    /** @param connections which sign-ins each account holds */
    public AccountsApi(SsoConnections connections) {
        this.connections = connections;
    }

    @Operation(operationId = "accountsList", summary = "Every account, how it signs in and what it can do "
            + "(session only).")
    @GetMapping("")
    public AccountDtos.AccountList list() throws WebloggerException {
        UserManager users = weblogger.getUserManager();
        List<User> accounts = users.getAccounts(null, null);
        Map<String, List<String>> roles = users.getRolesByUserName();
        Map<String, List<WeblogPermission>> memberships = users.getMembershipsByUserName();
        Map<String, Set<Kind>> signIns = connections.connectedKinds(accounts);
        Map<String, List<ApiToken>> live = byOwner(weblogger.getApiTokenManager().getAllTokens(false));
        Map<String, List<ApiToken>> ever = byOwner(weblogger.getApiTokenManager().getAllTokens(true));
        Map<String, Weblog> weblogs = new HashMap<>();
        for (Weblog weblog : weblogger.getWeblogManager().getWeblogs(null, null, null, null, 0, -1)) {
            weblogs.put(weblog.getHandle(), weblog);
        }

        List<AccountDtos.AccountOverview> items = new ArrayList<>();
        for (User account : accounts) {
            items.add(AccountDtos.toView(account, roles.getOrDefault(account.getUserName(), List.of()),
                    signIns.getOrDefault(account.getId(), Set.of()),
                    account.isAgent() ? lastUse(ever.getOrDefault(account.getId(), List.of())) : account.getLastLogin(),
                    view(memberships.getOrDefault(account.getUserName(), List.of()), weblogs),
                    live.getOrDefault(account.getId(), List.of()).stream().map(TokenDtos::toView).toList()));
        }
        return new AccountDtos.AccountList(items, Objects.toString(connections.label(Kind.PUBLIC), ""),
                connections.isConfigured(Kind.STAFF));
    }

    private static Map<String, List<ApiToken>> byOwner(List<ApiToken> tokens) {
        Map<String, List<ApiToken>> owned = new HashMap<>();
        for (ApiToken token : tokens) {
            owned.computeIfAbsent(token.getUser().getId(), id -> new ArrayList<>()).add(token);
        }
        return owned;
    }

    /** By handle; a role whose weblog is gone is left out, as {@link Memberships#of} leaves it out. */
    private static List<MetaDtos.WeblogMembership> view(List<WeblogPermission> held, Map<String, Weblog> weblogs) {
        return held.stream().filter(permission -> weblogs.containsKey(permission.getObjectId()))
                .map(permission -> new MetaDtos.WeblogMembership(permission.getObjectId(),
                        Objects.toString(weblogs.get(permission.getObjectId()).getName(), ""),
                        Memberships.strongestLevel(permission)))
                .sorted(Comparator.comparing(MetaDtos.WeblogMembership::handle)).toList();
    }

    private static Date lastUse(List<ApiToken> tokens) {
        return tokens.stream().map(ApiToken::getLastUsedAt).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
    }

    @Override
    public SecurityRequirements securityRequirements() {
        return SecurityRequirements.GLOBAL_ADMIN;
    }
}
