/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  The ASF licenses this file to You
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

package com.wikantik.pressroom.it;

import com.codeborne.selenide.Selenide;
import com.codeborne.selenide.WebDriverRunner;
import com.wikantik.pressroom.it.support.AdminToken;
import com.wikantik.pressroom.it.support.BrowserHealth;
import com.wikantik.pressroom.it.support.KeycloakAdmin;
import com.wikantik.pressroom.it.support.KeycloakLoginPage;
import com.wikantik.pressroom.it.support.PressroomIT;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.codeborne.selenide.Condition.disabled;
import static com.codeborne.selenide.Condition.disappear;
import static com.codeborne.selenide.Condition.exactText;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Readers through one realm, administrators through another, both passing people on to a third that
 * stands in for Google: the packaged WAR, a real browser and a real Keycloak, set up as production is
 * (docs/dev/browser-its.md, "Keycloak"). The criteria are those of
 * docs/superpowers/specs/2026-12-22-two-realm-sign-in-design.md that a unit test cannot settle.
 *
 * <p>The people are this class's own, at google-it and in {@code seed-it-data.sql}; {@code X-it} there
 * is {@code tr_X} here. Each test signs in anew, because the browser forgets every cookie between tests.
 *
 * <p>What a session may do is asked over HTTP with the browser's own cookie ({@link #menu}): 200 for an
 * administrator, 403 for anybody signed in with less, and a redirect to log in for nobody.
 */
@ResourceLock(value = PressroomIT.GLOBAL_CONFIG, mode = ResourceAccessMode.READ)
class TwoRealmSignInIT extends PressroomIT {

    private static final String ACCOUNTS = "accounts-it";
    private static final String INTERNAL = "internal-it";
    private static final String GOOGLE = "google-it";

    private static final String START = "/pressroom-ui/sso/start";
    private static final String LOGIN = "/pressroom-ui/login.rol";
    private static final String LOCKED = "/pressroom-ui/admin-locked.rol";
    private static final String MENU = "/pressroom-ui/app/";
    private static final String PROFILE = "/pressroom-ui/app/profile";
    /** An administrator's page, with a query that must survive the way through the staff realm. */
    private static final String ADMIN_PAGE = "/pressroom-ui/app/admin/users?q=it_admin";
    private static final String BLOG = "/tr_weblog/";

    private static final String SEEDED_ENTRY = "it-entry-0000-0000-0000-000000000001";
    private static final String END_SESSION = "/protocol/openid-connect/logout";
    private static final int ADMINISTRATOR = 200;
    private static final int READER = 403;
    private static final int NOBODY = 302;

    /**
     * A token lifetime, in seconds, short enough to wait for. It holds for the whole realm, so it must also
     * leave another class that signs somebody in meanwhile the time to use its tokens.
     */
    private static final int SHORT_LIVED = 10;

    private static final Duration PATIENCE = Duration.ofSeconds(20);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final KeycloakLoginPage google = new KeycloakLoginPage();
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(PATIENCE).build();

    // ----------------------------------------------------------- criterion 1

    /**
     * Criterion 1: a reader known only by Google's own id, from before the realms, signs in through the
     * public realm and is the same account, though the address at Google is another one now; and again
     * after the address has changed once more, there and in the realm.
     */
    @Test
    void aReaderFromBeforeTheRealmsKeepsTheirAccount() throws Exception {
        signInWithKeycloak("before-it", contextPath() + "/");
        assertEquals("Bea of old", whoAmI(), "another account was signed in");
        assertEquals(List.of("tr_before"), accountsWith("before-it@example.com"));

        becomeAnotherBrowser();
        keycloak().changeEmail(GOOGLE, "before-it", "bea-moved@example.com");
        signInWithKeycloak("before-it", contextPath() + "/");
        assertEquals("Bea of old", whoAmI(), "a new address at Google made another account");

        becomeAnotherBrowser();
        keycloak().changeEmail(ACCOUNTS, "before-it", "bea-moved@example.com");
        signInWithKeycloak("before-it", contextPath() + "/");
        assertEquals("Bea of old", whoAmI(), "a new address in the realm made another account");
        assertEquals(List.of("tr_before"), accountsWith("bea-moved@example.com"));
        assertEquals(List.of(), accountsWith("before-it@example.com"));
    }

