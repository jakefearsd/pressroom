package com.wikantik.pressroom.ui.restapi.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import com.wikantik.pressroom.pojos.User;
import com.wikantik.pressroom.ui.controllers.AccountRoles;
import com.wikantik.pressroom.ui.core.security.sso.SsoConnections;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;

/** The accounts screen's view: every account with how it gets in and what it can do. */
public final class AccountDtos {

    private AccountDtos() {
    }

    /** One account, with its sign-ins, its memberships and its live tokens. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AccountOverview(
            @Schema(description = "The account's user name.", requiredMode = Schema.RequiredMode.REQUIRED)
            String userName,
            @Schema(description = "The account's display name.")
            String screenName,
            @Schema(description = "The account's full name.")
            String fullName,
            @Schema(description = "The account's email address.")
            String emailAddress,
            @Schema(description = "PERSON or AGENT.", requiredMode = Schema.RequiredMode.REQUIRED)
            String kind,
            @Schema(description = "Whether the account may act at all.", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean enabled,
            @Schema(description = "Whether the account is a site administrator, who may manage every weblog.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean siteAdmin,
            @Schema(description = "Whether the account may write: hold a role on a weblog and create one. False for "
                    + "a reader.", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean writer,
            @Schema(description = "Whether the account has a password to sign in with.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean password,
            @Schema(description = "Whether the readers' provider sign-in opens this account.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean publicSignIn,
            @Schema(description = "Whether the staff sign-in is connected to this account.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean staffSignIn,
            @Schema(description = "When the account was made.")
            Instant created,
            @Schema(description = "A person's last sign-in; for an agent, its newest token use. Absent when it never "
                    + "was.")
            Instant lastActive,
            @Schema(description = "The weblogs the account holds a role on, by handle. A site administrator may "
                    + "manage the others too.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<MetaDtos.WeblogMembership> weblogs,
            @Schema(description = "The account's tokens that are neither revoked nor expired, newest first.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            List<TokenDtos.TokenView> tokens) {
    }

    /** Every account, by user name. */
    public record AccountList(
            @Schema(description = "Every account, by user name.", requiredMode = Schema.RequiredMode.REQUIRED)
            List<AccountOverview> items,
            @Schema(description = "What people call the readers' sign-in provider, for example Google.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            String publicSignInLabel,
            @Schema(description = "Whether this site has a staff sign-in at all.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean staffSignInConfigured) {
    }

    /**
     * An account as the overview shows it.
     *
     * @param roles      the names of the roles it holds
     * @param signIns    the providers' sign-ins it holds
     * @param lastActive when it was last used, or null
     */
    public static AccountOverview toView(User account, List<String> roles, Set<SsoConnections.Kind> signIns,
            Date lastActive, List<MetaDtos.WeblogMembership> weblogs, List<TokenDtos.TokenView> tokens) {
        return new AccountOverview(account.getUserName(), account.getScreenName(), account.getFullName(),
                account.getEmailAddress(), account.getKind().name(), Boolean.TRUE.equals(account.getEnabled()),
                roles.contains("admin"), roles.contains(AccountRoles.EDITOR), SsoConnections.hasPassword(account),
                signIns.contains(SsoConnections.Kind.PUBLIC), signIns.contains(SsoConnections.Kind.STAFF),
                instant(account.getDateCreated()), instant(lastActive), weblogs, tokens);
    }

    private static Instant instant(Date date) {
        return date == null ? null : date.toInstant();
    }
}
