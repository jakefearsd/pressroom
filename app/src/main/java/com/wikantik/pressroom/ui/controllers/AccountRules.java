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

package com.wikantik.pressroom.ui.controllers;

import java.util.List;
import java.util.Locale;

import org.apache.commons.lang3.CharSetUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.validator.routines.EmailValidator;
import com.wikantik.pressroom.WebloggerException;
import com.wikantik.pressroom.business.UserManager;
import com.wikantik.pressroom.config.WebloggerConfig;
import com.wikantik.pressroom.ui.controllers.util.LocaleAndTimeZoneChoices;
import com.wikantik.pressroom.ui.restapi.ProblemCode;

/**
 * The rules for an account's identity, in one place for every surface that
 * creates or changes one (spec 2026-11-20-jsp-rules-and-view-models-design): the new-person and edit-person screens and the new-agent screen (the admin
 * app's, once JSP controllers) and {@code POST/PATCH
 * /api/v1/admin/users} ({@code AdminApi}). Each rule takes the value as its
 * surface has already shaped it (the API trims and defaults; the screens pass
 * what was typed) and answers a {@link RuleViolation}, or null when the value
 * passes. A field the screens and the API both have is named as the API names
 * it ({@link #USER_NAME}, {@link #EMAIL}, {@link #SCREEN_NAME}).
 */
public final class AccountRules {

    /** The characters a user name may hold when {@code username.allowedChars} is unset. */
    public static final String DEFAULT_ALLOWED_CHARS = "A-Za-z0-9";

    public static final String USER_NAME = "userName";
    public static final String EMAIL = "emailAddress";
    public static final String SCREEN_NAME = "screenName";
    public static final String FULL_NAME = "fullName";
    public static final String LOCALE = "locale";
    public static final String TIME_ZONE = "timeZone";

    /** What an address is for, which decides whether none at all will do, and the API's code. */
    public enum EmailUse {
        /** A new person's address: there must be one ({@code user.emailRequired}). */
        REQUIRED,
        /** An address sent to replace the stored one: it must be one ({@code user.emailInvalid}). */
        REPLACEMENT,
        /** A new agent's address: none is fine, the store fills one in ({@code user.emailInvalid}). */
        OPTIONAL
    }

    private AccountRules() {
    }

    /**
     * The username's shape, for a new account: present, at most
     * {@link ColumnWidths#USERNAME} characters, and inside {@code username.allowedChars}
     * (letters and digits when the property is blank). Judged in that order,
     * so the first broken one is the answer. Whether it is taken is
     * {@link #userNameTaken}.
     */
    public static RuleViolation userNameProblem(String userName) {
        if (StringUtils.isEmpty(userName)) {
            return RuleViolation.invalid(USER_NAME, "error.add.user.missingUserName", List.of(),
                    ProblemCode.FIELD_REQUIRED, USER_NAME);
        }
        if (userName.length() > ColumnWidths.USERNAME) {
            return RuleViolation.invalid(USER_NAME, "personForm.error.userNameTooLong", List.of(),
                    ProblemCode.FIELD_TOO_LONG, USER_NAME, Integer.toString(ColumnWidths.USERNAME));
        }
        String allowed = WebloggerConfig.getProperty("username.allowedChars");
        if (StringUtils.isBlank(allowed)) {
            allowed = DEFAULT_ALLOWED_CHARS;
        }
        if (!CharSetUtils.keep(userName, allowed).equals(userName)) {
            return RuleViolation.invalid(USER_NAME, "error.add.user.badUserName", List.of(),
                    ProblemCode.USER_NAME_CHARACTERS);
        }
        return null;
    }

    /**
     * Whether {@code userName} is taken by an account in any enabled state,
     * as written or in lower case (the store refuses a name whose lower-case
     * form exists: {@code JPAUserManagerImpl.addUser}/{@code addAgent}): a
     * conflict, or null. A lookup that fails throws, so the caller refuses;
     * the API answers it as its opaque 500.
     */
    public static RuleViolation userNameTaken(String userName, UserManager users) throws WebloggerException {
        boolean taken = users.getUserByUserName(userName, null) != null
                || users.getUserByUserName(userName.toLowerCase(Locale.ROOT), null) != null;
        return taken ? RuleViolation.conflict(USER_NAME, "error.add.user.userNameInUse", List.of(),
                ProblemCode.USER_NAME_IN_USE, userName) : null;
    }

    /**
     * A new account's username, as the create screens judge it: its shape,
     * then whether it is taken. Screens only; the API uses {@link #userNameTaken}.
     * A taken-check that cannot run throws, so the screen refuses the create
     * ({@code generic.error.check.logs}, page level): a check that could not
     * run is not a check that passed.
     */
    public static RuleViolation newUserNameProblem(String userName, UserManager users) throws WebloggerException {
        RuleViolation shape = userNameProblem(userName);
        return shape != null ? shape : userNameTaken(userName, users);
    }

    /**
     * An email address, judged trimmed by commons {@link EmailValidator} (which
     * knows the top-level domains), then held to {@link ColumnWidths#USER_EMAIL_ADDRESS}. An
     * {@link EmailUse#OPTIONAL} address may be absent or blank.
     */
    public static RuleViolation emailProblem(String email, EmailUse use) {
        String trimmed = StringUtils.trimToEmpty(email);
        if (use == EmailUse.OPTIONAL && trimmed.isEmpty()) {
            return null;
        }
        if (!EmailValidator.getInstance().isValid(trimmed)) {
            return RuleViolation.invalid(EMAIL, "personForm.error.email", List.of(),
                    use == EmailUse.REQUIRED ? ProblemCode.USER_EMAIL_REQUIRED : ProblemCode.USER_EMAIL_INVALID);
        }
        if (trimmed.length() > ColumnWidths.USER_EMAIL_ADDRESS) {
            return RuleViolation.invalid(EMAIL, "personForm.error.emailTooLong", List.of(),
                    ProblemCode.FIELD_TOO_LONG, EMAIL, Integer.toString(ColumnWidths.USER_EMAIL_ADDRESS));
        }
        return null;
    }

