package com.wikantik.pressroom.ui.core.security.sso;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** What a provider's sign-out call ends here (spec criteria 16 to 18), and what it takes to be one. */
class BackChannelLogoutFilterTest {

    private static final ClientRegistration OPEN = SsoTestRegistrations.registration();
    private static final ClientRegistration STAFF = SsoTestRegistrations.staff();
    private static final String FORM = "application/x-www-form-urlencoded";

    private static final Instant SIGNED_IN = Instant.now().minusSeconds(60);

    private final SsoSessionIndex index = new SsoSessionIndex(Clock.systemUTC());
    private final LogoutTokens tokens = new LogoutTokens(SsoTestRegistrations.both(), new SsoStubProvider()::keys,
            Clock.systemUTC());
    private final MockFilterChain chain = new MockFilterChain();
    private MockHttpSession laptop;
    private MockHttpSession phone;

    /** One person, signed in publicly in two browsers, and unlocked in the first. */
    @BeforeEach
    void twoBrowsers() {
        laptop = signedIn(SsoSettings.PUBLIC_ID, "sid-1");
        phone = signedIn(SsoSettings.PUBLIC_ID, "sid-2");
        index.register(laptop, SsoTestRegistrations.PROVIDER, "sub", "sid-1", SIGNED_IN);
        index.register(phone, SsoTestRegistrations.PROVIDER, "sub", "sid-2", SIGNED_IN);
        unlock(laptop, "staff-sid-1");
    }

    private static MockHttpSession signedIn(String registrationId, String sid) {
        MockHttpSession session = new MockHttpSession();
        hold(session, registrationId, sid);
        return session;
    }

    /** Whoever was signed in in this session before, now it is this. */
    private static void hold(MockHttpSession session, String registrationId, String sid) {
        hold(session, SsoSessions.signInAt(registrationId, "boss", sid));
    }

