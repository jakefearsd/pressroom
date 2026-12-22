package com.wikantik.pressroom.ui.core.security.sso;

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

/** Finding a session by what a provider calls it. {@code SsoSessionIndexContainerTest} has a real container's events. */
class SsoSessionIndexTest {

    private static final String OPEN = SsoTestRegistrations.PROVIDER;
    private static final String STAFF = SsoTestRegistrations.STAFF_PROVIDER;

    private final SsoSessionIndex index = new SsoSessionIndex();
    private final HttpSession laptop = new MockHttpSession();
    private final HttpSession phone = new MockHttpSession();

    @Test
    void aSidFindsItsOwnSessionAndASubAllOfThePersons() {
        index.register(laptop, OPEN, "sub", "sid-1");
        index.register(phone, OPEN, "sub", "sid-2");

        assertEquals(Set.of(laptop), index.find(OPEN, "sub", "sid-1"));
        assertEquals(Set.of(phone), index.find(OPEN, null, "sid-2"));
        assertEquals(Set.of(laptop, phone), index.find(OPEN, "sub", null));
        assertEquals(Set.of(), index.find(OPEN, "sub", "sid-3"), "a sid nobody has is not widened to the person");
        assertEquals(Set.of(), index.find(STAFF, "sub", "sid-1"), "names count at their own provider only");
        assertEquals(Set.of(), index.find(OPEN, null, null));
    }

    @Test
    void aSessionIsKnownAtBothRealmsAndByItsLatestSignInAtEach() {
        index.register(laptop, OPEN, "sub", "sid-1");
        index.register(laptop, STAFF, "staff", "old");
        index.register(laptop, STAFF, "staff", "new");

        assertEquals(Set.of(laptop), index.find(OPEN, "sub", "sid-1"));
        assertEquals(Set.of(laptop), index.find(STAFF, "staff", "new"));
        assertEquals(Set.of(), index.find(STAFF, "staff", "old"));
    }

    @Test
    void theSessionIsStillFoundAfterItsIdChanges() {
        index.register(laptop, OPEN, "sub", "sid-1");
        ((MockHttpSession) laptop).changeSessionId();

        assertEquals(Set.of(laptop), index.find(OPEN, "sub", "sid-1"));
    }

    @Test
    void anEndedOrIdleSessionLeavesTheIndex() {
        index.register(laptop, OPEN, "sub", "sid-1");
        index.sessionDestroyed(new HttpSessionEvent(laptop));

        assertEquals(Set.of(), index.find(OPEN, "sub", null));
        assertEquals(0, index.size());
    }

    /** One that ended while it was being registered: its event came too early to take it out. */
    @Test
    void aSessionRegisteredTooLateIsNotKept() {
        laptop.invalidate();
        index.register(laptop, OPEN, "sub", "sid-1");
        index.register(phone, OPEN, "sub", "sid-2");

        assertEquals(1, index.size());
    }

    @Test
    void signInsAndEndingsAtOnceLeaveNothingBehind() throws Exception {
        List<MockHttpSession> sessions = IntStream.range(0, 200).mapToObj(_ -> new MockHttpSession()).toList();
        try (ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<Future<?>> all = sessions.stream().<Future<?>>mapMulti((session, out) -> {
                out.accept(threads.submit(() -> index.register(session, OPEN, "sub", session.getId())));
                out.accept(threads.submit(() -> index.find(OPEN, "sub", null)));
                out.accept(threads.submit(() -> {
                    session.invalidate();
                    index.sessionDestroyed(new HttpSessionEvent(session));
                }));
            }).toList();
            for (Future<?> one : all) {
                one.get();
            }
        }
        index.register(phone, OPEN, "sub", "sid");

        assertEquals(Set.of(phone), index.find(OPEN, "sub", null));
        assertEquals(1, index.size());
    }
}