    // ----------------------------------------------------- connect and merge

    /**
     * An administrator who has been reading with a Google sign-in connects it from Profile: Google asks for
     * the password again although its session is open, the reader account goes into the main one with
     * what it saved, signing out ends the staff realm's session too, the password still works, and the sign-in
     * then finds the main account and unlocks it.
     */
    @Test
    void connectingFromProfileMergesTheReaderAccount() throws Exception {
        signInWithKeycloak("merge-it", contextPath() + "/");
        assertEquals(1, accountsWith("merge-it@example.com").size(), "the first sign-in makes one reader");
        assertEquals(200, save(SEEDED_ENTRY), "the reader could not save an entry");
        openPath("/pressroom-ui/logout.rol");
        assertAtLogin();

        signInAs("tr_merge", ADMIN_PASSWORD);
        openPath(PROFILE);
        $("#connectSignIn").shouldBe(visible).shouldHave(exactText("Connect staff sign-in"));
        $("#connectSignIn").shouldBe(disabled);
        $("#signInPassword").setValue(ADMIN_PASSWORD);
        awaitNewPageAfter(() -> $("#connectSignIn").click());
        google.confirmPassword("merge-it");

        assertEquals(contextPath() + PROFILE, currentPath());
        $("#messages").shouldHave(text("your reader account is now part of this one"));
        $("#disconnectSignIn").shouldBe(visible);
        assertEquals(List.of(), accountsWith("merge-it@example.com"), "the reader account is still there");
        assertEquals(List.of("tr_merge"), accountsWith("tr-merge@example.invalid"), "the main account's address moved");
        assertTrue(readerState("?entry=" + SEEDED_ENTRY).get("saved").asBoolean(), "the saved entry did not move");

        // Criterion 15 for a password session: connecting signed the browser in at the staff realm as well.
        assertEquals(1, keycloak().sessions(INTERNAL, "merge-it"), "connecting left no session to end");
        signOutFromTheMenu();
        assertAtLogin();
        assertEquals(0, keycloak().sessions(INTERNAL, "merge-it"), "signing out left the staff realm's session open");

        signInAs("tr_merge", ADMIN_PASSWORD);
        openPath(PROFILE);
        assertEquals(ADMINISTRATOR, menu(sessionCookie()), "the password stopped working");
        logout();

        signInWithKeycloak("merge-it", contextPath() + "/");
        assertEquals("Two realms merge", whoAmI(), "the sign-in does not find the main account");
        assertEquals(READER, menu(sessionCookie()), "a public sign-in opened the admin area");
        openPath(ADMIN_PAGE);
        assertOn(ADMIN_PAGE);
        assertEquals(ADMINISTRATOR, menu(sessionCookie()));
    }

    // ----------------------------------------------------------- criterion 7

    /**
     * Criterion 7: an administrator who signed in publicly has a reader's rights; opening an admin page
     * unlocks it with no page to answer and lands on that page, in a session with another id, and a
     * blog page is the same to the byte before and after. The second one is rendered anew ({@code skipCache}, which
     * counts for an unlocked session only): the page cache is keyed by username, and would hand back the first.
     */
    @Test
    void openingAnAdminPageUnlocksIt() throws Exception {
        signInWithKeycloak("owner-it", contextPath() + BLOG);
        String limited = sessionCookie();
        assertEquals(READER, menu(limited));
        assertEquals(401, get("/api/v1/me", limited).statusCode(), "the API took a limited session");
        String before = get(BLOG, limited).body();
        assertTrue(before.contains("Two realms owner"), "not a signed-in render: " + before);

        openPath(ADMIN_PAGE);

        assertOn(ADMIN_PAGE);
        $("a[data-username='it_admin']").shouldBe(visible);
        String unlocked = sessionCookie();
        assertNotEquals(limited, unlocked, "the session id survived the unlock");
        assertEquals(ADMINISTRATOR, menu(unlocked));
        assertEquals(before, get(BLOG + "?skipCache=true", unlocked).body(), "the blog page differs once unlocked");
    }