    private static void hold(MockHttpSession session, Authentication signedIn) {
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(signedIn));
    }

    private static SsoUnlock unlocked(String sid) {
        return new SsoUnlock("boss", Instant.now(), sid, "staff-1", 7L);
    }

    private void unlock(MockHttpSession session, String sid) {
        unlocked(sid).keepIn(session);
        index.register(session, SsoTestRegistrations.STAFF_PROVIDER, "staff", sid, SIGNED_IN);
    }

    private static MockHttpServletRequest call(String path, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/pressroom" + path);
        request.setContextPath("/pressroom");
        request.setContentType(FORM);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private MockHttpServletResponse answer(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new BackChannelLogoutFilter(tokens, index, true).doFilter(request, response, chain);
        return response;
    }

    private void assertAnswers(int status, String path, String body) throws Exception {
        assertAnswers(status, call(path, body));
    }

    private void assertAnswers(int status, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = answer(request);
        assertNull(chain.getRequest(), "answered here");
        assertEquals(status, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("", response.getContentAsString());
    }

    private void assertNothingEnded() {
        assertFalse(laptop.isInvalid());
        assertFalse(phone.isInvalid());
        assertNotNull(laptop.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    private static String form(String token) {
        return "logout_token=" + token;
    }

    // ------------------------------------------------------------- what it ends

    @Test
    void aLogoutEndsThatBrowserOnly() throws Exception {
        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", "sid-2")));

        assertTrue(phone.isInvalid());
        assertFalse(laptop.isInvalid());
    }

    @Test
    void withOnlyASubAllOfThemEnd() throws Exception {
        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", null)));

        assertTrue(laptop.isInvalid());
        assertTrue(phone.isInvalid());
    }

    @Test
    void aStaffLogoutKeepsTheReaderSession() throws Exception {
        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-1")));

        assertFalse(laptop.isInvalid());
        assertNull(laptop.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertNotNull(StoredSignIn.of(laptop));
    }

    @Test
    void aStaffLogoutEndsAStaffSignIn() throws Exception {
        MockHttpSession office = signedIn(SsoSettings.STAFF_ID, "staff-sid-2");
        unlock(office, "staff-sid-2");

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-2")));

        assertTrue(office.isInvalid());
        assertNothingEnded();
    }

    /** A person may sign in otherwise in the same browser session; that sign-in is not the public realm's to end. */
    @Test
    void aPublicLogoutLeavesASessionSinceTakenOver() throws Exception {
        hold(laptop, UsernamePasswordAuthenticationToken.authenticated("boss", null, List.of()));
        hold(phone, SsoSettings.STAFF_ID, "staff-sid-2");

        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", null)));

        assertNothingEnded();
    }

    /** The new sign-in is stored a moment before the index learns of it. */
    @Test
    void aLogoutLeavesASignInThatHasJustReplacedTheOneItNames() throws Exception {
        hold(phone, SsoSettings.PUBLIC_ID, "sid-3");
        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", "sid-2")));

        MockHttpSession office = signedIn(SsoSettings.STAFF_ID, "staff-sid-2");
        unlock(office, "staff-sid-2");
        hold(office, SsoSettings.STAFF_ID, "staff-sid-3");
        unlocked("staff-sid-3").keepIn(office);
        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-2")));

        assertNothingEnded();
        assertFalse(office.isInvalid());
        assertNotNull(office.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    @Test
    void aStaffLogoutEndsAStaffSignInByItsLaterUnlock() throws Exception {
        MockHttpSession office = signedIn(SsoSettings.STAFF_ID, "staff-sid-2");
        unlock(office, "staff-sid-3");

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-3")));

        assertTrue(office.isInvalid());
    }

    @Test
    void aStaffLogoutLeavesANewerUnlock() throws Exception {
        unlocked("staff-sid-9").keepIn(laptop);

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-1")));

        assertNothingEnded();
    }

    @Test
    void aStaffLogoutWithoutASidTakesWhateverUnlockThereIs() throws Exception {
        unlocked("staff-sid-9").keepIn(laptop);

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", null)));

        assertNull(laptop.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
        assertFalse(laptop.isInvalid());
    }

    /** A session in which something else happens, once, between reading that attribute and what follows. */
    private static MockHttpSession busy(String attribute, List<Thread> meanwhile, Consumer<HttpSession> step) {
        return new MockHttpSession() {
            @Override
            public Object getAttribute(String name) {
                Object read = super.getAttribute(name);
                if (attribute.equals(name) && meanwhile.isEmpty()) {
                    Thread other = new Thread(() -> step.accept(this));
                    meanwhile.add(other);
                    other.start();
                    try {
                        other.join(300);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
                return read;
            }
        };
    }

    /** One made between reading the old unlock and removing it: it must come before both or after both. */
    @Test
    void anUnlockMadeDuringAStaffLogoutStays() throws Exception {
        List<Thread> unlocking = new ArrayList<>();
        MockHttpSession busy = busy(SsoUnlock.SESSION_ATTRIBUTE, unlocking,
                session -> unlocked("staff-sid-9").keepIn(session));
        hold(busy, SsoSettings.PUBLIC_ID, "sid-1");
        unlock(busy, "staff-sid-2");

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-2")));

        assertEquals(1, unlocking.size(), "the unlock was read");
        unlocking.get(0).join();
        assertEquals("staff-sid-9", ((SsoUnlock) busy.getAttribute(SsoUnlock.SESSION_ATTRIBUTE)).sid());
    }

    // ------------------------------------------------------------- the ID token kept for signing out there

    /** An ID token of the staff realm's for its session {@code sid}. */
    private static String staffToken(String sid) {
        return SsoStubProvider.signed(Map.of("sub", "staff", "sid", sid), "JWT", true);
    }

    /** That realm session is over, so a sign-out here has nothing left to end there. */
    @Test
    void aStaffLogoutDropsTheTokenOfTheSessionItNames() throws Exception {
        SsoSignOut.keep(laptop, SsoSettings.STAFF_ID, staffToken("staff-sid-1"));

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-1")));

        assertNull(laptop.getAttribute(SsoSignOut.STAFF_ID_TOKEN));
        assertEquals(1, new SsoSignOut(SsoTestRegistrations.both(), () -> "https://blog.example", Clock.systemUTC())
                .addresses(StoredSignIn.of(laptop), laptop).size(), "only the public realm is visited");
    }

    /** A later visit, refused or to connect, began another session there. Nor does a call without a sid name one. */
    @ParameterizedTest
    @CsvSource(value = {"staff-sid-9, staff-sid-1", "staff-sid-1, none"}, nullValues = "none")
    void aStaffLogoutLeavesATokenItDoesNotName(String kept, String named) throws Exception {
        String token = staffToken(kept);
        SsoSignOut.keep(laptop, SsoSettings.STAFF_ID, token);

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", named)));

        assertEquals(token, laptop.getAttribute(SsoSignOut.STAFF_ID_TOKEN));
    }

    /** What cannot be read is not known to be over: at worst the browser visits the realm once for nothing. */
    @Test
    void aTokenThatCannotBeReadIsLeft() throws Exception {
        SsoSessions.beenAtTheStaffRealm(laptop);

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-1")));

        assertNotNull(laptop.getAttribute(SsoSignOut.STAFF_ID_TOKEN));
        assertNull(laptop.getAttribute(SsoUnlock.SESSION_ATTRIBUTE));
    }

    @Test
    void aPublicLogoutLeavesTheStaffToken() throws Exception {
        String token = staffToken("sid-1");
        hold(laptop, UsernamePasswordAuthenticationToken.authenticated("boss", null, List.of()));
        SsoSignOut.keep(laptop, SsoSettings.STAFF_ID, token);

        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", "sid-1")));

        assertEquals(token, laptop.getAttribute(SsoSignOut.STAFF_ID_TOKEN));
    }

    /** As with the unlock: one that comes between reading the old token and dropping it must stay. */
    @Test
    void aTokenKeptDuringAStaffLogoutStays() throws Exception {
        List<Thread> visiting = new ArrayList<>();
        String newer = staffToken("staff-sid-9");
        MockHttpSession busy = busy(SsoSignOut.STAFF_ID_TOKEN, visiting,
                session -> SsoSignOut.keep(session, SsoSettings.STAFF_ID, newer));
        hold(busy, SsoSettings.PUBLIC_ID, "sid-1");
        unlock(busy, "staff-sid-2");
        SsoSignOut.keep(busy, SsoSettings.STAFF_ID, staffToken("staff-sid-2"));

        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-2")));

        assertEquals(1, visiting.size(), "the token was read");
        visiting.get(0).join();
        assertEquals(newer, busy.getAttribute(SsoSignOut.STAFF_ID_TOKEN));
    }

    @Test
    void aSessionThatIsUnknownOrOverIsStillAnswered200() throws Exception {
        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", "sid-9")));
        assertNothingEnded();

        phone.invalidate();
        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, form(SsoStubProvider.logoutToken(OPEN, "sub", "sid-2")));
        laptop.invalidate();
        assertAnswers(200, SsoPaths.BACKCHANNEL_STAFF, form(SsoStubProvider.logoutToken(STAFF, "staff", "staff-sid-1")));
    }

    @Test
    void aSignOutIsLoggedByUsernameAndNothingElse() throws Exception {
        try (SsoLogCapture log = SsoLogCapture.everyLogger()) {
            String token = SsoStubProvider.logoutToken(OPEN, "sub", "sid-2");
            answer(call(SsoPaths.BACKCHANNEL_PUBLIC, form(token)));

            assertTrue(log.everything().stream().anyMatch(line -> line.contains("boss")));
            assertTrue(log.everything().stream().noneMatch(line -> line.contains("sid-2") || line.contains(token)));
        }
    }

    // ------------------------------------------------------------- what it refuses

    static Stream<Arguments> forgeries() throws Exception {
        long past = Instant.now().minusSeconds(3600).getEpochSecond();
        Map<String, Object> right = SsoStubProvider.logoutClaims(OPEN, "sub", "sid-1");
        return Stream.of(
                arguments("wrong key", SsoStubProvider.signed(right, "logout+jwt", false)),
                arguments("alg none", new PlainJWT(JWTClaimsSet.parse(right)).serialize()),
                arguments("wrong issuer", changed(right, "iss", "http://elsewhere.test")),
                arguments("wrong audience", changed(right, "aud", "another-client")),
                arguments("expired", changed(right, "exp", past)),
                arguments("no event", changed(right, "events", null)),
                arguments("with nonce", changed(right, "nonce", "n")),
                arguments("nobody named", SsoStubProvider.logoutToken(OPEN, null, null)),
                arguments("an ID token", changed(right, "events", null, "nonce", "n", "auth_time", past)),
                arguments("the staff realm's", SsoStubProvider.logoutToken(STAFF, "sub", "sid-1")));
    }

    /** The claims with these replaced (or removed, by null), signed by the realm's own key. */
    private static String changed(Map<String, Object> claims, Object... namesAndValues) {
        Map<String, Object> changed = new HashMap<>(claims);
        for (int i = 0; i < namesAndValues.length; i += 2) {
            changed.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        changed.values().removeIf(Objects::isNull);
        return SsoStubProvider.signed(changed, "JWT", true);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forgeries")
    void aTokenThatDoesNotCheckOutEndsNothing(String what, String token) throws Exception {
        assertAnswers(400, SsoPaths.BACKCHANNEL_PUBLIC, form(token));
        assertNothingEnded();
    }

    @Test
    void onlyOneTokenInAFormBodyIsRead() throws Exception {
        String token = SsoStubProvider.logoutToken(OPEN, "sub", null);
        for (String body : List.of("", "logout_token=", "token=" + token, form(token) + "&" + form(token), form("%zz"))) {
            assertAnswers(400, SsoPaths.BACKCHANNEL_PUBLIC, body);
        }
        MockHttpServletRequest inTheAddress = call(SsoPaths.BACKCHANNEL_PUBLIC, "");
        inTheAddress.setQueryString(form(token));
        inTheAddress.setParameter("logout_token", token);
        assertAnswers(400, inTheAddress);
        for (String type : new String[] {"application/json", "text/plain", null}) {
            MockHttpServletRequest noForm = call(SsoPaths.BACKCHANNEL_PUBLIC, form(token));
            noForm.setContentType(type);
            assertAnswers(400, noForm);
        }
        assertNothingEnded();

        MockHttpServletRequest right = call(SsoPaths.BACKCHANNEL_PUBLIC,
                "a=b&logout_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8).replace(".", "%2E"));
        right.setContentType("Application/X-WWW-Form-Urlencoded; charset=UTF-8");
        assertAnswers(200, right);
        assertTrue(laptop.isInvalid());
    }

    /** A body that says it is too long is not read at all; one that does not say so, no further than the limit. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aBodyOverTheLimitIsRefusedUnread(boolean declared) throws Exception {
        int[] read = {0};
        MockHttpServletRequest endless = new MockHttpServletRequest("POST", SsoPaths.BACKCHANNEL_PUBLIC) {
            @Override
            public long getContentLengthLong() {
                return declared ? 16 * 1024 + 1 : -1;
            }

            @Override
            public ServletInputStream getInputStream() {
                return new ServletInputStream() {
                    @Override
                    public int read() {
                        read[0]++;
                        return 'a';
                    }

                    @Override
                    public boolean isFinished() {
                        return false;
                    }

                    @Override
                    public boolean isReady() {
                        return true;
                    }

                    @Override
                    public void setReadListener(ReadListener listener) {
                        throw new UnsupportedOperationException();
                    }
                };
            }
        };
        endless.setContentType(FORM);

        assertAnswers(400, endless);

        assertTrue(read[0] <= (declared ? 0 : 16 * 1024 + 1), "read " + read[0]);
    }

    @Test
    void aBodyOfExactlyTheLimitIsRead() throws Exception {
        String token = form(SsoStubProvider.logoutToken(OPEN, "sub", "sid-2")) + "&pad=";

        assertAnswers(200, SsoPaths.BACKCHANNEL_PUBLIC, token + "x".repeat(16 * 1024 - token.length()));
    }

    // ------------------------------------------------------------- where it answers

    @Test
    void otherRequestsArePassedOn() throws Exception {
        for (String[] other : new String[][] {{"GET", SsoPaths.BACKCHANNEL_PUBLIC},
                {"POST", SsoPaths.BACKCHANNEL_PUBLIC + "x"}, {"POST", SsoPaths.BACKCHANNEL_STAFF + "/"}}) {
            assertPassedOn(new BackChannelLogoutFilter(tokens, index, true), other[0], other[1]);
        }
        assertPassedOn(new BackChannelLogoutFilter(tokens, index, false), "POST", SsoPaths.BACKCHANNEL_STAFF);
    }

    private static void assertPassedOn(BackChannelLogoutFilter filter, String method, String path)
            throws IOException, ServletException {
        MockFilterChain next = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest(method, path), new MockHttpServletResponse(), next);
        assertNotNull(next.getRequest(), method + " " + path);
    }
}
