package com.wikantik.pressroom.ui.core.security.sso;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Finding a session by what a provider calls it. {@code SsoSessionIndexContainerTest} has a real container's events. */
class SsoSessionIndexTest {

    private static final String OPEN = SsoTestRegistrations.PROVIDER;
    private static final String STAFF = SsoTestRegistrations.STAFF_PROVIDER;

    /** What the ID tokens say, in the provider's time; the clock here is another. */
    private static final Instant SIGNED_IN = Instant.parse("2026-12-22T11:00:00Z");

    private final SsoTestClock clock = new SsoTestClock();
    private final SsoSessionIndex index = new SsoSessionIndex(clock);
    private final HttpSession laptop = new MockHttpSession();
    private final HttpSession phone = new MockHttpSession();

    private static LogoutTokens.Logout logout(String issuer, String sub, String sid, Instant at) {
        return new LogoutTokens.Logout(issuer, sub, sid, at);
    }

    private Set<HttpSession> find(String issuer, String sub, String sid) {
        return index.find(logout(issuer, sub, sid, SIGNED_IN.plusSeconds(60)));
    }

    @Test
    void aSidFindsItsOwnSessionAndASubAllOfThePersons() {
        index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN);
        index.register(phone, OPEN, "sub", "sid-2", SIGNED_IN);