    // ----------------------------------------------------------- criterion 8

    /**
     * Criterion 8: another person known to the staff realm unlocks nothing. The page says so and stays;
     * trying again is refused again, once; and the reader is still signed in, as themselves.
     */
    @Test
    void anotherStaffPersonUnlocksNothing() throws Exception {
        signInWithKeycloak("owner-it", contextPath() + "/");
        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        google.signIn("other-it", KeycloakLoginPage.passwordOf("other-it"));
        assertLocked("did not confirm that you are the owner");

        clickAndAwaitNewPage($("#adminLockedTryAgain"));
        assertLocked("did not confirm that you are the owner");
        assertStillReading("Two realms owner");
    }

    /** Criterion 8: the staff identity is the account's, but the Google account behind it is not. */
    @Test
    void theRightStaffPersonWithAnotherGoogleAccountUnlocksNothing() throws Exception {
        signInWithKeycloak("stranger-it", contextPath() + "/");
        assertStillReading("Two realms othergoogle");
        assertUnlocksNothingAsOther("Two realms othergoogle");
    }

    /** Criterion 8: the Google account is the account's own, but the staff identity it leads to is not. */
    @Test
    void theRightGoogleAccountWithAnotherStaffIdentityUnlocksNothing() throws Exception {
        signInWithKeycloak("other-it", contextPath() + "/");
        assertStillReading("Two realms otherstaff");
        assertUnlocksNothingAsOther("Two realms otherstaff");
    }

    private void assertUnlocksNothingAsOther(String reader) throws Exception {
        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        google.signIn("other-it", KeycloakLoginPage.passwordOf("other-it"));
        assertLocked("did not confirm that you are the owner");
        assertStillReading(reader);
    }

    /** Criterion 8: an account with no staff identity is told so without a visit to the staff realm. */
    @Test
    void anUnconnectedAccountUnlocksNothing() throws Exception {
        signInWithKeycloak("unconnected-it", contextPath() + "/");
        whileUnreachable(INTERNAL, () -> openPath(ADMIN_PAGE));
        assertLocked("not connected to the staff sign-in");
        assertEquals(Map.of(), realmCookies(INTERNAL), "the browser has been at the staff realm");
        assertStillReading("Two realms unconnected");
    }

    /**
     * Criterion 8: a Google account the staff realm does not know is stopped there, on its own page, which
     * does not lead back. The reader is still signed in, and the right person can unlock after that.
     */
    @Test
    void aPersonTheStaffRealmDoesNotKnowUnlocksNothing() throws Exception {
        signInWithKeycloak("owner-it", contextPath() + "/");
        String session = sessionCookie();
        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        BrowserHealth.current().expectRefusal("/realms/" + INTERNAL + "/login-actions/first-broker-login");
        google.signIn("stranger-it", KeycloakLoginPage.passwordOf("stranger-it"));
        $("body").shouldHave(text("User stranger-it authenticated with identity provider google does not exist"));
        assertEquals(READER, menu(session));

        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        google.signIn("owner-it", KeycloakLoginPage.passwordOf("owner-it"));
        assertOn(ADMIN_PAGE);
        assertEquals(ADMINISTRATOR, menu(sessionCookie()));
    }

    /** Criterion 8: an account disabled while its unlock is under way is refused, and its session goes on as it was. */
    @Test
    void aDisabledAccountUnlocksNothing() throws Exception {
        signInWithKeycloak("leaver-it", contextPath() + "/");
        String session = sessionCookie();
        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        setEnabled("tr_leaver", false);
        try {
            int before = menu(session);
            google.signIn("leaver-it", KeycloakLoginPage.passwordOf("leaver-it"));
            assertLocked("did not confirm that you are the owner");
            assertEquals(session, sessionCookie(), "a refused unlock changed the session");
            assertEquals(before, menu(session), "a refused unlock changed what the session may do");
            assertNotEquals(ADMINISTRATOR, before);
        } finally {
            setEnabled("tr_leaver", true);
        }
        // Being disabled was all that stood in the way: the same person now unlocks it.
        openPath(ADMIN_PAGE);
        assertOn(ADMIN_PAGE);
        assertEquals(ADMINISTRATOR, menu(sessionCookie()));
    }