    /**
     * A screen name, after the surface's own defaulting (the API stands the
     * username in for one it was not sent): not blank, and at most
     * {@link ColumnWidths#SCREEN_NAME} characters as given.
     */
    public static RuleViolation screenNameProblem(String screenName) {
        if (StringUtils.isBlank(screenName)) {
            return RuleViolation.invalid(SCREEN_NAME, "personForm.error.screenName", List.of(),
                    ProblemCode.FIELD_BLANK, SCREEN_NAME);
        }
        if (screenName.length() > ColumnWidths.SCREEN_NAME) {
            return RuleViolation.invalid(SCREEN_NAME, "personForm.error.screenNameTooLong", List.of(),
                    ProblemCode.FIELD_TOO_LONG, SCREEN_NAME, Integer.toString(ColumnWidths.SCREEN_NAME));
        }
        return null;
    }

    /** A full name: not blank, and at most {@link ColumnWidths#FULL_NAME} characters as given. */
    public static RuleViolation fullNameProblem(String fullName) {
        if (StringUtils.isBlank(fullName)) {
            return RuleViolation.invalid(FULL_NAME, "personForm.error.fullName", List.of(),
                    ProblemCode.FIELD_BLANK, FULL_NAME);
        }
        if (fullName.length() > ColumnWidths.FULL_NAME) {
            return RuleViolation.invalid(FULL_NAME, "personForm.error.fullNameTooLong", List.of(),
                    ProblemCode.FIELD_TOO_LONG, FULL_NAME, Integer.toString(ColumnWidths.FULL_NAME));
        }
        return null;
    }

    /** A locale the settings form offers, as the weblog rules judge one ({@code locale.invalid}), or null. */
    public static RuleViolation localeProblem(String locale) {
        return LocaleAndTimeZoneChoices.offersLocale(locale) ? null : RuleViolation.invalid(LOCALE, "websiteSettings.locale.invalid", List.of(),
                ProblemCode.LOCALE_INVALID);
    }

    /** A time zone id the settings form offers ({@code timeZone.invalid}), or null. */
    public static RuleViolation timeZoneProblem(String timeZone) {
        return LocaleAndTimeZoneChoices.offersTimeZone(timeZone) ? null
                : RuleViolation.invalid(TIME_ZONE, "websiteSettings.timeZone.invalid", List.of(),
                        ProblemCode.TIME_ZONE_INVALID);
    }

    /**
     * The message key refusing a password a person is given, or null: none
     * at all when one is {@code required} (a new person who is not emailed a
     * set-password link), and under {@link PasswordRules#MIN_LENGTH} whenever
     * one is typed. See {@link #passwordViolation} for the same rule keyed for the API.
     */
    public static String passwordProblem(String password, boolean required) {
        RuleViolation violation = passwordViolation("password", password, required);
        return violation == null ? null : violation.messageKey();
    }

    /**
     * {@link #passwordProblem} as a violation on {@code field}: {@code field.required} when one is
     * {@code required} and none is typed, {@code password.tooShort} under the floor. The one rule for the
     * person screens, the profile page and the session-only API routes that take a typed password.
     */
    public static RuleViolation passwordViolation(String field, String password, boolean required) {
        if (StringUtils.isEmpty(password)) {
            return required ? RuleViolation.invalid(field, "error.add.user.missingPassword", List.of(),
                    ProblemCode.FIELD_REQUIRED, field) : null;
        }
        return PasswordRules.isLongEnough(password) ? null
                : RuleViolation.invalid(field, "personForm.error.passwordTooShort", List.of(),
                        ProblemCode.PASSWORD_TOO_SHORT, Integer.toString(PasswordRules.MIN_LENGTH));
    }

    /**
     * The person screen's rule that a single-sign-on account must never hold admin (a compromised
     * provider account would otherwise be an admin account), as a violation on {@code administrator}.
     */
    public static RuleViolation ssoAdminProblem() {
        return RuleViolation.invalid("administrator", "userAdmin.error.ssoAdmin", List.of(),
                ProblemCode.USER_SSO_ADMIN);
    }

    /**
     * What an administrator may not do to their own account: disable it, or remove their own admin role.
     * Either locks them out, and since only an enabled admin reaches the admin screens, refusing it is also
     * what keeps the site from losing its last enabled admin. {@code disabling} is the request leaving the
     * account not enabled; {@code droppingOwnAdmin} that it unticks the admin role the account holds. Judged
     * before anything is applied; empty when the actor is not the account.
     */
    public static List<RuleViolation> selfLockoutProblems(boolean disabling, boolean droppingOwnAdmin) {
        List<RuleViolation> problems = new java.util.ArrayList<>();
        if (disabling) {
            problems.add(RuleViolation.conflict("enabled", "userAdmin.error.cantDisableSelf", List.of(),
                    ProblemCode.USER_CANT_DISABLE_SELF));
        }
        if (droppingOwnAdmin) {
            problems.add(RuleViolation.conflict("administrator", "userAdmin.cantChangeOwnRole", List.of(),
                    ProblemCode.USER_CANT_CHANGE_OWN_ROLE));
        }
        return problems;
    }
}