        assertEquals(Set.of(laptop), find(OPEN, "sub", "sid-1"));
        assertEquals(Set.of(phone), find(OPEN, null, "sid-2"));
        assertEquals(Set.of(laptop, phone), find(OPEN, "sub", null));
        assertEquals(Set.of(), find(OPEN, "sub", "sid-3"), "a sid nobody has is not widened to the person");
        assertEquals(Set.of(), find(STAFF, "sub", "sid-1"), "names count at their own provider only");
        assertEquals(Set.of(), find(OPEN, null, null));
    }

    @Test
    void aSessionIsKnownAtBothRealmsAndByItsLatestSignInAtEach() {
        index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN);
        index.register(laptop, STAFF, "staff", "old", SIGNED_IN);
        index.register(laptop, STAFF, "staff", "new", SIGNED_IN);

        assertEquals(Set.of(laptop), find(OPEN, "sub", "sid-1"));
        assertEquals(Set.of(laptop), find(STAFF, "staff", "new"));
        assertEquals(Set.of(), find(STAFF, "staff", "old"));
    }

    @Test
    void theSessionIsStillFoundAfterItsIdChanges() {
        index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN);
        ((MockHttpSession) laptop).changeSessionId();

        assertEquals(Set.of(laptop), find(OPEN, "sub", "sid-1"));
    }

    @Test
    void anEndedOrIdleSessionLeavesTheIndex() {
        index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN);
        index.sessionDestroyed(new HttpSessionEvent(laptop));

        assertEquals(Set.of(), find(OPEN, "sub", null));
        assertEquals(0, index.size());
    }

    /** One that ended while it was being registered: its event came too early to take it out. */
    @Test
    void aSessionRegisteredTooLateIsNotKept() {
        laptop.invalidate();
        index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN);
        index.register(phone, OPEN, "sub", "sid-2", SIGNED_IN);

        assertEquals(1, index.size());
    }

    @Test
    void signInsAndEndingsAtOnceLeaveNothingBehind() throws Exception {
        List<MockHttpSession> sessions = IntStream.range(0, 200).mapToObj(_ -> new MockHttpSession()).toList();
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<Future<?>> all = sessions.stream().<Future<?>>mapMulti((session, out) -> {
                out.accept(threads.submit(() -> index.register(session, OPEN, "sub", session.getId(), SIGNED_IN)));
                out.accept(threads.submit(() -> find(OPEN, "sub", null)));
                out.accept(threads.submit(() -> {
                    session.invalidate();
                    index.sessionDestroyed(new HttpSessionEvent(session));
                }));
            }).toList();
            for (Future<?> one : all) {
                one.get();
            }
        }
        index.register(phone, OPEN, "sub", "sid", SIGNED_IN);

        assertEquals(Set.of(phone), find(OPEN, "sub", null));
        assertEquals(1, index.size());
    }

    // ------------------------------------------------------------- a sign-out that came first

    @Test
    void aSignOutThatCameFirstIsNotLost() {
        index.signedOut(logout(OPEN, "sub", "sid-1", SIGNED_IN));
        index.signedOut(logout(STAFF, "staff", null, SIGNED_IN));

        assertTrue(index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN), "its sid");
        assertTrue(index.register(laptop, STAFF, "staff", "sid-7", SIGNED_IN), "all of the person's");
        assertFalse(index.register(phone, OPEN, "sub", "sid-2", SIGNED_IN), "another browser's");
        assertFalse(index.register(phone, STAFF, "sub", "sid-1", SIGNED_IN), "another provider's");
    }

    /** A sid names one session there, so nothing that carries it is newer than its end, whatever the dates say. */
    @Test
    void aSignOutThatNamesTheSidWinsOverALaterDate() {
        Instant later = SIGNED_IN.plusSeconds(30);
        index.register(laptop, OPEN, "sub", "sid-1", later);

        assertEquals(Set.of(laptop), index.signedOut(logout(OPEN, "sub", "sid-1", SIGNED_IN)));

        assertTrue(index.register(phone, OPEN, "sub", "sid-1", later));
        assertFalse(index.register(phone, OPEN, "sub", "sid-2", later));
    }

    /**
     * All of the person's sessions, so the dates tell which were meant. The provider dates both tokens, in whole
     * seconds; within one the sign-out wins.
     */
    @Test
    void aSignInIssuedAfterTheSignOutStays() {
        index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN);
        index.register(phone, OPEN, "sub", "sid-2", SIGNED_IN.plusSeconds(1));

        assertEquals(Set.of(laptop), index.signedOut(logout(OPEN, "sub", null, SIGNED_IN)));

        assertTrue(index.register(laptop, OPEN, "sub", "sid-3", SIGNED_IN));
        assertFalse(index.register(laptop, OPEN, "sub", "sid-3", SIGNED_IN.plusSeconds(1)));
        assertTrue(index.register(laptop, OPEN, "sub", "sid-3", null), "undated, it cannot be shown to be newer");
    }

    @Test
    void aSignOutIsRememberedForAMinute() {
        index.signedOut(logout(OPEN, "sub", "sid-1", SIGNED_IN));
        clock.pass(Duration.ofSeconds(59));
        assertTrue(index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN));

        clock.pass(Duration.ofSeconds(2));
        assertFalse(index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN));
    }

    @Test
    void onlySoManySignOutsAreRemembered() {
        for (int i = 0; i <= SsoSessionIndex.MOST_REMEMBERED; i++) {
            index.signedOut(logout(OPEN, "sub", "sid-" + i, SIGNED_IN));
        }

        assertFalse(index.register(laptop, OPEN, "sub", "sid-0", SIGNED_IN), "the oldest gave way");
        assertTrue(index.register(laptop, OPEN, "sub", "sid-1", SIGNED_IN));
        assertTrue(index.register(phone, OPEN, "sub", "sid-" + SsoSessionIndex.MOST_REMEMBERED, SIGNED_IN));
    }

    /** Whichever is first, one of the two sees the other. */
    @Test
    void aSignInAndItsSignOutAtOnceNeverMissEachOther() throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 500; i++) {
                HttpSession session = new MockHttpSession();
                String sid = "sid-" + i;
                Future<Boolean> register = threads.submit(() -> index.register(session, OPEN, "sub", sid, SIGNED_IN));
                Future<Set<HttpSession>> found = threads.submit(() -> index.signedOut(logout(OPEN, "sub", sid, SIGNED_IN)));

                assertTrue(register.get() | found.get().contains(session), sid);
            }
        }
    }
}