    // ------------------------------------------------------- two tabs, again

    /**
     * "Try again" after another tab has unlocked the session opens the admin page and starts nothing: the
     * session, and so the CSRF token its tabs hold, is the same.
     */
    @Test
    void tryAgainInOneTabKeepsWhatAnotherUnlocked() throws Exception {
        signInWithKeycloak("owner-it", contextPath() + "/");
        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        google.signIn("other-it", KeycloakLoginPage.passwordOf("other-it"));
        assertLocked("did not confirm that you are the owner");

        forgetRealm(GOOGLE);
        forgetRealm(INTERNAL);
        inAnotherTab(() -> {
            openPath(ADMIN_PAGE);
            google.signIn("owner-it", KeycloakLoginPage.passwordOf("owner-it"));
            assertOn(ADMIN_PAGE);
        });
        String unlocked = sessionCookie();
        assertEquals(ADMINISTRATOR, menu(unlocked));

        clickAndAwaitNewPage($("#adminLockedTryAgain"));
        assertOn(ADMIN_PAGE);
        assertEquals(unlocked, sessionCookie(), "trying again signed in anew");
    }

    /** Two tabs unlock at once: the later one wins, and the overtaken one spoils nothing when it comes back. */
    @Test
    void anOvertakenUnlockSpoilsNothing() throws Exception {
        signInWithKeycloak("owner-it", contextPath() + "/");
        forgetRealm(GOOGLE);
        openPath(ADMIN_PAGE);
        assertAtGoogle();
        String first = WebDriverRunner.url();

        inAnotherTab(() -> {
            openPath(PROFILE);
            $("#adminLockedHere").shouldBe(visible);
            clickAndAwaitNewPage($("#adminLockedHere"));
            google.signIn("owner-it", KeycloakLoginPage.passwordOf("owner-it"));
            assertOn(PROFILE);
        });
        String unlocked = sessionCookie();
        assertEquals(ADMINISTRATOR, menu(unlocked));

        // Google knows the person by now, so going on with the first tab answers its old request.
        Selenide.open(first);
        BrowserHealth.current().settle();
        assertEquals(contextPath() + "/", currentPath(), "the overtaken unlock ended at " + WebDriverRunner.url());
        assertEquals(ADMINISTRATOR, menu(unlocked), "the overtaken unlock spoiled the other");
        assertEquals(unlocked, sessionCookie());
    }

    /** A browser that opens its tabs again: one asks who is there, and the other opens by itself after it. */
    @Test
    void aSecondAdminTabWaitsAndOpensByItself() throws Exception {
        signInWithKeycloak("owner-it", contextPath() + "/");
        forgetRealm(GOOGLE);
        openPath(PROFILE);
        assertAtGoogle();

        inAnotherTab(() -> {
            openPath(ADMIN_PAGE);
            $("#adminLockedHere").shouldBe(visible);
            Selenide.switchTo().window(0);
            google.signIn("owner-it", KeycloakLoginPage.passwordOf("owner-it"));
            assertOn(PROFILE);
            Selenide.switchTo().window(1);
            $("#adminLockedHere").should(disappear);
            assertOn(ADMIN_PAGE);
        });
        assertEquals(ADMINISTRATOR, menu(sessionCookie()));
    }

    // ---------------------------------------------------------- criterion 15

    /**
     * Criterion 15: signing out of an unlocked session ends it here and at both realms and lands on the
     * login page with nothing to confirm on the way; each realm then sends the person to Google again.
     */
    @Test
    void signingOutEndsBothRealmsSessions() throws Exception {
        String session = signInAndUnlock();
        assertBothRealmsKnowTheBrowser();
        signOutFromTheMenu();
        assertSignedOutEverywhere(session);
    }

    /** Criterion 15, late in the day: the ID tokens that vouch for the sign-out expired long ago. */
    @Test
    void signingOutWorksWithExpiredTokens() throws Exception {
        int accounts = keycloak().tokenLifetime(ACCOUNTS);
        int internal = keycloak().tokenLifetime(INTERNAL);
        String session;
        try {
            keycloak().setTokenLifetime(ACCOUNTS, SHORT_LIVED);
            keycloak().setTokenLifetime(INTERNAL, SHORT_LIVED);
            session = signInAndUnlock();
        } finally {
            try {
                keycloak().setTokenLifetime(ACCOUNTS, accounts);
            } finally {
                keycloak().setTokenLifetime(INTERNAL, internal);
            }
        }
        // Both tokens were issued before now, by a clock that is this one's.
        Instant expired = Instant.now().plusSeconds(SHORT_LIVED + 1L);
        await("the tokens to expire", () -> Instant.now().isAfter(expired));
        assertBothRealmsKnowTheBrowser();
        signOutFromTheMenu();
        assertSignedOutEverywhere(session);
    }

    /** Criterion 15: with the staff realm not answering, the browser gets stuck there, but signed out here. */
    @Test
    void signingOutHereDoesNotWaitForTheRealm() throws Exception {
        String session = signInAndUnlock();
        BrowserHealth.current().expectRefusal("/realms/" + INTERNAL + END_SESSION);
        whileUnreachable(INTERNAL, () -> awaitNewPageAfter(() -> $("a[href$='/pressroom-ui/logout.rol']").click()));

        assertEquals(NOBODY, menu(session), "the session outlived its sign-out");
        openPath(MENU);
        assertAtLogin();
    }

    // ---------------------------------------------------------- criterion 16

    /**
     * Criterion 16: signing out at the public realm ends the Pressroom session it belongs to, in every tab,
     * and not the same person's session in another browser.
     */
    @Test
    void aSignOutAtThePublicRealmEndsThatBrowsersSession() throws Exception {
        signInWithKeycloak("signout-it", contextPath() + BLOG);
        String elsewhere = sessionCookie();
        becomeAnotherBrowser();
        signInWithKeycloak("signout-it", contextPath() + BLOG);
        String here = sessionCookie();
        assertEquals(READER, menu(here));

        inAnotherTab(() -> signOutAt(ACCOUNTS));

        await("the realm's sign-out to end the session", () -> menu(here) == NOBODY);
        openPath("/pressroom-ui/account.rol");
        assertAtLogin();
        assertEquals(READER, menu(elsewhere), "the other browser was signed out too");
    }

    // ---------------------------------------------------------- criterion 18

    /** Criterion 18: signing out at the staff realm locks the admin area and leaves the reader signed in. */
    @Test
    void aSignOutAtTheStaffRealmLocksAdminAgain() throws Exception {
        String session = signInAndUnlock();

        inAnotherTab(() -> signOutAt(INTERNAL));

        await("the realm's sign-out to lock the admin area", () -> menu(session) == READER);
        assertStillReading("Two realms signout");
        openPath(ADMIN_PAGE);
        assertOn(ADMIN_PAGE);
        assertEquals(ADMINISTRATOR, menu(sessionCookie()), "the admin area does not open again");
    }

    /** A session that began at the staff sign-in has nothing left once that is over. */
    @Test
    void aSignOutAtTheStaffRealmEndsAStaffSession() throws Exception {
        openPath(LOGIN + "?author");
        clickAndAwaitNewPage($("#staffSignIn"));
        google.signIn("signout-it", KeycloakLoginPage.passwordOf("signout-it"));
        String session = sessionCookie();
        assertEquals(ADMINISTRATOR, menu(session), "the staff sign-in is not an administrator's");

        inAnotherTab(() -> signOutAt(INTERNAL));

        await("the realm's sign-out to end the session", () -> menu(session) == NOBODY);
    }

    // ---------------------------------------------------------------- steps

    /** @return the unlocked session's id; the browser is on {@link #ADMIN_PAGE} */
    private String signInAndUnlock() throws Exception {
        signInWithKeycloak("signout-it", contextPath() + "/");
        openPath(ADMIN_PAGE);
        assertOn(ADMIN_PAGE);
        String session = sessionCookie();
        assertEquals(ADMINISTRATOR, menu(session));
        return session;
    }

    private static void signOutFromTheMenu() {
        awaitNewPageAfter(() -> $("a[href$='/pressroom-ui/logout.rol']").shouldBe(visible).click());
    }

    /** What {@link #assertSignedOutEverywhere} finds gone is there before: each realm signs the browser in unasked. */
    private void assertBothRealmsKnowTheBrowser() throws Exception {
        assertTrue(signsInUnasked(ACCOUNTS, "/pressroom-ui/sso/callback"), "no session to end in " + ACCOUNTS);
        assertTrue(signsInUnasked(INTERNAL, "/pressroom-ui/sso/internal/callback"), "no session to end in " + INTERNAL);
    }

    /**
     * Whether the realm answers a sign-in with a code at once, on its own cookies alone, so with nothing of Google's.
     * Asked over HTTP with the browser's cookies, because in the browser it would change the session under test.
     */
    private boolean signsInUnasked(String realm, String callback) throws IOException, InterruptedException {
        String cookies = realmCookies(realm).entrySet().stream()
                .map(cookie -> cookie.getKey() + "=" + cookie.getValue()).collect(Collectors.joining("; "));
        HttpResponse<String> answer = http.send(HttpRequest.newBuilder(URI.create(KeycloakAdmin.realmUrl(realm)
                        + "/protocol/openid-connect/auth?client_id=pressroom&response_type=code&scope=openid&state=s"
                        + "&kc_idp_hint=google&code_challenge_method=S256&code_challenge=" + "c".repeat(43)
                        + "&redirect_uri=" + URLEncoder.encode(baseUrl() + callback, UTF_8)))
                .timeout(PATIENCE).header("Cookie", cookies).GET().build(), HttpResponse.BodyHandlers.ofString());
        String to = answer.headers().firstValue("Location").orElse("");
        return to.startsWith(baseUrl() + callback + "?") && to.contains("code=");
    }

    private void assertSignedOutEverywhere(String session) throws Exception {
        assertAtLogin();
        assertEquals(NOBODY, menu(session), "the session outlived its sign-out");
        assertFalse(signsInUnasked(ACCOUNTS, "/pressroom-ui/sso/callback"), "the public realm still knows the browser");
        assertFalse(signsInUnasked(INTERNAL, "/pressroom-ui/sso/internal/callback"), "the staff realm still knows the browser");
        // Without Google's own session, a realm that still had one would sign the person in and one that has none cannot.
        forgetRealm(GOOGLE);
        openPath(START + "?return=" + URLEncoder.encode(contextPath() + "/", UTF_8));
        assertAtGoogle();
        openPath(START + "?via=staff");
        assertAtGoogle();
    }

    /** What a person does who signs out at Keycloak itself, where a page asks whether they mean it. */
    private static void signOutAt(String realm) {
        Selenide.open(KeycloakAdmin.realmUrl(realm) + END_SESSION);
        $("#kc-logout").shouldBe(visible).click();
        $("body").shouldHave(text("You are logged out"));
    }

    private static void await(String what, Callable<Boolean> condition) throws Exception {
        Instant deadline = Instant.now().plus(PATIENCE);
        while (!condition.call()) {
            assertTrue(Instant.now().isBefore(deadline), "waited in vain for " + what);
            Thread.sleep(100);
        }
    }

    // --------------------------------------------------------------- places

    private static void assertOn(String path) {
        URI url = URI.create(WebDriverRunner.url());
        assertEquals(contextPath() + path, url.getPath() + (url.getQuery() == null ? "" : "?" + url.getQuery()),
                "ended at " + url);
    }

    private static void assertAtLogin() {
        assertEquals(contextPath() + LOGIN, currentPath(), "ended at " + WebDriverRunner.url());
        $("#ssoSignIn").shouldBe(visible);
    }

    private static void assertAtGoogle() {
        assertTrue(WebDriverRunner.url().startsWith(KeycloakAdmin.realmUrl(GOOGLE) + "/"), "not asked by Google but at " + WebDriverRunner.url());
        $("#kc-login").shouldBe(visible);
    }

    private static void assertLocked(String why) {
        assertEquals(contextPath() + LOCKED, currentPath(), "ended at " + WebDriverRunner.url());
        $("#adminLockedPage").shouldHave(text(why), text("You are still signed in as a reader."));
        $("#adminLockedTryAgain").shouldBe(visible);
    }

    // ------------------------------------------------------------- sessions

    private void assertStillReading(String name) throws Exception {
        assertEquals(READER, menu(sessionCookie()), "the session gained or lost something");
        assertEquals(name, whoAmI());
    }

    /** The browser's Pressroom session id, wherever the browser is. */
    private static String sessionCookie() {
        String id = pressroomCookies().get("JSESSIONID");
        assertNotNull(id, "the browser holds no Pressroom session");
        return id;
    }

    private int menu(String session) throws IOException, InterruptedException {
        HttpResponse<String> answer = get(MENU, session);
        if (answer.statusCode() == NOBODY) {
            String to = answer.headers().firstValue("Location").orElse("");
            assertTrue(to.contains(LOGIN), "sent to " + to + ", not to log in");
        }
        return answer.statusCode();
    }

    /** The screen name of whoever the browser is signed in as. */
    private String whoAmI() throws Exception {
        JsonNode state = readerState("");
        assertTrue(state.get("signedIn").asBoolean(), "nobody is signed in");
        return state.get("name").asString();
    }

    private JsonNode readerState(String query) throws Exception {
        HttpResponse<String> answer = get("/pressroom-ui/rendering/reader.rol" + query, sessionCookie());
        assertEquals(200, answer.statusCode(), answer.body());
        return JSON.readTree(answer.body());
    }

    private int save(String entry) throws Exception {
        return send(sessionCookie(), "POST", "/pressroom-ui/rendering/reader.rol",
                "{\"action\":\"save\",\"entry\":\"" + entry + "\"}").statusCode();
    }

    /** Sends JSON as a page of that session would, with its CSRF token. */
    private HttpResponse<String> send(String session, String method, String path, String json) throws Exception {
        JsonNode csrf = JSON.readTree(get("/pressroom-ui/rendering/reader.rol", session).body()).get("csrf");
        return http.send(HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(PATIENCE).header("Cookie", "JSESSIONID=" + session)
                .header("Content-Type", "application/json")
                .header(csrf.get("header").asString(), csrf.get("token").asString())
                .method(method, BodyPublishers.ofString(json))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String session) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(baseUrl() + path)).timeout(PATIENCE)
                .header("Cookie", "JSESSIONID=" + session).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    // ------------------------------------------------------------- accounts

    /** The usernames of every account with this address. */
    private List<String> accountsWith(String email) throws Exception {
        try (AdminToken token = AdminToken.mint("TwoRealmSignInIT", "ADMIN")) {
            HttpResponse<String> page = http.send(HttpRequest.newBuilder(URI.create(baseUrl()
                            + "/api/v1/admin/users?q=" + URLEncoder.encode(email, UTF_8)))
                    .timeout(PATIENCE).header("Authorization", token.bearer()).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, page.statusCode(), page.body());
            JsonNode found = JSON.readTree(page.body());
            assertFalse(found.get("hasMore").asBoolean(), "more than one page of " + email);
            List<String> names = new ArrayList<>();
            for (JsonNode user : found.get("items")) {
                if (email.equals(user.get("emailAddress").asString())) {
                    names.add(user.get("userName").asString());
                }
            }
            return names;
        }
    }

    /** As an administrator's own session does it: an administrator's account cannot be changed with a token. */
    private void setEnabled(String userName, boolean enabled) throws Exception {
        String admin = authenticateOverHttp(ADMIN_USERNAME, ADMIN_PASSWORD).stream()
                .filter(cookie -> "JSESSIONID".equals(cookie.getName())).findFirst().orElseThrow().getValue();
        HttpResponse<String> answer = send(admin, "PATCH", "/api/v1/admin/users/" + userName,
                "{\"enabled\":" + enabled + "}");
        assertEquals(200, answer.statusCode(), answer.body());
    }
}
